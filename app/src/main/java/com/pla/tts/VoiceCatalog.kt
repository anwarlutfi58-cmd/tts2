package com.pla.tts

object VoiceCatalog {
    const val SUPERTONIC_ID = "supertonic-3-id"
    const val SUPERTONIC_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/" +
        "tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"
    const val SUPERTONIC_DIR = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"

    // Mesin CEPAT (ronde 3): Piper VITS Indonesia single-pass — untuk
    // TalkBack/CSR yang butuh latensi rendah seperti Vocalizer. Supertonic
    // (diffusion, numSteps iteratif) secara arsitektur tidak bisa menyamai
    // latensi unit-selection/single-pass; lihat tts2-latency-analysis.md.
    const val PIPER_ID = "piper-id-cepat"
    const val PIPER_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/" +
        "tts-models/vits-piper-id_ID-news_tts-medium.tar.bz2"
    const val PIPER_DIR = "vits-piper-id_ID-news_tts-medium"
    const val PIPER_MODEL = "id_ID-news_tts-medium.onnx"
    val PIPER_FILES = listOf(PIPER_MODEL, "tokens.txt")

    data class VoiceEntry(val id: String, val name: String, val sid: Int, val fast: Boolean = false)

    val FAST_VOICES = listOf(
        VoiceEntry(PIPER_ID, "Indonesia — CEPAT Piper (untuk TalkBack)", 0, fast = true)
    )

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

    val ALL_VOICES: List<VoiceEntry> = FAST_VOICES + INDONESIAN_VOICES

    fun findById(id: String): VoiceEntry? = ALL_VOICES.find { it.id == id }
    fun isFast(id: String): Boolean = findById(id)?.fast == true
    fun defaultVoiceId(): String = INDONESIAN_VOICES.first().id

    // Sample rate TETAP per mesin (dari tts.json Supertonic: ae.sample_rate
    // = 44100; halaman model resmi Sherpa untuk Piper id_ID: 22050). Dipakai
    // jalur cache agar PCM cache bisa diputar TANPA memuat model dulu —
    // di ronde 2 jalur cache memanggil ensureReady() (muat model 122MB
    // secara sinkron) sebelum memutar cache, jadi "instan" pun ikut lambat
    // setiap proses service dibuat ulang.
    fun sampleRateFor(id: String): Int = if (isFast(id)) 22050 else 44100
}