package com.pla.tts

object VoiceCatalog {
    // Satu-satunya mesin sejak 2026-12-07 (perintah Lutfi): Piper VITS
    // Indonesia single-pass — satu kali jalan per kalimat, tanpa langkah
    // iteratif, kelas mesin yang latensinya seorde Vocalizer. Mesin lama
    // (diffusion) dihapus total dari aplikasi karena di HP Lutfi tetap
    // lambat dan bacaannya terpotong; lihat tts2-latency-analysis.md.
    const val PIPER_ID = "piper-id-cepat"
    const val PIPER_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/" +
        "tts-models/vits-piper-id_ID-news_tts-medium.tar.bz2"
    const val PIPER_DIR = "vits-piper-id_ID-news_tts-medium"
    const val PIPER_MODEL = "id_ID-news_tts-medium.onnx"
    val PIPER_FILES = listOf(PIPER_MODEL, "tokens.txt")

    data class VoiceEntry(val id: String, val name: String, val sid: Int, val fast: Boolean = false)

    val ALL_VOICES: List<VoiceEntry> = listOf(
        VoiceEntry(PIPER_ID, "Indonesia — Piper (Cepat, untuk TalkBack/CSR)", 0, fast = true)
    )

    const val SAMPLE_TEXT = "Halo, apa kabar? Ini suara Bahasa Indonesia dari PLA TTS."

    fun findById(id: String): VoiceEntry? = ALL_VOICES.find { it.id == id }
    fun isFast(id: String): Boolean = findById(id)?.fast == true
    fun defaultVoiceId(): String = PIPER_ID

    // Sample rate TETAP mesin Piper (halaman model resmi Sherpa untuk
    // Piper id_ID: 22050). Dipakai jalur cache agar PCM cache bisa diputar
    // TANPA memuat model dulu.
    fun sampleRateFor(id: String): Int = 22050
}
