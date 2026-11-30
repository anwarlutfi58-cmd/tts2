package com.pla.tts

import android.content.Context
import java.io.File
import java.security.MessageDigest

object PhraseCache {
    private const val MAX_DISK_ENTRIES = 300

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
        "Nol", "Persen", "Rupiah", "Harga", "Total", "Diskon",
        "Keranjang", "Bayar", "Pesanan", "Pengiriman", "Lacak",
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
        "Peta", "Rute", "Jarak", "Estimasi", "Tiba",
        "Cuaca", "Suhu", "Hujan", "Cerah", "Berawan", "Angin",
        "Kalender", "Acara", "Pengingat", "Alarm", "Timer", "Stopwatch",
        "Kalkulator", "Catatan", "Memo", "Dokumen",
        "PDF", "ZIP", "Ekstrak", "Kompres", "Cadangan", "Pulihkan",
        "Restart", "Matikan", "Nyalakan", "Lock", "Unlock",
        "Sidik jari", "Wajah", "PIN", "Pola", "Keamanan", "Privasi",
        "Entri teks", "Bidang teks", "Label",
        "Validasi", "Error", "Peringatan", "Informasi", "Konfirmasi",
        "Scroll", "Refresh", "Retry", "Skip",
        "Header", "Footer", "Toolbar", "Status bar",
        "Snackbar", "Toast", "Banner", "Card", "Chip",
        "Badge", "Avatar", "Thumbnail", "Preview", "Detail", "Ringkasan",
        "Expand", "Collapse", "Toggle", "Switch", "Slider", "Picker",
        "Dropdown", "Tooltip", "Hint",
        "Required", "Optional", "Default", "Custom", "Advanced", "Basic",
        "Halo apa kabar", "Ini suara Bahasa Indonesia dari PLA TTS",
        "Tombol kembali", "Kotak centang dicentang", "Kotak centang tidak dicentang",
        "Geser ke kanan", "Geser ke kiri", "Ketuk dua kali untuk mengaktifkan",
        "Tidak ada notifikasi", "Pencarian", "Hasil pencarian",
        "Halaman beranda", "Menu navigasi", "Tab terpilih",
        "Memuat konten", "Konten selesai dimuat", "Tidak ada koneksi internet",
        "Silakan coba lagi", "Operasi berhasil", "Operasi gagal",
        "Apakah Anda yakin", "Tekan tombol kembali untuk keluar",
        "Mode gelap aktif", "Mode terang aktif",
        "Baterai lemah", "Pengisian daya", "Daya penuh"
    )

    private fun keyFor(text: String, voiceId: String, speed: Float, pitch: Float, volume: Int): String {
        val input = "$voiceId|$speed|$pitch|$volume|${text.trim().lowercase()}"
        return MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(32)
    }

    // Urutan pencarian: 1) assets (instan), 2) disk cache, 3) null (fallback neural)
    fun get(context: Context, text: String, voiceId: String, speed: Float, pitch: Float, volume: Int): ByteArray? {
        val key = keyFor(text, voiceId, speed, pitch, volume) + ".pcm"

        // 1. Cek assets (pre-generated saat build, INSTAN)
        try {
            context.assets.open("phrases/$key").use { it.readBytes() }?.let { return it }
        } catch (_: Throwable) {}

        // 2. Cek disk cache (hasil sintesis runtime untuk frasa baru)
        try {
            val f = File(cacheDir(context), key)
            if (f.isFile && f.length() > 0) return f.readBytes()
        } catch (_: Throwable) {}

        return null
    }

    fun put(context: Context, text: String, voiceId: String, speed: Float, pitch: Float, volume: Int, pcm: ByteArray) {
        try {
            val dir = cacheDir(context)
            File(dir, keyFor(text, voiceId, speed, pitch, volume) + ".pcm").writeBytes(pcm)
            val files = dir.listFiles()?.filter { it.extension == "pcm" } ?: return
            if (files.size > MAX_DISK_ENTRIES) {
                files.sortedBy { it.lastModified() }.take(files.size - MAX_DISK_ENTRIES).forEach { it.delete() }
            }
        } catch (_: Throwable) {}
    }

    fun cacheDir(context: Context): File = File(context.filesDir, "phrase-cache").apply { mkdirs() }

    fun count(context: Context): Int {
        var total = 0
        try { total += context.assets.list("phrases")?.count { it.endsWith(".pcm") } ?: 0 } catch (_: Throwable) {}
        try { total += cacheDir(context).listFiles()?.count { it.extension == "pcm" } ?: 0 } catch (_: Throwable) {}
        return total
    }

    fun clear(context: Context) {
        try { cacheDir(context).deleteRecursively(); cacheDir(context).mkdirs() } catch (_: Throwable) {}
    }
}