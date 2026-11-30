package com.pla.tts

object VoiceCatalog {
    // Supertonic-3 Package Info
    const val SUPERTONIC_ID = "supertonic-3-id"
    const val SUPERTONIC_URL = 
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/" +
        "tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"
    const val SUPERTONIC_DIR = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
    
    // Daftar 10 Speaker Bahasa Indonesia (SID 0-9)
    val INDONESIAN_VOICES = listOf(
        "supertonic-id-speaker-0" to 0,
        "supertonic-id-speaker-1" to 1,
        "supertonic-id-speaker-2" to 2,
        "supertonic-id-speaker-3" to 3,
        "supertonic-id-speaker-4" to 4,
        "supertonic-id-speaker-5" to 5,
        "supertonic-id-speaker-6" to 6,
        "supertonic-id-speaker-7" to 7,
        "supertonic-id-speaker-8" to 8,
        "supertonic-id-speaker-9" to 9
    )

    // File wajib Supertonic-3 (berbeda total dari Piper)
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
}