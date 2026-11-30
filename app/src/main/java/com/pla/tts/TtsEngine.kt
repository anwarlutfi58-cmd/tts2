package com.pla.tts

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

class TtsEngine(private val context: Context) {
    private var tts: OfflineTts? = null
    private var loadedVoiceId: String? = null
    private var nativeSampleRate = 24000 // Supertonic default 24kHz
    @Volatile private var warmedUp = false

    @Synchronized
    fun load(voiceId: String): Boolean {
        // Jika voice sama dan model masih hidup, skip reload (hemat RAM & waktu)
        if (voiceId == loadedVoiceId && tts != null) return true
        
        // Unload model lama SEBELUM load baru (krusial untuk RAM 4GB)
        unload()
        
        val vm = VoiceManager(context)
        if (!vm.isInstalled(voiceId)) return false

        return try {
            val config = when {
                voiceId.startsWith("supertonic") -> createSupertonicConfig(vm)
                else -> createPiperConfig(vm) // Fallback ke Piper jika ada
            }

            val created = OfflineTts(assetManager = null, config = config)
            nativeSampleRate = created.sampleRate().takeIf { it > 0 } ?: 24000
            tts = created; loadedVoiceId = voiceId
            
            warmup(created)
            Log.i("PLA_TTS", "Loaded: $voiceId SR=$nativeSampleRate")
            true
        } catch (e: Throwable) { 
            Log.e("PLA_TTS", "Load gagal: $voiceId", e); unload(); false 
        }
    }

    private fun createSupertonicConfig(vm: VoiceManager): OfflineTtsConfig {
        val dir = File(context.filesDir, "voices/${VoiceCatalog.SUPERTONIC_DIR}")
        return OfflineTtsConfig(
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
                numThreads = 4, // Pakai 4 thread untuk Helio G85
                debug = false,
                provider = "cpu"
            ),
            maxNumSentences = 1,
            silenceScale = 0.1f
        )
    }

    private fun createPiperConfig(vm: VoiceManager): OfflineTtsConfig {
        // Implementasi Piper config sebagai fallback (bisa diisi nanti)
        throw UnsupportedOperationException("Piper config belum diimplementasi di Tahap 1")
    }

    private fun warmup(engine: OfflineTts) {
        if (warmedUp) return
        try { 
            engine.generateWithConfigAndCallback(
                "tes.", 
                GenerationConfig(sid = 0, speed = 1f, silenceScale = 0.1f)
            ) { 1 }
            warmedUp = true 
        } catch (_: Throwable) { warmedUp = true }
    }

    @Synchronized
    fun synthesize(
        voiceId: String, text: String, speechRate: Float, pitch: Float,
        volumePercent: Int = 150, emit: (ByteArray) -> Boolean
    ): Boolean {
        if (!load(voiceId)) return false
        val cleanText = expandAcronyms(text.trim())
        if (cleanText.isBlank()) return true
        val engine = tts ?: return false

        return try {
            val safeSpeed = speechRate.coerceIn(0.5f, 3.0f)
            val safePitch = pitch.coerceIn(0.5f, 2.0f)
            val gain = volumePercent.coerceIn(0, 400) / 100f
            var sentAny = false; var failed = false; var total = 0; var sr = nativeSampleRate

            // Ekstrak SID dari voiceId (format: supertonic-id-speaker-X)
            val sid = voiceId.substringAfterLast("-").toIntOrNull() ?: 0
            val gc = GenerationConfig(sid = sid, speed = safeSpeed, silenceScale = 0.1f)
            
            val audio: GeneratedAudio = engine.generateWithConfigAndCallback(cleanText, gc) { samples ->
                if (samples.isEmpty()) 1
                else {
                    total += samples.size
                    val processed = if (abs(safePitch - 1f) < 0.01f) samples else resamplePitch(samples, safePitch)
                    val ok = emitWithSoftGain(processed, gain, emit)
                    if (ok) { sentAny = true; 1 } else { failed = true; 0 }
                }
            }

            if (audio.sampleRate > 0) { sr = audio.sampleRate; nativeSampleRate = sr }

            // Trailing silence 80ms agar kata terakhir tidak terpotong
            if (sentAny && !failed) {
                val padSamples = (sr * 0.08).toInt()
                emit(ByteArray(padSamples * 2))
                runCatching { VoiceManager(context).markTested(sr, total + padSamples) }
                true
            } else false
        } catch (e: Throwable) { Log.e("PLA_TTS", "Synth gagal", e); false }
    }

    fun sampleRate(): Int = nativeSampleRate

    private fun expandAcronyms(text: String): String {
        val acronyms = mapOf(
            "TTS" to "T T S", "CSR" to "C S R", "PLA" to "P L A",
            "AI" to "A I", "UI" to "U I", "APK" to "A P K",
            "URL" to "U R L", "SMS" to "S M S", "GPS" to "G P S",
            "WiFi" to "Wi Fi", "USB" to "U S B", "RAM" to "R A M",
            "ROM" to "R O M", "CPU" to "C P U", "GPU" to "G P U",
            "HP" to "H P", "WA" to "W A", "IG" to "I G",
            "FB" to "F B", "YT" to "Y T", "TV" to "T V",
            "ID" to "I D", "OK" to "O K"
        )
        var result = text
        for ((acr, exp) in acronyms) result = result.replace(Regex("\\b$acr\\b", RegexOption.IGNORE_CASE), exp)
        return result
    }

    private fun emitWithSoftGain(samples: FloatArray, gain: Float, emit: (ByteArray) -> Boolean): Boolean {
        if (samples.isEmpty()) return true
        val chunk = 4096; var off = 0
        while (off < samples.size) {
            val n = minOf(chunk, samples.size - off)
            val pcm = ByteArray(n * 2)
            val buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until n) {
                val amplified = samples[off + i] * gain
                val softened = if (gain > 1f) tanh(amplified.toDouble()).toFloat() else amplified
                val v = (softened.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                buf.putShort(v.toShort())
            }
            if (!emit(pcm)) return false
            off += n
        }
        return true
    }

    private fun resamplePitch(inp: FloatArray, p: Float): FloatArray {
        if (inp.isEmpty()) return inp
        val len = (inp.size / p).roundToInt().coerceAtLeast(1)
        return FloatArray(len) { i -> val pos = i * p; val l = pos.toInt().coerceIn(0, inp.lastIndex); val r = (l + 1).coerceIn(0, inp.lastIndex); val f = pos - l; inp[l] * (1f - f) + inp[r] * f }
    }

    @Synchronized fun unload() { 
        runCatching { tts?.free() }; tts = null; loadedVoiceId = null; warmedUp = false 
    }
}