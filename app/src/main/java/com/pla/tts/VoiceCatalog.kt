package com.pla.tts

object VoiceCatalog {
    const val SUPERTONIC_ID = "supertonic-3-id"
    const val SUPERTONIC_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/" +
        "tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"
    const val SUPERTONIC_DIR = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"

    data class VoiceEntry(val id: String, val name: String, val sid: Int)

    val INDONESIAN_VOICES = listOf(
        VoiceEntry("supertonic-id-0", "Indonesia — Suara 1", 0),
        VoiceEntry("supertonic-id-1", "Indonesia — Suara 2", 1),
        VoiceEntry("supertonic-id-2", "Indonesia — Suara 3", 2),
        VoiceEntry("supertonic-id-3", "Indonesia — Suara 4", 3),
        VoiceEntry("supertonic-id-4", "Indonesia — Suara 5", 4),
        VoiceEntry("supertonic-id-5", "Indonesia — Suara 6", 5),
        VoiceEntry("supertonic-id-6", "Indonesia — Suara 7", 6),
        VoiceEntry("supertonic-id-7", "Indonesia — Suara 8", 7),
        VoiceEntry("supertonic-id-8", "Indonesia — Suara 9", 8),
        VoiceEntry("supertonic-id-9", "Indonesia — Suara 10", 9)
    )

    val SUPERTONIC_FILES = listOf(
        "duration_predictor.int8.onnx",
        "text_encoder.int8.onnx",
        "vector_estimator.int8.onnx",
        "vocoder.int8.onnx",
        "tts.json",
        "unicode_indexer.bin",
        "voice.bin"
    )

    const val SAMPLE_TEXT = "Halo, apa kabar? Ini suara Bahasa Indonesia dari PLA TTS."

    fun findById(id: String): VoiceEntry? = INDONESIAN_VOICES.find { it.id == id }
    fun defaultVoiceId(): String = INDONESIAN_VOICES.first().id
}