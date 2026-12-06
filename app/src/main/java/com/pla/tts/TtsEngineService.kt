package com.pla.tts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import java.util.Locale

/**
 * Perbaikan latency (2026-12-03):
 * Versi lama menunda SETIAP ucapan 80ms (postDelayed untuk "mengumpulkan kata"),
 * lalu menjalankan sintesis berat di MAIN THREAD lewat Handler(Looper.getMainLooper()),
 * dengan antrean manual di atas antrean framework.
 *
 * Versi ini: onSynthesizeText diproses LANGSUNG dan sinkron di benang sintesis
 * yang disediakan framework TextToSpeechService (memang sekuensial per ucapan,
 * sehingga antrean + QUEUE_FLUSH standar tetap benar), tanpa jeda buatan,
 * tanpa benang utama. Model dipreload + di-warm-up di benang latar saat
 * onCreate agar ucapan pertama tidak membayar biaya load + warm-up.
 *
 * Ronde 2 (delay 5 detik+ saat swipe): PhraseCache.put() kini benar-benar
 * dipanggil — hasil ucapan pendek (<= 60 karakter) disimpan ke cache memori
 * LRU + disk, jadi label navigasi yang berulang keluar instan tanpa inferensi.
 * Ucapan yang sudah di-stop sebelum generate dimulai tidak disintesis sama
 * sekali, laju/nada request TalkBack/CSR kini dihormati, dan prioritas benang
 * sintesis dinaikkan setara benang audio.
 *
 * Ronde final (2026-12-06): gerbang audio pertama untuk stop — lihat
 * komentar stopGeneration. Stop basi CSR (milik item fokus sebelumnya,
 * diproses terlambat oleh benang binder) tidak lagi memotong ucapan
 * Supertonic yang sah; stop sah setelah audio pertama keluar tetap
 * memotong segera.
 */
class TtsEngineService : TextToSpeechService() {
    private var engine: TtsEngine? = null
    private var voices: VoiceManager? = null
    // Ronde 4 (teks TERPOTONG): stop kini PER-UCAPAN, bukan satu flag bersama.
    // Kode ronde 1-3 memakai satu flag `stopped` untuk semua ucapan:
    // onStop() dipanggil dari benang binder dan bisa tiba SETELAH ucapan
    // baru dimulai (stop milik ucapan SEBELUMNYA yang terlambat — pola
    // rutin TalkBack/CSR yang selalu stop+flush di tiap item fokus). Flag
    // bersama itu lalu membatalkan ucapan yang SAH: callback generate di
    // TtsEngine membuang seluruh sampel potongan berjalan dan loop
    // kalimat berhenti, sehingga sisa teks hilang. Jendela generate
    // Supertonic yang lama (~1 detik+ per potongan) membuat balapan ini
    // hampir selalu kena; Piper yang ~100ms jarang kena — sesuai laporan
    // Lutfi (Piper lancar, Supertonic terpotong-potong).
    // Kini: onStop() menaikkan nomor generasi; tiap onSynthesizeText
    // mengambil snapshot generasi di awal dan hanya mematuhi stop yang
    // tiba SELAMA ucapannya sendiri berjalan.
    //
    // Ronde final (2026-12-06, CSR + Supertonic): snapshot generasi ronde 4
    // TERNYATA belum cukup — Lutfi memasang APK ronde 4 dan keluhannya
    // TIDAK berubah (Super tetap lambat dan terpotong di CSR, Piper tetap
    // lancar). Celah yang tersisa: snapshot diambil di awal
    // onSynthesizeText, tetapi onStop() berjalan di benang binder yang
    // TIDAK terserialisasi dengan benang sintesis. CSR mengirim stop
    // (untuk item sebelumnya) + ucapan baru berurutan di tiap perubahan
    // fokus; bila stop basi itu baru diproses SETELAH snapshot ucapan baru
    // diambil — sangat mungkin, karena benang sintesis lebih dulu sibuk
    // memuat/menyiapkan model — generasi berubah dari snapshot dan ucapan
    // SAH dianggap "di-stop": dibatalkan sebelum generate, atau sampel
    // potongannya dibuang di tengah generate. Jendela generate Supertonic
    // ~1 detik+ per potongan membuat stop basi hampir pasti mendarat di
    // dalamnya; jendela Piper ~100ms membuatnya lolos — persis pola
    // laporan Lutfi.
    // Penutup celahnya adalah GERBANG AUDIO PERTAMA di onSynthesizeText:
    // stop yang tiba SEBELUM chunk audio pertama ucapan ini terkirim ke
    // callback diperlakukan sebagai stop basi (milik ucapan sebelumnya)
    // dan diampuni — saat audio pertama terkirim, baseline generasi
    // dibaca ulang. Stop yang tiba SESUDAH audio pertama keluar adalah
    // stop sah untuk ucapan ini dan memotong segera di cek chunk
    // berikutnya. Alasannya: stop basi adalah separuh dari pasangan
    // stop+ucapan yang MELUNCURKAN ucapan ini, jadi ia selalu tiba
    // sebelum ucapan ini sempat berbunyi; sedangkan stop yang benar-benar
    // ditujukan ke ucapan ini adalah reaksi terhadap ucapan yang sedang
    // berjalan/berbunyi. Harga yang dibayar (disadari): ucapan yang
    // ditinggalkan pengguna dalam jendela sebelum-audio-pertama akan
    // menyelesaikan sisa potongannya — untuk label CSR yang umumnya satu
    // potongan biayanya nol (generate native memang tidak bisa dibatalkan
    // di tengah potongan), dan kebenaran ucapan item saat ini didahulukan
    // di atas penumpukan antrean.
    @Volatile private var stopGeneration = 0
    @Volatile private var ready = false

    override fun onCreate() {
        super.onCreate()
        voices = VoiceManager(this)
        engine = TtsEngine(this)
        // Preload model + warm-up di benang latar: jangan sampai ucapan pertama
        // dari TalkBack/CSR yang membayar biaya ini. Ronde 3: yang dipreload
        // adalah SUARA AKTIF pengguna (bisa Piper cepat), bukan selalu
        // Supertonic — kode ronde 2 selalu memuat Supertonic lebih dulu.
        Thread {
            try {
                val vm = voices ?: return@Thread
                val active = PlaSettings(this).activeVoice
                val target = when {
                    vm.isInstalled(active) -> active
                    vm.isSupertonicInstalled() -> VoiceCatalog.defaultVoiceId()
                    vm.isPiperInstalled() -> VoiceCatalog.PIPER_ID
                    else -> null
                }
                if (target != null && engine?.load(target, warmup = true) == true) {
                    ready = true
                }
            } catch (_: Throwable) {}
        }.apply { name = "pla-tts-preload"; isDaemon = true }.start()
    }

    private fun installed() = voices?.anyInstalled() == true

    /** Load model untuk suara tertentu bila belum siap. warmup=false di jalur ucapan agar cepat. */
    private fun ensureReady(voiceId: String = VoiceCatalog.defaultVoiceId(), warmup: Boolean = false): Boolean {
        // Ronde 3: kesiapan dicek PER SUARA (engine bisa memuat Piper atau
        // Supertonic); flag `ready` global ronde 2 bisa menganggap mesin
        // siap padahal suara yang diminta belum dimuat.
        if (engine?.isLoaded(voiceId) == true) { ready = true; return true }
        return try {
            if (voices?.isInstalled(voiceId) == true && engine?.load(voiceId, warmup = warmup) == true) {
                ready = true; true
            } else false
        } catch (_: Throwable) { false }
    }

    private fun isIndonesian(l: String?): Boolean {
        if (l.isNullOrEmpty()) return false
        val s = l.lowercase().trim()
        return s == "ind" || s == "id" || s == "in" || s == "id-id" || s == "in-id" || s == "ind-idn"
    }

    override fun onIsLanguageAvailable(l: String?, c: String?, v: String?): Int {
        if (!isIndonesian(l)) return TextToSpeech.LANG_NOT_SUPPORTED
        if (!installed()) return TextToSpeech.LANG_MISSING_DATA
        return TextToSpeech.LANG_COUNTRY_AVAILABLE
    }

    override fun onLoadLanguage(l: String?, c: String?, v: String?): Int {
        val r = onIsLanguageAvailable(l, c, v)
        if (r >= TextToSpeech.LANG_AVAILABLE && !ready) {
            // Jangan blokir benang binder dengan load+warm-up: kerjakan di latar.
            Thread {
                try { ensureReady(warmup = true) } catch (_: Throwable) {}
            }.apply { name = "pla-tts-preload"; isDaemon = true }.start()
        }
        return r
    }

    override fun onGetLanguage(): Array<String> = arrayOf("ind", "IDN", "")

    override fun onGetVoices(): MutableList<Voice> {
        val vm = voices ?: return mutableListOf()
        val out = mutableListOf<Voice>()
        // Suara CEPAT Piper dinyatakan LATENCY_LOW agar TalkBack/CSR tahu
        // mesin ini memang untuk latensi rendah.
        if (vm.isPiperInstalled()) {
            VoiceCatalog.FAST_VOICES.forEach { v ->
                out.add(Voice(v.id, Locale("id", "ID"), Voice.QUALITY_NORMAL, Voice.LATENCY_LOW, false,
                    setOf(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS)))
            }
        }
        if (vm.isSupertonicInstalled()) {
            VoiceCatalog.INDONESIAN_VOICES.forEach { v ->
                out.add(Voice(v.id, Locale("id", "ID"), Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false,
                    setOf(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS)))
            }
        }
        return out
    }

    override fun onGetDefaultVoiceNameFor(l: String?, c: String?, v: String?) =
        if (onIsLanguageAvailable(l, c, v) >= TextToSpeech.LANG_AVAILABLE) VoiceCatalog.defaultVoiceId() else null

    override fun onIsValidVoiceName(n: String?) =
        if (n != null && VoiceCatalog.findById(n) != null && voices?.isInstalled(n) == true) TextToSpeech.SUCCESS else TextToSpeech.ERROR

    override fun onLoadVoice(n: String?): Int {
        val r = onIsValidVoiceName(n)
        if (r == TextToSpeech.SUCCESS && n != null && engine?.isLoaded(n) != true) {
            Thread {
                try { ensureReady(n, warmup = true) } catch (_: Throwable) {}
            }.apply { name = "pla-tts-preload"; isDaemon = true }.start()
        }
        return r
    }

    override fun onStop() {
        // Naikkan generasi stop: hanya ucapan yang SEDANG berjalan dan
        // memulai SEBELUM stop ini yang terpengaruh (lihat snapshot di
        // onSynthesizeText). Loop penulisan audio memeriksanya di setiap
        // chunk sehingga berhenti tetap segera.
        stopGeneration++
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return
        // Keadaan stop PER-UCAPAN (ronde 4 + penutup celah ronde final):
        // snapshot generasi diambil sebagai tindakan pertama, TETAPI stop
        // baru dihormati setelah audio pertama ucapan ini terkirim
        // (gerbang audio pertama, lihat komentar stopGeneration di atas).
        // Semua akses ke dua var lokal ini terjadi di benang sintesis
        // (emit dipanggil sinkron dari generate di benang yang sama);
        // satu-satunya penulis lintas benang adalah stopGeneration
        // (@Volatile, dari onStop di benang binder).
        var stopBaseline = stopGeneration
        var audioDelivered = false
        val isStopped = { audioDelivered && stopGeneration != stopBaseline }
        val markAudioDelivered = {
            if (!audioDelivered) {
                // Audio pertama benar-benar keluar: ampuni semua stop yang
                // tiba sebelum momen ini (stop basi milik ucapan
                // sebelumnya) dengan membaca ulang baseline. Stop
                // berikutnya mengubah generasi dari baseline baru ini dan
                // langsung dihormati.
                stopBaseline = stopGeneration
                audioDelivered = true
            }
        }
        // Benang sintesis bersaing dengan rendering UI saat pengguna swipe;
        // naikkan prioritasnya setara benang audio agar inferensi tidak kelaparan CPU.
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) } catch (_: Throwable) {}

        val text = request.charSequenceText?.toString().orEmpty()
        if (text.isBlank()) { callback.done(); return }

        val ps = PlaSettings(this)
        val voiceId = ps.activeVoice
        // Hormati laju/nada yang diminta TalkBack/CSR pada request ini (standar
        // Android: 100 = normal). Kode lama mengabaikan request sepenuhnya dan
        // hanya memakai setelan aplikasi. Faktor request dikalikan setelan
        // aplikasi agar setelan lama pengguna tetap berlaku.
        val reqSpeed = if (request.speechRate > 0) request.speechRate / 100f else 1f
        val reqPitch = if (request.pitch > 0) request.pitch / 100f else 1f
        val speed = (ps.speed * reqSpeed).coerceIn(0.5f, 3.0f)
        val pitch = (ps.pitch * reqPitch).coerceIn(0.5f, 2.0f)
        val vol = ps.volume

        try {
            // Jalur cepat: frasa umum yang sudah jadi PCM (assets/disk cache).
            val cached = PhraseCache.get(this, text, voiceId, speed, pitch, vol)
            if (cached != null) {
                // Ronde 3: PCM cache diputar LANGSUNG tanpa memuat model.
                // Ronde 2 memanggil ensureReady() di sini — memuat model
                // 122MB secara sinkron setiap proses service dibuat ulang,
                // sehingga jalur "instan" pun ikut menunggu load model.
                // Sample rate kini diambil dari konstanta per mesin
                // (Supertonic 44100 dari tts.json, Piper 22050).
                val sr = VoiceCatalog.sampleRateFor(voiceId)
                if (callback.start(sr, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) {
                    try { callback.error(TextToSpeech.ERROR_OUTPUT) } catch (_: Throwable) {}
                    try { callback.done() } catch (_: Throwable) {}
                    return
                }
                var off = 0
                var writeFailed = false
                val max = callback.maxBufferSize.coerceAtLeast(1)
                while (off < cached.size && !isStopped()) {
                    val n = minOf(max, cached.size - off)
                    if (callback.audioAvailable(cached, off, n) != TextToSpeech.SUCCESS) { writeFailed = true; break }
                    markAudioDelivered()
                    off += n
                }
                // Ronde 4: error(STOPPED) HANYA bila putaran benar-benar
                // terpotong di tengah. Kode lama melaporkan STOPPED juga
                // bila stop tiba tepat SETELAH byte terakhir terkirim —
                // klien bisa membuang sisa audio ucapan yang sebenarnya
                // sudah lengkap. Kegagalan tulis juga kini dilaporkan
                // (kode lama menelannya diam-diam).
                val playedFully = off >= cached.size
                when {
                    !playedFully && isStopped() -> try { callback.error(TextToSpeech.STOPPED) } catch (_: Throwable) {}
                    !playedFully && writeFailed -> try { callback.error(TextToSpeech.ERROR_OUTPUT) } catch (_: Throwable) {}
                }
                try { callback.done() } catch (_: Throwable) {}
                return
            }

            val eng = engine ?: run {
                try { callback.error(TextToSpeech.ERROR_SERVICE) } catch (_: Throwable) {}
                try { callback.done() } catch (_: Throwable) {}
                return
            }
            // Load tanpa warm-up di jalur mendesak: warm-up sudah dikerjakan
            // preload latar; bila belum, ucapan ini sendiri yang memanaskan engine.
            if (!ensureReady(voiceId, warmup = false)) {
                try { callback.error(TextToSpeech.ERROR_SYNTHESIS) } catch (_: Throwable) {}
                try { callback.done() } catch (_: Throwable) {}
                return
            }

            // Jaring pengaman: dengan gerbang audio pertama, isStopped()
            // selalu false sebelum audio pertama keluar (stop yang tiba
            // selagi model dimuat diperlakukan sebagai stop basi), jadi
            // cabang ini praktis tidak terpicu — dipertahankan agar bila
            // semantika gerbang berubah, ucapan yang sudah di-stop tetap
            // tidak membayar inferensi.
            if (isStopped()) {
                try { callback.error(TextToSpeech.STOPPED) } catch (_: Throwable) {}
                try { callback.done() } catch (_: Throwable) {}
                return
            }

            // start() SEBELUM sintesis dimulai, lalu audio mengalir per chunk
            // (TtsEngine memecah teks per kalimat; kalimat pertama dikirim duluan).
            if (callback.start(eng.sampleRate(), AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) {
                try { callback.error(TextToSpeech.ERROR_OUTPUT) } catch (_: Throwable) {}
                try { callback.done() } catch (_: Throwable) {}
                return
            }

            // Ucapan pendek (label navigasi) dikumpulkan PCM-nya untuk disimpan
            // ke cache: pengulangan label yang sama nanti keluar instan tanpa
            // inferensi. Batas dinaikkan 60 -> 200 karakter (ronde 3): ucapan
            // TalkBack NYATA adalah gabungan label + peran + petunjuk
            // ("…, tombol, ketuk dua kali untuk mengaktifkan, …") yang rutin
            // MELEBIHI 60 karakter, sehingga di ronde 2 sebagian besar ucapan
            // swipe tidak pernah memenuhi syarat cache sama sekali.
            val cacheable = text.trim().length <= 200
            val collected = if (cacheable) java.io.ByteArrayOutputStream() else null

            var fail = false
            val ok = eng.synthesize(voiceId, text, speed, pitch, vol, shouldStop = isStopped) { chunk ->
                if (isStopped()) false
                else {
                    collected?.write(chunk)
                    val max = callback.maxBufferSize.coerceAtLeast(1)
                    var off = 0; var a = true
                    while (off < chunk.size && a) {
                        val n = minOf(max, chunk.size - off)
                        a = callback.audioAvailable(chunk, off, n) == TextToSpeech.SUCCESS
                        // Penulisan pertama yang berhasil = audio pertama
                        // ucapan ini keluar: tutup gerbang stop basi.
                        if (a) markAudioDelivered()
                        off += n
                    }
                    if (!a) fail = true; a
                }
            }

            // Ronde 3: syarat "!stopped" DIHAPUS dari penyimpanan cache.
            // Di ronde 2, ok saja tidak cukup — flag stopped bersama (satu
            // flag untuk semua ucapan) yang disetel onStop() ucapan
            // BERIKUTNYA bisa tiba di antara synthesize() selesai dan cek
            // ini, sehingga hasil ucapan yang SUDAH lengkap dibuang dan
            // cache tidak pernah terisi pada pola swipe. Kini `ok` dari
            // TtsEngine berarti "audio lengkap ter-generate utuh" (stop di
            // tengah bagian membuat ok=false), jadi aman disimpan walau
            // stop untuk ucapan berikutnya sudah tiba.
            if (ok && !fail && collected != null && collected.size() > 0) {
                val pcm = collected.toByteArray()
                // Memori langsung (instan untuk swipe berikutnya); disk di latar
                // agar benang sintesis tidak tertahan I/O.
                PhraseCache.putMemory(PhraseCache.memoryKey(text, voiceId, speed, pitch, vol), pcm)
                Thread {
                    try { PhraseCache.put(this, text, voiceId, speed, pitch, vol, pcm) } catch (_: Throwable) {}
                }.apply { name = "pla-tts-cache-write"; isDaemon = true }.start()
            }

            // Ronde 4: keberhasilan (ok) dicek DULU. Kode lama mendahulukan
            // flag stop bersama, sehingga ucapan yang generate-nya SELESAI
            // LENGKAP tetap dilaporkan error(STOPPED) bila stop untuk
            // ucapan berikutnya tiba tepat sesudahnya — dan klien seperti
            // CSR bisa membuang sisa audio ucapan lengkap itu (ekor teks
            // terdengar hilang). Kini STOPPED hanya dilaporkan bila
            // sintesis ucapan INI benar-benar terpotong oleh stop yang
            // tiba selama ia berjalan.
            when {
                fail -> try { callback.error(TextToSpeech.ERROR_OUTPUT) } catch (_: Throwable) {}
                !ok && isStopped() -> try { callback.error(TextToSpeech.STOPPED) } catch (_: Throwable) {}
                !ok -> try { callback.error(TextToSpeech.ERROR_SYNTHESIS) } catch (_: Throwable) {}
            }
            try { callback.done() } catch (_: Throwable) {}
        } catch (e: Throwable) {
            try { callback.error(TextToSpeech.ERROR_SYNTHESIS) } catch (_: Throwable) {}
            try { callback.done() } catch (_: Throwable) {}
        }
    }

    override fun onDestroy() {
        stopGeneration++
        try { engine?.unload() } catch (_: Throwable) {}
        ready = false; super.onDestroy()
    }
}
