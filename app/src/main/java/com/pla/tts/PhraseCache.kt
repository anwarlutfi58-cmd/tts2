package com.pla.tts

import android.content.Context
import java.io.File
import java.security.MessageDigest

object PhraseCache {
    private const val MAX_ENTRIES = 500
    
    // Frasa UI umum yang sering muncul di TalkBack/CSR
    val COMMON_PHRASES = listOf(
        "Tombol", "Kembali", "Beranda", "Terakhir", "Layar utama",
        "Kotak centang", "Dicentang", "Tidak dicentang", "Aktif", "Nonaktif",
        "Link", "Gambar", "Foto", "Video", "Ikon", "Menu",
        "Tutup", "Buka", "Simpan", "Hapus", "Batal", "OK", "Ya", "Tidak",
        "Cari", "Pengaturan", "Notifikasi", "Pesan", "Telepon", "Kontak",
        "Galeri", "Kamera", "Musik", "File", "Unduhan", "Aplikasi",
        "Geser ke atas", "Geser ke bawah", "Geser kiri", "Geser kanan",
        "Ketuk dua kali", "Tahan", "Seret", "Lepaskan",
        "Daftar", "Grid", "Tab", "Panel", "Dialog", "Popup",
        "Sebelumnya", "Selanjutnya", "Pertama", "Halaman",
        "Memuat", "Selesai", "Gagal", "Berhasil", "Menunggu", "Diproses",
        "Teks", "Judul", "Subjudul", "Paragraf", "Kalimat", "Kata",
        "Nama pengguna", "Kata sandi", "Email", "Nomor telepon", "Alamat",
        "Kirim", "Terima", "Balas", "Teruskan", "Bagikan", "Salin", "Tempel",
        "Putar", "Jeda", "Berhenti", "Rekam", "Volume", "Bisu",
        "WiFi", "Bluetooth", "Data seluler", "Mode pesawat", "Lokasi",
        "Baterai", "Penyimpanan", "RAM", "CPU", "Jaringan", "Sinyal",
        "Masuk", "Keluar", "Daftar akun", "Profil", "Akun", "Sandi",
        "Tambah", "Kurangi", "Edit", "Ubah", "Perbarui", "Segarkan",
        "Pilih semua", "Batalkan pilihan", "Urutkan", "Filter", "Grup",
        "Hari ini", "Kemarin", "Besok", "Minggu", "Bulan", "Tahun",
        "Jam", "Menit", "Detik", "Tanggal", "Waktu", "Durasi",
        "Satu", "Dua", "Tiga", "Empat", "Lima", "Enam", "Tujuh", "Delapan", "Sembilan", "Sepuluh",
        "Nol", "Persen", "Derajat", "Meter", "Kilometer", "Gram", "Kilogram",
        "Rupiah", "Dollar", "Euro", "Harga", "Total", "Subtotal", "Diskon",
        "Keranjang", "Checkout", "Bayar", "Pesanan", "Pengiriman", "Lacak",
        "Chat", "Obrolan", "Panggilan", "Panggilan masuk", "Panggilan keluar",
        "Tidak dibaca", "Dibaca", "Terkirim", "Gagal kirim", "Mengetik",
        "Online", "Offline", "Terhubung", "Terputus", "Sinkronisasi",
        "Izin", "Tolak", "Setujui", "Ingatkan", "Jangan tanya lagi",
        "Versi", "Tentang", "Bantuan", "Umpan balik", "Laporkan masalah",
        "Bahasa", "Indonesia", "Inggris", "Tema", "Gelap", "Terang",
        "Ukuran font", "Kecerahan", "Kontras", "Animasi", "Getaran",
        "TTS", "CSR", "PLA", "TalkBack", "Pembaca layar", "Aksesibilitas",
        "Navigasi", "Fokus", "Sorotan", "Kursor", "Penanda", "Posisi",
        "Artikel", "Berita", "Posting", "Komentar", "Suka", "Bagikan ulang",
        "Ikuti", "Berhenti mengikuti", "Blokir", "Laporkan", "Sembunyikan",
        "Putar otomatis", "Ulangi", "Acak", "Antrean", "Playlist", "Album", "Artis",
        "Lagu", "Podcast", "Siaran langsung", "Streaming", "Buffering",
        "Peta", "Navigasi", "Rute", "Jarak", "Estimasi", "Tiba",
        "Cuaca", "Suhu", "Hujan", "Cerah", "Berawan", "Angin",
        "Kalender", "Acara", "Pengingat", "Alarm", "Timer", "Stopwatch",
        "Kalkulator", "Catatan", "Memo", "Dokumen", "Spreadsheet", "Presentasi",
        "PDF", "Word", "Excel", "PowerPoint", "ZIP", "RAR",
        "Ekstrak", "Kompres", "Enkripsi", "Dekripsi", "Cadangan", "Pulihkan",
        "Restart", "Matikan", "Nyalakan", "Sleep", "Bangun", "Lock", "Unlock",
        "Sidik jari", "Wajah", "PIN", "Pola", "Keamanan", "Privasi",
        "Entri teks", "Bidang teks", "Area teks", "Label", "Placeholder",
        "Validasi", "Error", "Peringatan", "Informasi", "Konfirmasi",
        "Scroll", "Pagination", "Load more", "Refresh", "Retry", "Skip",
        "Header", "Footer", "Sidebar", "Toolbar", "Status bar", "Navigation bar",
        "Floating button", "Snackbar", "Toast", "Banner", "Card", "Chip",
        "Badge", "Avatar", "Thumbnail", "Preview", "Detail", "Ringkasan",
        "Expand", "Collapse", "Toggle", "Switch", "Slider", "Picker",
        "Dropdown", "Autocomplete", "Suggestion", "Tooltip", "Hint",
        "Required", "Optional", "Default", "Custom", "Advanced", "Basic"
    )

    fun cacheDir(context: Context): File =
        File(context.filesDir, "phrase-cache").apply { mkdirs() }

    private fun keyFor(text: String, voiceId: String, speed: Float, pitch: Float, volume: Int): String {
        val input = "$voiceId|$speed|$pitch|$volume|${text.trim().lowercase()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun get(context: Context, text: String, voiceId: String, speed: Float, pitch: Float, volume: Int): ByteArray? {
        return try {
            val file = File(cacheDir(context), keyFor(text, voiceId, speed, pitch, volume) + ".pcm")
            if (file.isFile && file.length() > 0) file.readBytes() else null
        } catch (_: Throwable) { null }
    }

    fun put(context: Context, text: String, voiceId: String, speed: Float, pitch: Float, volume: Int, pcm: ByteArray) {
        try {
            val dir = cacheDir(context)
            val file = File(dir, keyFor(text, voiceId, speed, pitch, volume) + ".pcm")
            file.writeBytes(pcm)
            val files = dir.listFiles()?.filter { it.extension == "pcm" } ?: return
            if (files.size > MAX_ENTRIES) {
                files.sortedBy { it.lastModified() }.take(files.size - MAX_ENTRIES).forEach { it.delete() }
            }
        } catch (_: Throwable) {}
    }

    fun buildCache(
        context: Context,
        engine: TtsEngine,
        voiceId: String,
        speed: Float,
        pitch: Float,
        volume: Int,
        progress: (Int, String) -> Unit
    ): Int {
        var built = 0
        val total = COMMON_PHRASES.size
        for ((index, phrase) in COMMON_PHRASES.withIndex()) {
            try {
                val existing = get(context, phrase, voiceId, speed, pitch, volume)
                if (existing != null && existing.isNotEmpty()) { built++; continue }

                val chunks = mutableListOf<ByteArray>()
                val ok = engine.synthesize(voiceId, phrase, speed, pitch, volume) { pcm ->
                    chunks.add(pcm.copyOf()); true
                }
                if (ok && chunks.isNotEmpty()) {
                    val combined = ByteArray(chunks.sumOf { it.size })
                    var off = 0
                    for (c in chunks) { System.arraycopy(c, 0, combined, off, c.size); off += c.size }
                    put(context, phrase, voiceId, speed, pitch, volume, combined)
                    built++
                }
            } catch (_: Throwable) {}
            progress((index + 1) * 100 / total, "Cache: ${index + 1}/$total")
        }
        return built
    }

    fun clear(context: Context) {
        try { cacheDir(context).deleteRecursively(); cacheDir(context).mkdirs() } catch (_: Throwable) {}
    }

    fun count(context: Context): Int =
        try { cacheDir(context).listFiles()?.count { it.extension == "pcm" } ?: 0 } catch (_: Throwable) { 0 }
}