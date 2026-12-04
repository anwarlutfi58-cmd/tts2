package com.pla.tts

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

class TtsEngine(private val context: Context) {
    private var tts: OfflineTts? = null
    private var piperTts: OfflineTts? = null
    private var loadedVoiceId: String? = null
    private var nativeSampleRate = 24000
    private var piperSampleRate = 22050
    @Volatile private var warmedUp = false
    @Volatile private var piperWarmedUp = false

    fun isLoaded(voiceId: String): Boolean =
        voiceId == loadedVoiceId && (if (VoiceCatalog.isFast(voiceId)) piperTts != null else tts != null)

    @Synchronized
    fun load(voiceId: String, warmup: Boolean = true): Boolean {
        if (VoiceCatalog.isFast(voiceId)) return loadPiper(voiceId, warmup)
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

    // Mesin CEPAT Piper VITS (ronde 3): single-pass non-autoregressive —
    // SATU kali jalan jaringan per kalimat, tanpa langkah iteratif seperti
    // vector estimator Supertonic (numSteps=5). Inilah kelas mesin yang
    // membuat latensinya seorde Vocalizer (unit-selection juga sekali
    // jalan: cari-sambung, bukan generate iteratif).
    @Synchronized
    private fun loadPiper(voiceId: String, warmup: Boolean): Boolean {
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

        val fast = VoiceCatalog.isFast(voiceId)
        val engine = (if (fast) piperTts else tts) ?: return false

        return try {
            val safeSpeed = speechRate.coerceIn(0.5f, 3.0f)
            val safePitch = pitch.coerceIn(0.5f, 2.0f)
            val gain = volumePercent.coerceIn(0, 400) / 100f
            val sid = VoiceCatalog.findById(voiceId)?.sid ?: 0
            var sr = if (fast) piperSampleRate else nativeSampleRate

            // Pecah per kalimat: kalimat pertama langsung dihasilkan dan
            // dikirim ke pemutar, sisanya menyusul.
            val parts = splitSentences(cleanText)
            var sentAny = false
            var failed = false
            // completedAll = SELURUH bagian teks berhasil di-generate dan
            // di-emit utuh. PENTING (audit cache ronde 3): nilai balik TIDAK
            // lagi mensyaratkan !shouldStop() di akhir — pada pola swipe,
            // onStop() untuk ucapan BERIKUTNYA rutin tiba tepat setelah
            // ucapan ini selesai di-generate (balapan benang binder vs
            // benang sintesis), dan syarat lama membuat synthesize()
            // mengembalikan false sehingga service TIDAK PERNAH menyimpan
            // hasil ucapan itu ke cache. Kini: stop yang tiba SETELAH
            // bagian terakhir selesai tidak membatalkan keberhasilan;
            // stop di TENGAH bagian tetap menandai tidak lengkap
            // (partTruncated) agar audio terpotong tidak masuk cache.
            var completedAll = true

            for (part in parts) {
                if (failed) { completedAll = false; break }
                if (shouldStop()) { completedAll = false; break }
                val gc = if (fast) {
                    // VITS single-pass: tanpa numSteps, tanpa extra lang.
                    GenerationConfig(sid = sid, speed = safeSpeed, silenceScale = 0.2f)
                } else {
                    GenerationConfig(sid = sid, speed = safeSpeed, silenceScale = 0.1f, numSteps = NUM_STEPS)
                        .apply { extra = mapOf("lang" to "id") }
                }
                var partTruncated = false
                val audio: GeneratedAudio = engine.generateWithConfigAndCallback(part, gc) { samples ->
                    // Catatan: impl native (Supertonic v1.13.8) memanggil
                    // callback SEKALI per potongan SETELAH Process() selesai
                    // dan MENGABAIKAN nilai baliknya — generate yang sedang
                    // berjalan tidak bisa dibatalkan dari sini. Penghematan
                    // antrean: cek shouldStop SEBELUM tiap generate.
                    if (shouldStop()) { partTruncated = true; 0 }
                    else if (samples.isEmpty()) 1 else {
                        val processed = if (abs(safePitch - 1f) < 0.01f) samples else resamplePitch(samples, safePitch)
                        val ok = emitWithSoftGain(processed, gain, emit)
                        if (ok) { sentAny = true; 1 } else { failed = true; 0 }
                    }
                }
                if (audio.sampleRate > 0) {
                    sr = audio.sampleRate
                    if (fast) piperSampleRate = sr else nativeSampleRate = sr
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
        // Pengaman ronde 4 (teks terpotong): buktikan tidak ada isi yang
        // hilang saat pemecahan — gabungan semua potongan (tanpa spasi)
        // harus sama persis dengan teks asal (tanpa spasi). Bila tidak
        // sama karena alasan apa pun, jangan ambil risiko: kirim teks
        // UTUH dalam satu generate. Ucapan yang sah harus dibacakan
        // lengkap dari kata pertama sampai kata terakhir.
        val rejoined = out.joinToString("").replace(Regex("\\s+"), "")
        val original = text.replace(Regex("\\s+"), "")
        if (rejoined != original) {
            Log.w(TAG, "splitSentences: rekonstruksi tidak cocok, pakai teks utuh")
            return listOf(text)
        }
        return out
    }

    fun sampleRate(): Int =
        if (loadedVoiceId != null && VoiceCatalog.isFast(loadedVoiceId!!)) piperSampleRate else nativeSampleRate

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
        runCatching { tts?.free() }; tts = null
        runCatching { piperTts?.free() }; piperTts = null
        loadedVoiceId = null; warmedUp = false; piperWarmedUp = false
    }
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