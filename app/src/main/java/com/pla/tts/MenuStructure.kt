package com.pla.tts

/**
 * Struktur menu utama PLA TTS (2026-12-07, perintah Lutfi: menu dirapikan
 * seperti WhatsApp — dikelompokkan, satu baris satu menu, tiap baris
 * membuka halamannya sendiri).
 *
 * Objek ini MURNI data (tanpa Android) agar bisa diuji di komputer:
 * setiap baris menu wajib punya halaman tujuan di MenuPageActivity, dan
 * setiap halaman yang dikenal wajib muncul tepat satu kali di daftar ini.
 */
object MenuStructure {
    data class Item(val pageId: String, val title: String, val subtitle: String)
    data class Group(val title: String, val items: List<Item>)

    const val PAGE_SUARA = "suara"
    const val PAGE_MODEL = "model"
    const val PAGE_TES = "tes"
    const val PAGE_KECEPATAN = "kecepatan"
    const val PAGE_NADA = "nada"
    const val PAGE_VOLUME = "volume"
    const val PAGE_CACHE = "cache"
    const val PAGE_TENTANG = "tentang"

    val ALL_PAGES = listOf(
        PAGE_SUARA, PAGE_MODEL, PAGE_TES,
        PAGE_KECEPATAN, PAGE_NADA, PAGE_VOLUME,
        PAGE_CACHE, PAGE_TENTANG
    )

    val GROUPS: List<Group> = listOf(
        Group("Suara", listOf(
            Item(PAGE_SUARA, "Pilih Suara", "Suara Bahasa Indonesia yang dipakai"),
            Item(PAGE_MODEL, "Model Suara Piper", "Unduh atau hapus model suara 65MB"),
            Item(PAGE_TES, "Tes Suara", "Coba bacakan teks contoh")
        )),
        Group("Pengaturan Bacaan", listOf(
            Item(PAGE_KECEPATAN, "Kecepatan", "Atur kecepatan bicara"),
            Item(PAGE_NADA, "Nada", "Atur tinggi nada suara"),
            Item(PAGE_VOLUME, "Volume", "Atur volume suara aplikasi")
        )),
        Group("Penyimpanan", listOf(
            Item(PAGE_CACHE, "Cache Frasa", "Suara label yang sering diulang agar langsung bunyi")
        )),
        Group("Lainnya", listOf(
            Item(PAGE_TENTANG, "Tentang", "Info aplikasi dan cara memakai di CSR/TalkBack")
        ))
    )

    fun itemFor(pageId: String): Item? =
        GROUPS.flatMap { it.items }.find { it.pageId == pageId }
}
