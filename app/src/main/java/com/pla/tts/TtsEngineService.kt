package com.pla.tts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import java.util.Locale

class TtsEngineService : TextToSpeechService() {
    private var engine: TtsEngine? = null
    private var voices: VoiceManager? = null
    @Volatile private var stopped = false
    @Volatile private var ready = false

    override fun onCreate() {
        super.onCreate()
        voices = VoiceManager(this); engine = TtsEngine(this)
    }

    private fun installed() = voices?.isSupertonicInstalled() == true

    private fun ensureReady() {
        if (ready) return
        try { if (installed() && engine?.load(VoiceCatalog.defaultVoiceId()) == true) ready = true } catch (_: Throwable) {}
    }

    private fun isIndonesian(l: String?): Boolean {
        if (l.isNullOrEmpty()) return false; val s = l.lowercase().trim()
        return s == "ind" || s == "id" || s == "in" || s == "id-id" || s == "in-id" || s == "ind-idn"
    }

    override fun onIsLanguageAvailable(l: String?, c: String?, v: String?): Int {
        if (!isIndonesian(l)) return TextToSpeech.LANG_NOT_SUPPORTED
        if (!installed()) return TextToSpeech.LANG_MISSING_DATA
        return TextToSpeech.LANG_COUNTRY_AVAILABLE
    }

    override fun onLoadLanguage(l: String?, c: String?, v: String?): Int {
        val r = onIsLanguageAvailable(l, c, v); if (r >= TextToSpeech.LANG_AVAILABLE) ensureReady(); return r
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

    override fun onLoadVoice(n: String?): Int { val r = onIsValidVoiceName(n); if (r == TextToSpeech.SUCCESS) ensureReady(); return r }
    override fun onStop() { stopped = true }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return; stopped = false
        try {
            val text = request.charSequenceText?.toString().orEmpty()
            if (text.isBlank()) { callback.done(); return }
            val ps = PlaSettings(this)
            val voiceId = request.voiceName?.let { VoiceCatalog.findById(it)?.id } ?: ps.activeVoice
            val sysRate = request.speechRate.takeIf { it > 0 }?.div(100f) ?: 1f
            val speed = (sysRate * ps.speed).coerceIn(0.5f, 3.0f)
            val sysPitch = request.pitch.takeIf { it > 0 }?.div(100f) ?: 1f
            val pitch = (sysPitch * ps.pitch).coerceIn(0.5f, 2.0f)

            val cached = PhraseCache.get(this, text, voiceId, speed, pitch, ps.volume)
            if (cached != null) {
                val sr = engine?.sampleRate() ?: 24000
                callback.start(sr, AudioFormat.ENCODING_PCM_16BIT, 1)
                var off = 0; val max = callback.maxBufferSize.coerceAtLeast(1)
                while (off < cached.size && !stopped) { val n = minOf(max, cached.size - off); callback.audioAvailable(cached, off, n); off += n }
                callback.done(); return
            }

            val eng = engine ?: run { callback.error(TextToSpeech.ERROR_SERVICE); callback.done(); return }
            if (!ready) { if (!eng.load(voiceId)) { callback.error(TextToSpeech.ERROR_SYNTHESIS); callback.done(); return }; ready = true }
            val started = callback.start(eng.sampleRate(), AudioFormat.ENCODING_PCM_16BIT, 1)
            if (started != TextToSpeech.SUCCESS) { callback.error(TextToSpeech.ERROR_OUTPUT); callback.done(); return }

            var fail = false
            val ok = eng.synthesize(voiceId, text, speed, pitch, ps.volume) { chunk ->
                if (stopped) false else {
                    val max = callback.maxBufferSize.coerceAtLeast(1); var off = 0; var a = true
                    while (off < chunk.size && a) { val n = minOf(max, chunk.size - off); a = callback.audioAvailable(chunk, off, n) == TextToSpeech.SUCCESS; off += n }
                    if (!a) fail = true; a
                }
            }
            when { stopped -> callback.error(TextToSpeech.STOPPED); fail -> callback.error(TextToSpeech.ERROR_OUTPUT); !ok -> callback.error(TextToSpeech.ERROR_SYNTHESIS) }
            callback.done()
        } catch (e: Throwable) { try { callback.error(TextToSpeech.ERROR_SYNTHESIS) } catch (_: Throwable) {}; try { callback.done() } catch (_: Throwable) {} }
    }

    override fun onDestroy() { try { engine?.unload() } catch (_: Throwable) {}; ready = false; super.onDestroy() }
}