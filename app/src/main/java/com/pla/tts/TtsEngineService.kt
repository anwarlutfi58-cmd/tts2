package com.pla.tts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import java.util.Locale

/**
 * Perbaikan latency (2026-12-03):
 * Versi lama menunda SETIAP ucapan 80ms (postDelayed untuk "mengumpulkan kata"),
 * lalu menjalankan sintesis berat di MAIN THREAD lewat Handler(Looper.getMainLooper()),
 * dengan antrean manual di atas antrean framework.
 *
 * Versi ini: onSynthesizeText diproses LANGSUNG dan sinkron di benang sintesis
 * yang disediakan framework TextToSpeechService (memang sekuensial per ucapan,
 * sehingga antrean + QUEUE_FLUSH standar tetap benar), tanpa jeda buatan,
 * tanpa benang utama. Model dipreload + di-warm-up di benang latar saat
 * onCreate agar ucapan pertama tidak membayar biaya load + warm-up.
 */
class TtsEngineService : TextToSpeechService() {
    private var engine: TtsEngine? = null
    private var voices: VoiceManager? = null
    @Volatile private var stopped = false
    @Volatile private var ready = false

    override fun onCreate() {
        super.onCreate()
        voices = VoiceManager(this)
        engine = TtsEngine(this)
        // Preload model + warm-up di benang latar: jangan sampai ucapan pertama
        // dari TalkBack/CSR yang membayar biaya ini.
        Thread {
            try {
                if (installed() && engine?.load(VoiceCatalog.defaultVoiceId(), warmup = true) == true) {
                    ready = true
                }
            } catch (_: Throwable) {}
        }.apply { name = "pla-tts-preload"; isDaemon = true }.start()
    }

    private fun installed() = voices?.isSupertonicInstalled() == true

    /** Load model bila belum siap. warmup=false di jalur ucapan agar cepat. */
    private fun ensureReady(voiceId: String = VoiceCatalog.defaultVoiceId(), warmup: Boolean = false): Boolean {
        if (ready && engine != null) return true
        return try {
            if (installed() && engine?.load(voiceId, warmup = warmup) == true) {
                ready = true; true
            } else false
        } catch (_: Throwable) { false }
    }

    private fun isIndonesian(l: String?): Boolean {
        if (l.isNullOrEmpty()) return false
        val s = l.lowercase().trim()
        return s == "ind" || s == "id" || s == "in" || s == "id-id" || s == "in-id" || s == "ind-idn"
    }

    override fun onIsLanguageAvailable(l: String?, c: String?, v: String?): Int {
        if (!isIndonesian(l)) return TextToSpeech.LANG_NOT_SUPPORTED
        if (!installed()) return TextToSpeech.LANG_MISSING_DATA
        return TextToSpeech.LANG_COUNTRY_AVAILABLE
    }

    override fun onLoadLanguage(l: String?, c: String?, v: String?): Int {
        val r = onIsLanguageAvailable(l, c, v)
        if (r >= TextToSpeech.LANG_AVAILABLE && !ready) {
            // Jangan blokir benang binder dengan load+warm-up: kerjakan di latar.
            Thread {
                try { ensureReady(warmup = true) } catch (_: Throwable) {}
            }.apply { name = "pla-tts-preload"; isDaemon = true }.start()
        }
        return r
    }

    override fun onGetLanguage(): Array<String> = arrayOf("ind", "IDN", "")

    override fun onGetVoices(): MutableList<Voice> {
        if (!installed()) return mutableListOf()
        return VoiceCatalog.INDONESIAN_VOICES.map { v ->
            Voice(v.id, Locale("id", "ID"), Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false,
                setOf(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS))
        }.toMutableList()
    }

    override fun onGetDefaultVoiceNameFor(l: String?, c: String?, v: String?) =
        if (onIsLanguageAvailable(l, c, v) >= TextToSpeech.LANG_AVAILABLE) VoiceCatalog.defaultVoiceId() else null

    override fun onIsValidVoiceName(n: String?) =
        if (n != null && VoiceCatalog.findById(n) != null && installed()) TextToSpeech.SUCCESS else TextToSpeech.ERROR

    override fun onLoadVoice(n: String?): Int {
        val r = onIsValidVoiceName(n)
        if (r == TextToSpeech.SUCCESS && !ready) {
            Thread {
                try { ensureReady(warmup = true) } catch (_: Throwable) {}
            }.apply { name = "pla-tts-preload"; isDaemon = true }.start()
        }
        return r
    }

    override fun onStop() {
        // Cukup set flag: loop penulisan audio di onSynthesizeText memeriksanya
        // di setiap chunk sehingga berhenti segera, tanpa menunggu ucapan selesai.
        stopped = true
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return

        val text = request.charSequenceText?.toString().orEmpty()
        if (text.isBlank()) { callback.done(); return }

        stopped = false

        val ps = PlaSettings(this)
        val voiceId = ps.activeVoice
        val speed = ps.speed.coerceIn(0.5f, 3.0f)
        val pitch = ps.pitch.coerceIn(0.5f, 2.0f)
        val vol = ps.volume

        try {
            // Jalur cepat: frasa umum yang sudah jadi PCM (assets/disk cache).
            val cached = PhraseCache.get(this, text, voiceId, speed, pitch, vol)
            if (cached != null) {
                // Sample rate harus yang asli dari model; pastikan engine siap
                // (tanpa warm-up) bila preload latar belum selesai.
                if (!ready) ensureReady(voiceId, warmup = false)
                val sr = engine?.sampleRate() ?: 24000
                if (callback.start(sr, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) {
                    try { callback.error(TextToSpeech.ERROR_OUTPUT) } catch (_: Throwable) {}
                    try { callback.done() } catch (_: Throwable) {}
                    return
                }
                var off = 0
                val max = callback.maxBufferSize.coerceAtLeast(1)
                while (off < cached.size && !stopped) {
                    val n = minOf(max, cached.size - off)
                    if (callback.audioAvailable(cached, off, n) != TextToSpeech.SUCCESS) break
                    off += n
                }
                if (stopped) try { callback.error(TextToSpeech.STOPPED) } catch (_: Throwable) {}
                try { callback.done() } catch (_: Throwable) {}
                return
            }

            val eng = engine ?: run {
                try { callback.error(TextToSpeech.ERROR_SERVICE) } catch (_: Throwable) {}
                try { callback.done() } catch (_: Throwable) {}
                return
            }
            // Load tanpa warm-up di jalur mendesak: warm-up sudah dikerjakan
            // preload latar; bila belum, ucapan ini sendiri yang memanaskan engine.
            if (!ensureReady(voiceId, warmup = false)) {
                try { callback.error(TextToSpeech.ERROR_SYNTHESIS) } catch (_: Throwable) {}
                try { callback.done() } catch (_: Throwable) {}
                return
            }

            // start() SEBELUM sintesis dimulai, lalu audio mengalir per chunk
            // (TtsEngine memecah teks per kalimat; kalimat pertama dikirim duluan).
            if (callback.start(eng.sampleRate(), AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) {
                try { callback.error(TextToSpeech.ERROR_OUTPUT) } catch (_: Throwable) {}
                try { callback.done() } catch (_: Throwable) {}
                return
            }

            var fail = false
            val ok = eng.synthesize(voiceId, text, speed, pitch, vol) { chunk ->
                if (stopped) false
                else {
                    val max = callback.maxBufferSize.coerceAtLeast(1)
                    var off = 0; var a = true
                    while (off < chunk.size && a) {
                        val n = minOf(max, chunk.size - off)
                        a = callback.audioAvailable(chunk, off, n) == TextToSpeech.SUCCESS
                        off += n
                    }
                    if (!a) fail = true; a
                }
            }

            when {
                stopped -> try { callback.error(TextToSpeech.STOPPED) } catch (_: Throwable) {}
                fail -> try { callback.error(TextToSpeech.ERROR_OUTPUT) } catch (_: Throwable) {}
                !ok -> try { callback.error(TextToSpeech.ERROR_SYNTHESIS) } catch (_: Throwable) {}
            }
            try { callback.done() } catch (_: Throwable) {}
        } catch (e: Throwable) {
            try { callback.error(TextToSpeech.ERROR_SYNTHESIS) } catch (_: Throwable) {}
            try { callback.done() } catch (_: Throwable) {}
        }
    }

    override fun onDestroy() {
        stopped = true
        try { engine?.unload() } catch (_: Throwable) {}
        ready = false; super.onDestroy()
    }
}
