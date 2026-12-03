package com.pla.tts

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

class TtsEngine(private val context: Context) {
    private var tts: OfflineTts? = null
    private var loadedVoiceId: String? = null
    private var nativeSampleRate = 24000
    @Volatile private var warmedUp = false

    @Synchronized
    fun load(voiceId: String, warmup: Boolean = true): Boolean {
        if (voiceId == loadedVoiceId && tts != null) return true
        unload()
        val vm = VoiceManager(context)
        if (!vm.isSupertonicInstalled()) return false

        return try {
            val dir = vm.supertonicDir
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = File(dir, "duration_predictor.int8.onnx").absolutePath,
                        textEncoder = File(dir, "text_encoder.int8.onnx").absolutePath,
                        vectorEstimator = File(dir, "vector_estimator.int8.onnx").absolutePath,
                        vocoder = File(dir, "vocoder.int8.onnx").absolutePath,
                        ttsJson = File(dir, "tts.json").absolutePath,
                        unicodeIndexer = File(dir, "unicode_indexer.bin").absolutePath,
                        voiceStyle = File(dir, "voice.bin").absolutePath
                    ),
                    // 4 thread terbukti dipakai PR Supertonic-3 Sherpa; jangan
                    // melebihi jumlah core (oversubscription justru melambatkan).
                    numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2)),
                    debug = false, provider = "cpu"
                ),
                maxNumSentences = 1, silenceScale = 0.1f
            )
            val created = OfflineTts(assetManager = null, config = config)
            nativeSampleRate = created.sampleRate().takeIf { it > 0 } ?: 24000
            tts = created; loadedVoiceId = voiceId
            // Warm-up hanya bila diminta (preload di benang latar). Jalur ucapan
            // mendesak memanggil load(warmup=false) agar sintesis "tes." tidak
            // menghalangi audio pertama.
            if (warmup) warmup(created) else warmedUp = true
            Log.i(TAG, "Loaded $voiceId SR=$nativeSampleRate")
            true
        } catch (e: Throwable) { Log.e(TAG, "Load gagal", e); unload(); false }
    }

    private fun warmup(engine: OfflineTts) {
        if (warmedUp) return
        try {
            val gc = GenerationConfig(sid = 0, speed = 1f, silenceScale = 0.1f, numSteps = NUM_STEPS)
            gc.extra = mapOf("lang" to "id")
            engine.generateWithConfigAndCallback("tes.", gc) { 1 }
            warmedUp = true
        } catch (_: Throwable) { warmedUp = true }
    }

    @Synchronized
    fun synthesize(voiceId: String, text: String, speechRate: Float, pitch: Float, volumePercent: Int = 150, shouldStop: () -> Boolean = { false }, emit: (ByteArray) -> Boolean): Boolean {
        // warmup=false: jalur ucapan tidak boleh menunggu sintesis warm-up.
        if (!load(voiceId, warmup = false)) return false
        val cleanText = expandAcronyms(text.trim())
        if (cleanText.isBlank()) return true
        val engine = tts ?: return false

        return try {
            val safeSpeed = speechRate.coerceIn(0.5f, 3.0f)
            val safePitch = pitch.coerceIn(0.5f, 2.0f)
            val gain = volumePercent.coerceIn(0, 400) / 100f
            var sentAny = false; var failed = false; var sr = nativeSampleRate
            val sid = VoiceCatalog.findById(voiceId)?.sid ?: 0

            // Pecah per kalimat (kalimat sangat panjang dipecah lagi di koma/titik koma):
            // kalimat pertama langsung dihasilkan dan dikirim ke pemutar, sisanya menyusul.
            // Sebelumnya seluruh teks dikirim dalam SATU panggilan generate sehingga
            // audio pertama harus menunggu pemrosesan teks utuh.
            for (part in splitSentences(cleanText)) {
                // Batalkan SEBELUM generate kalimat berikutnya dimulai: ucapan
                // yang sudah dipotong TalkBack/CSR tidak boleh membayar inferensi lagi.
                if (failed || shouldStop()) break
                val gc = GenerationConfig(sid = sid, speed = safeSpeed, silenceScale = 0.1f, numSteps = NUM_STEPS)
                gc.extra = mapOf("lang" to "id")

                val audio: GeneratedAudio = engine.generateWithConfigAndCallback(part, gc) { samples ->
                    // Catatan: impl native Supertonic v1.13.8 memanggil callback
                    // SEKALI per potongan teks SETELAH Process() selesai dan
                    // MENGABAIKAN nilai baliknya — generate yang sedang berjalan
                    // tidak bisa dibatalkan dari sini. Karena itu penghematan
                    // antrean dilakukan dengan: cek shouldStop SEBELUM tiap
                    // generate (di atas), cache untuk label berulang, dan di
                    // sini cukup melewatkan emit bila sudah di-stop.
                    if (shouldStop()) 0
                    else if (samples.isEmpty()) 1 else {
                        val processed = if (abs(safePitch - 1f) < 0.01f) samples else resamplePitch(samples, safePitch)
                        val ok = emitWithSoftGain(processed, gain, emit)
                        if (ok) { sentAny = true; 1 } else { failed = true; 0 }
                    }
                }
                if (audio.sampleRate > 0) { sr = audio.sampleRate; nativeSampleRate = sr }
            }
            if (sentAny && !failed && !shouldStop()) {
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
        return if (out.isEmpty()) listOf(text) else out
    }

    fun sampleRate(): Int = nativeSampleRate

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

    @Synchronized fun unload() { runCatching { tts?.free() }; tts = null; loadedVoiceId = null; warmedUp = false }
    companion object {
        private const val TAG = "PLA_TTS"
        // Langkah denoising vector estimator Supertonic. Kode lama tidak menyetel
        // numSteps sama sekali: nilai efektifnya 5 dari default GenerationConfig
        // Kotlin Sherpa v1.13.8 (Tts.kt: numSteps = 5; fallback native juga 5).
        // Disetel eksplisit 5 di sini agar tidak berubah diam-diam bila default
        // library bergeser ke 8 (nilai contoh C++/CLI resmi Supertonic-3) —
        // 5 adalah rekomendasi "balanced" Supertone dan batas bawah rentang
        // aman Sherpa (5-12), jadi mutu tetap aman.
        const val NUM_STEPS = 5
    }
}