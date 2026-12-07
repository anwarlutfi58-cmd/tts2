package com.pla.tts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import java.util.Locale

/**
 * Service TTS standar Android (dipakai TalkBack dan CSR).
 *
 * Riwayat perbaikan latency (detail di tts2-latency-analysis.md):
 * - Tanpa jeda buatan dan tanpa benang utama: onSynthesizeText diproses
 *   langsung dan sinkron di benang sintesis framework (sekuensial per
 *   ucapan, sehingga antrean + QUEUE_FLUSH standar tetap benar). Model
 *   dipreload + di-warm-up di benang latar saat onCreate.
 * - Cache audio sungguhan: hasil ucapan pendek (<= 200 karakter) disimpan
 *   ke cache memori LRU + disk, jadi label navigasi yang berulang keluar
 *   instan tanpa inferensi; PCM cache diputar TANPA memuat model.
 * - Stop per-ucapan + GERBANG AUDIO PERTAMA: stop milik item fokus
 *   SEBELUMNYA (pola rutin CSR/TalkBack: stop+ucapan baru berurutan di
 *   tiap perubahan fokus) bisa tiba terlambat dari benang binder SETELAH
 *   ucapan baru dimulai, dan dulu membatalkan ucapan yang sah sehingga
 *   teks terpotong. Kini stop baru dihormati setelah chunk audio pertama
 *   ucapan ini terkirim; stop sah sesudah itu tetap memotong segera.
 * - Sejak 2026-12-07 mesin satu-satunya adalah Piper VITS (single-pass);
 *   mesin diffusion lama dihapus atas perintah Lutfi.
 */
class TtsEngineService : TextToSpeechService() {
    private var engine: TtsEngine? = null
    private var voices: VoiceManager? = null
    // Nomor generasi stop: onStop() (benang binder) menaikkannya; tiap
    // ucapan mengambil snapshot dan — lewat gerbang audio pertama di
    // onSynthesizeText — hanya mematuhi stop yang tiba selama ucapannya
    // sendiri berjalan DAN sudah berbunyi.
    @Volatile private var stopGeneration = 0
    @Volatile private var ready = false

    override fun onCreate() {
        super.onCreate()
        voices = VoiceManager(this)
        engine = TtsEngine(this)
        // Preload model + warm-up di benang latar: jangan sampai ucapan
        // pertama dari TalkBack/CSR yang membayar biaya ini.
        Thread {
            try {
                val vm = voices ?: return@Thread
                vm.deleteLegacyModel()
                val active = PlaSettings(this).activeVoice
                val target = when {
                    vm.isInstalled(active) -> active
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
        // Suara Piper dinyatakan LATENCY_LOW agar TalkBack/CSR tahu mesin
        // ini memang untuk latensi rendah.
        if (vm.isPiperInstalled()) {
            VoiceCatalog.ALL_VOICES.forEach { v ->
                out.add(Voice(v.id, Locale("id", "ID"), Voice.QUALITY_NORMAL, Voice.LATENCY_LOW, false,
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
        // Naikkan generasi stop: hanya ucapan yang SEDANG berjalan yang
        // terpengaruh, dan itupun hanya setelah audio pertamanya keluar
        // (gerbang audio pertama di onSynthesizeText). Loop penulisan
        // audio memeriksanya di setiap chunk sehingga berhenti tetap segera.
        stopGeneration++
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return
        // Keadaan stop PER-UCAPAN dengan gerbang audio pertama: snapshot
        // generasi diambil sebagai tindakan pertama, TETAPI stop baru
        // dihormati setelah audio pertama ucapan ini terkirim. Semua
        // akses ke dua var lokal ini terjadi di benang sintesis (emit
        // dipanggil sinkron dari generate di benang yang sama);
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
        // Hormati laju/nada yang diminta TalkBack/CSR pada request ini
        // (standar Android: 100 = normal), dikalikan setelan aplikasi agar
        // setelan lama pengguna tetap berlaku.
        val reqSpeed = if (request.speechRate > 0) request.speechRate / 100f else 1f
        val reqPitch = if (request.pitch > 0) request.pitch / 100f else 1f
        val speed = (ps.speed * reqSpeed).coerceIn(0.5f, 3.0f)
        val pitch = (ps.pitch * reqPitch).coerceIn(0.5f, 2.0f)
        val vol = ps.volume

        try {
            // Jalur cepat: frasa yang sudah jadi PCM (cache memori/disk).
            // Kunci cache mencakup voiceId, jadi entri milik mesin/suara
            // lain tidak akan pernah terpakai untuk suara ini.
            val cached = PhraseCache.get(this, text, voiceId, speed, pitch, vol)
            if (cached != null) {
                // PCM cache diputar LANGSUNG tanpa memuat model (memuat
                // model secara sinkron di jalur ini pernah membuat jalur
                // "instan" ikut menunggu setiap proses dibuat ulang).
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
                // error(STOPPED) HANYA bila putaran benar-benar terpotong
                // di tengah; stop yang tiba tepat SETELAH byte terakhir
                // tidak boleh membuat klien membuang audio yang lengkap.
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

            // Ucapan pendek (label navigasi, <= 200 karakter — ucapan
            // TalkBack/CSR nyata adalah gabungan label + peran + petunjuk
            // yang rutin melebihi 60 karakter) dikumpulkan PCM-nya untuk
            // disimpan ke cache: pengulangan label yang sama nanti keluar
            // instan tanpa inferensi.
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

            // Simpan ke cache hanya bila `ok` (audio lengkap ter-generate
            // utuh; stop di tengah bagian membuat ok=false). Stop untuk
            // ucapan BERIKUTNYA yang tiba setelah generate selesai tidak
            // lagi membatalkan penyimpanan — dulu itulah sebabnya cache
            // tidak pernah terisi pada pola swipe.
            if (ok && !fail && collected != null && collected.size() > 0) {
                val pcm = collected.toByteArray()
                // Memori langsung (instan untuk swipe berikutnya); disk di latar
                // agar benang sintesis tidak tertahan I/O.
                PhraseCache.putMemory(PhraseCache.memoryKey(text, voiceId, speed, pitch, vol), pcm)
                Thread {
                    try { PhraseCache.put(this, text, voiceId, speed, pitch, vol, pcm) } catch (_: Throwable) {}
                }.apply { name = "pla-tts-cache-write"; isDaemon = true }.start()
            }

            // Keberhasilan (ok) dicek DULU: STOPPED hanya dilaporkan bila
            // sintesis ucapan INI benar-benar terpotong oleh stop yang
            // tiba selama ia berjalan dan sudah berbunyi.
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
