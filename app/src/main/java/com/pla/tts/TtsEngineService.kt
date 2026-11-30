package com.pla.tts

import android.media.AudioFormat
import android.os.Handler
import android.os.Looper
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

class TtsEngineService : TextToSpeechService() {
    private var engine: TtsEngine? = null
    private var voices: VoiceManager? = null
    @Volatile private var stopped = false
    @Volatile private var ready = false

    // Antrian teks: gabungkan kata-kata cepat menjadi satu frasa sebelum sintesis
    private val textQueue = ConcurrentLinkedQueue<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var pendingCallback: SynthesisCallback? = null
    private var pendingStarted = false
    private val flushRunnable = Runnable { flushQueue() }

    override fun onCreate() {
        super.onCreate()
        voices = VoiceManager(this)
        engine = TtsEngine(this)
    }

    private fun installed() = voices?.isSupertonicInstalled() == true

    private fun ensureReady() {
        if (ready) return
        try {
            if (installed() && engine?.load(VoiceCatalog.defaultVoiceId()) == true) ready = true
        } catch (_: Throwable) {}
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
        if (r >= TextToSpeech.LANG_AVAILABLE) ensureReady()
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
        if (r == TextToSpeech.SUCCESS) ensureReady()
        return r
    }

    override fun onStop() {
        stopped = true
        handler.removeCallbacks(flushRunnable)
        textQueue.clear()
        pendingCallback?.let { cb ->
            try { cb.error(TextToSpeech.STOPPED) } catch (_: Throwable) {}
            try { cb.done() } catch (_: Throwable) {}
        }
        pendingCallback = null
        pendingStarted = false
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return

        val text = request.charSequenceText?.toString().orEmpty()
        if (text.isBlank()) { callback.done(); return }

        // Jika ada synthesis berjalan dan ini QUEUE_ADD, tambahkan ke antrian
        // Jika QUEUE_FLUSH atau tidak ada yang berjalan, proses langsung
        val isFlush = request.queueMode == TextToSpeech.QUEUE_FLUSH

        if (isFlush) {
            // Batalkan yang sebelumnya
            stopped = true
            handler.removeCallbacks(flushRunnable)
            textQueue.clear()
            pendingCallback?.let { cb ->
                try { cb.error(TextToSpeech.STOPPED) } catch (_: Throwable) {}
                try { cb.done() } catch (_: Throwable) {}
            }
            pendingCallback = null
            pendingStarted = false

            // Mulai baru
            stopped = false
            textQueue.add(text)
            pendingCallback = callback

            // Tunggu 50ms untuk kumpulkan kata-kata cepat sebelum sintesis
            handler.postDelayed(flushRunnable, 50)
        } else {
            // QUEUE_ADD: tambahkan ke antrian
            textQueue.add(text)
            if (!handler.hasCallbacks(flushRunnable)) {
                pendingCallback = callback
                handler.postDelayed(flushRunnable, 50)
            }
        }
    }

    private fun flushQueue() {
        if (stopped) return

        // Gabungkan semua kata di antrian jadi satu frasa
        val combined = StringBuilder()
        while (textQueue.isNotEmpty()) {
            val word = textQueue.poll() ?: break
            if (combined.isNotEmpty()) combined.append(" ")
            combined.append(word)
        }

        val text = combined.toString()
        if (text.isBlank()) {
            pendingCallback?.let { try { it.done() } catch (_: Throwable) {} }
            pendingCallback = null; pendingStarted = false
            return
        }

        val callback = pendingCallback ?: return
        val ps = PlaSettings(this)
        val voiceId = ps.activeVoice
        val speed = ps.speed.coerceIn(0.5f, 3.0f)
        val pitch = ps.pitch.coerceIn(0.5f, 2.0f)
        val vol = ps.volume

        try {
            // Cek cache dulu
            val cached = PhraseCache.get(this, text, voiceId, speed, pitch, vol)
            if (cached != null) {
                val sr = engine?.sampleRate() ?: 24000
                if (!pendingStarted) {
                    callback.start(sr, AudioFormat.ENCODING_PCM_16BIT, 1)
                    pendingStarted = true
                }
                var off = 0
                val max = callback.maxBufferSize.coerceAtLeast(1)
                while (off < cached.size && !stopped) {
                    val n = minOf(max, cached.size - off)
                    callback.audioAvailable(cached, off, n)
                    off += n
                }
                callback.done()
                pendingCallback = null; pendingStarted = false
                return
            }

            // Neural synthesis
            val eng = engine ?: run {
                callback.error(TextToSpeech.ERROR_SERVICE); callback.done()
                pendingCallback = null; pendingStarted = false; return
            }
            if (!ready) {
                if (!eng.load(voiceId)) {
                    callback.error(TextToSpeech.ERROR_SYNTHESIS); callback.done()
                    pendingCallback = null; pendingStarted = false; return
                }
                ready = true
            }

            if (!pendingStarted) {
                val started = callback.start(eng.sampleRate(), AudioFormat.ENCODING_PCM_16BIT, 1)
                if (started != TextToSpeech.SUCCESS) {
                    callback.error(TextToSpeech.ERROR_OUTPUT); callback.done()
                    pendingCallback = null; pendingStarted = false; return
                }
                pendingStarted = true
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
                stopped -> callback.error(TextToSpeech.STOPPED)
                fail -> callback.error(TextToSpeech.ERROR_OUTPUT)
                !ok -> callback.error(TextToSpeech.ERROR_SYNTHESIS)
            }
            callback.done()
        } catch (e: Throwable) {
            try { callback.error(TextToSpeech.ERROR_SYNTHESIS) } catch (_: Throwable) {}
            try { callback.done() } catch (_: Throwable) {}
        }
        pendingCallback = null; pendingStarted = false

        // Jika ada kata baru masuk saat sintesis berjalan, proses lagi
        if (textQueue.isNotEmpty() && !stopped) {
            handler.postDelayed(flushRunnable, 50)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(flushRunnable)
        try { engine?.unload() } catch (_: Throwable) {}
        ready = false; super.onDestroy()
    }
}