package com.pla.tts

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * Mesin satu-satunya: Piper VITS Indonesia (single-pass non-autoregressive —
 * SATU kali jalan jaringan per kalimat, tanpa langkah iteratif). Inilah
 * kelas mesin yang latensinya seorde Vocalizer (unit-selection juga sekali
 * jalan: cari-sambung, bukan generate iteratif). Mesin diffusion lama
 * dihapus total pada 2026-12-07 atas perintah Lutfi.
 */
class TtsEngine(private val context: Context) {
    private var piperTts: OfflineTts? = null
    private var loadedVoiceId: String? = null
    private var piperSampleRate = 22050
    @Volatile private var piperWarmedUp = false

    fun isLoaded(voiceId: String): Boolean =
        voiceId == loadedVoiceId && piperTts != null

    @Synchronized
    fun load(voiceId: String, warmup: Boolean = true): Boolean {
        if (voiceId != VoiceCatalog.PIPER_ID) return false
        if (voiceId == loadedVoiceId && piperTts != null) return true
        unload()
        val vm = VoiceManager(context)
        if (!vm.isPiperInstalled()) return false
        return try {
            val dir = vm.piperDir
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = File(dir, VoiceCatalog.PIPER_MODEL).absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath
                    ),
                    numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2)),
                    debug = false, provider = "cpu"
                ),
                maxNumSentences = 1, silenceScale = 0.2f
            )
            val created = OfflineTts(assetManager = null, config = config)
            piperSampleRate = created.sampleRate().takeIf { it > 0 } ?: 22050
            piperTts = created; loadedVoiceId = voiceId
            if (warmup) {
                try {
                    val gc = GenerationConfig(sid = 0, speed = 1f, silenceScale = 0.2f)
                    created.generateWithConfigAndCallback("tes.", gc) { 1 }
                } catch (_: Throwable) {}
                piperWarmedUp = true
            } else piperWarmedUp = true
            Log.i(TAG, "Loaded Piper $voiceId SR=$piperSampleRate")
            true
        } catch (e: Throwable) { Log.e(TAG, "Load Piper gagal", e); unload(); false }
    }

    @Synchronized
    fun synthesize(voiceId: String, text: String, speechRate: Float, pitch: Float, volumePercent: Int = 150, shouldStop: () -> Boolean = { false }, emit: (ByteArray) -> Boolean): Boolean {
        // warmup=false: jalur ucapan tidak boleh menunggu sintesis warm-up.
        if (!load(voiceId, warmup = false)) return false
        val cleanText = expandAcronyms(text.trim())
        if (cleanText.isBlank()) return true

        val engine = piperTts ?: return false

        return try {
            val safeSpeed = speechRate.coerceIn(0.5f, 3.0f)
            val safePitch = pitch.coerceIn(0.5f, 2.0f)
            val gain = volumePercent.coerceIn(0, 400) / 100f
            val sid = VoiceCatalog.findById(voiceId)?.sid ?: 0
            var sr = piperSampleRate

            // Pecah per kalimat: kalimat pertama langsung dihasilkan dan
            // dikirim ke pemutar, sisanya menyusul.
            val parts = splitSentences(cleanText)
            var sentAny = false
            var failed = false
            // completedAll = SELURUH bagian teks berhasil di-generate dan
            // di-emit utuh. Nilai balik TIDAK mensyaratkan !shouldStop()
            // di akhir — pada pola swipe, onStop() untuk ucapan BERIKUTNYA
            // rutin tiba tepat setelah ucapan ini selesai di-generate, dan
            // syarat lama membuat hasil ucapan lengkap dibuang dari cache.
            // Stop di TENGAH bagian tetap menandai tidak lengkap
            // (partTruncated) agar audio terpotong tidak masuk cache.
            var completedAll = true

            for (part in parts) {
                if (failed) { completedAll = false; break }
                if (shouldStop()) { completedAll = false; break }
                // VITS single-pass: satu kali jalan, tanpa langkah iteratif.
                val gc = GenerationConfig(sid = sid, speed = safeSpeed, silenceScale = 0.2f)
                var partTruncated = false
                val audio: GeneratedAudio = engine.generateWithConfigAndCallback(part, gc) { samples ->
                    if (shouldStop()) { partTruncated = true; 0 }
                    else if (samples.isEmpty()) 1 else {
                        val processed = if (abs(safePitch - 1f) < 0.01f) samples else resamplePitch(samples, safePitch)
                        val ok = emitWithSoftGain(processed, gain, emit)
                        if (ok) { sentAny = true; 1 } else { failed = true; 0 }
                    }
                }
                if (audio.sampleRate > 0) {
                    sr = audio.sampleRate
                    piperSampleRate = sr
                }
                if (partTruncated) { completedAll = false; break }
            }
            if (sentAny && completedAll && !failed) {
                // Hening penutup 80ms (diabaikan hasilnya: stop yang tiba di
                // sini tidak mengubah fakta audio sudah lengkap).
                emit(ByteArray((sr * 0.08).toInt() * 2))
                true
            } else false
        } catch (e: Throwable) { Log.e(TAG, "Synth gagal", e); false }
    }

    private fun splitSentences(text: String): List<String> {
        val sentences = text.split(Regex("(?<=[.!?…])\\s+|\\n+"))
            .map { it.trim() }.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        for (s in sentences) {
            if (s.length <= 180) { out.add(s); continue }
            // Kalimat panjang: pecah di koma/titik koma terdekat agar chunk pertama kecil.
            var rest = s
            while (rest.length > 180) {
                val cut = rest.lastIndexOfAny(charArrayOf(',', ';', ' '), 180)
                if (cut < 40) { out.add(rest); rest = ""; break }
                out.add(rest.substring(0, cut + 1).trim()); rest = rest.substring(cut + 1).trim()
            }
            if (rest.isNotEmpty()) out.add(rest)
        }
        if (out.isEmpty()) return listOf(text)
        // Pengaman teks terpotong: buktikan tidak ada isi yang hilang saat
        // pemecahan — gabungan semua potongan (tanpa spasi) harus sama
        // persis dengan teks asal (tanpa spasi). Bila tidak sama, jangan
        // ambil risiko: kirim teks UTUH dalam satu generate. Ucapan yang
        // sah harus dibacakan lengkap dari kata pertama sampai kata terakhir.
        val rejoined = out.joinToString("").replace(Regex("\\s+"), "")
        val original = text.replace(Regex("\\s+"), "")
        if (rejoined != original) {
            Log.w(TAG, "splitSentences: rekonstruksi tidak cocok, pakai teks utuh")
            return listOf(text)
        }
        return out
    }

    fun sampleRate(): Int = piperSampleRate

    private fun expandAcronyms(text: String): String {
        val map = mapOf("TTS" to "T T S", "CSR" to "C S R", "PLA" to "P L A", "AI" to "A I", "OK" to "O K", "HP" to "H P", "WiFi" to "Wi Fi")
        var r = text; for ((a, e) in map) r = r.replace(Regex("\\b$a\\b", RegexOption.IGNORE_CASE), e); return r
    }

    private fun emitWithSoftGain(samples: FloatArray, gain: Float, emit: (ByteArray) -> Boolean): Boolean {
        if (samples.isEmpty()) return true
        var off = 0
        while (off < samples.size) {
            val n = minOf(4096, samples.size - off)
            val pcm = ByteArray(n * 2); val buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until n) {
                val amp = samples[off + i] * gain
                val soft = if (gain > 1f) tanh(amp.toDouble()).toFloat() else amp
                buf.putShort((soft.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            if (!emit(pcm)) return false; off += n
        }; return true
    }

    private fun resamplePitch(inp: FloatArray, p: Float): FloatArray {
        if (inp.isEmpty()) return inp
        val len = (inp.size / p).roundToInt().coerceAtLeast(1)
        return FloatArray(len) { i -> val pos = i * p; val l = pos.toInt().coerceIn(0, inp.lastIndex); val r = (l + 1).coerceIn(0, inp.lastIndex); val f = pos - l; inp[l] * (1f - f) + inp[r] * f }
    }

    @Synchronized fun unload() {
        runCatching { piperTts?.free() }; piperTts = null
        loadedVoiceId = null; piperWarmedUp = false
    }
    companion object {
        private const val TAG = "PLA_TTS"
    }
}
