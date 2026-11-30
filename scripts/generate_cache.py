#!/usr/bin/env python3
"""Pre-generate phrase cache PCM files for bundling inside APK assets."""

import argparse
import hashlib
import os
import struct
import numpy as np
import sherpa_onnx

COMMON_PHRASES = [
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
    "Baterai lemah", "Pengisian daya", "Daya penuh",
]

# Default settings matching PlaSettings defaults
DEFAULT_VOICE_ID = "supertonic-id-0"
DEFAULT_SPEED = 1.0
DEFAULT_PITCH = 1.0
DEFAULT_VOLUME = 150

def cache_key(text, voice_id, speed, pitch, volume):
    raw = f"{voice_id}|{speed}|{pitch}|{volume}|{text.strip().lower()}"
    return hashlib.sha256(raw.encode()).hexdigest()[:32]

def float_to_pcm16(samples):
    clipped = np.clip(samples, -1.0, 1.0)
    pcm = (clipped * 32767).astype(np.int16)
    return pcm.tobytes()

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--model-dir", required=True)
    parser.add_argument("--output-dir", required=True)
    args = parser.parse_args()

    d = args.model_dir
    config = sherpa_onnx.OfflineTtsConfig(
        model=sherpa_onnx.OfflineTtsModelConfig(
            supertonic=sherpa_onnx.OfflineTtsSupertonicModelConfig(
                duration_predictor=f"{d}/duration_predictor.int8.onnx",
                text_encoder=f"{d}/text_encoder.int8.onnx",
                vector_estimator=f"{d}/vector_estimator.int8.onnx",
                vocoder=f"{d}/vocoder.int8.onnx",
                tts_json=f"{d}/tts.json",
                unicode_indexer=f"{d}/unicode_indexer.bin",
                voice_style=f"{d}/voice.bin",
            ),
            num_threads=2,
            debug=False,
            provider="cpu",
        ),
        max_num_sentences=1,
        silence_scale=0.1,
    )

    print(f"Loading Supertonic-3 model from {d}...")
    tts = sherpa_onnx.OfflineTts(config)
    print(f"Model loaded. Sample rate: {tts.sample_rate}, Speakers: {tts.num_speakers}")

    os.makedirs(args.output_dir, exist_ok=True)

    # Generate for each speaker (0-9) with default settings
    total = len(COMMON_PHRASES) * 10
    done = 0

    for sid in range(10):
        voice_id = f"supertonic-id-{sid}"
        for phrase in COMMON_PHRASES:
            key = cache_key(phrase, voice_id, DEFAULT_SPEED, DEFAULT_PITCH, DEFAULT_VOLUME)
            out_path = os.path.join(args.output_dir, f"{key}.pcm")

            if os.path.exists(out_path):
                done += 1
                continue

            try:
                gen_config = sherpa_onnx.GenerationConfig(
                    sid=sid, speed=DEFAULT_SPEED, silence_scale=0.1
                )
                gen_config.extra = {"lang": "id"}
                audio = tts.generate(phrase, config=gen_config)

                if audio.samples is not None and len(audio.samples) > 0:
                    pcm_data = float_to_pcm16(np.array(audio.samples))
                    # Add 80ms trailing silence
                    silence_samples = int(audio.sample_rate * 0.08)
                    pcm_data += b'\x00' * (silence_samples * 2)

                    with open(out_path, 'wb') as f:
                        f.write(pcm_data)
            except Exception as e:
                print(f"  Warning: failed '{phrase}' sid={sid}: {e}")

            done += 1
            if done % 50 == 0:
                print(f"  Progress: {done}/{total} ({done*100//total}%)")

    print(f"Done! Generated {done} cache files in {args.output_dir}")

if __name__ == "__main__":
    main()