package com.pla.tts

import android.app.Activity
import android.app.AlertDialog
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.widget.*
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Halaman untuk SATU menu dari layar utama. Setiap baris menu di
 * MainActivity membuka aktivitas ini dengan pageId-nya sendiri, dan
 * halaman yang dirender berisi hanya fungsi menu itu (gaya WhatsApp:
 * daftar menu -> halaman masing-masing).
 */
class MenuPageActivity : Activity() {
    private lateinit var settings: PlaSettings
    private var pageId: String = MenuStructure.PAGE_TENTANG
    private var destroyed = false

    // Khusus halaman model & tes
    private var statusView: TextView? = null
    private var progress: ProgressBar? = null
    private var modelButton: Button? = null
    private var testButton: Button? = null
    private var cacheInfo: TextView? = null
    private val speaking = AtomicBoolean(false)
    private var engine: TtsEngine? = null
    private var track: AudioTrack? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        settings = PlaSettings(this)
        pageId = intent.getStringExtra(EXTRA_PAGE) ?: MenuStructure.PAGE_TENTANG
        val item = MenuStructure.itemFor(pageId)
        title = item?.title ?: "PLA TTS"

        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        root.addView(TextView(this).apply {
            text = item?.title ?: "PLA TTS"
            textSize = 20f
            setPadding(0, 0, 0, dp(8))
        })

        when (pageId) {
            MenuStructure.PAGE_SUARA -> buildVoicePage(root, ::dp)
            MenuStructure.PAGE_MODEL -> buildModelPage(root, ::dp)
            MenuStructure.PAGE_TES -> buildTestPage(root, ::dp)
            MenuStructure.PAGE_KECEPATAN -> buildSeekPage(root, ::dp,
                label = "Kecepatan (0.5-3.0x)",
                max = 250, initial = ((settings.speed - 0.5f) * 100).toInt(),
                format = { String.format("%.1fx", 0.5f + it / 100f) },
                save = { settings.speed = 0.5f + it / 100f })
            MenuStructure.PAGE_NADA -> buildSeekPage(root, ::dp,
                label = "Nada (0.5-2.0x)",
                max = 150, initial = ((settings.pitch - 0.5f) * 100).toInt(),
                format = { String.format("%.1fx", 0.5f + it / 100f) },
                save = { settings.pitch = 0.5f + it / 100f })
            MenuStructure.PAGE_VOLUME -> buildSeekPage(root, ::dp,
                label = "Volume (0-400%, 100%=normal)",
                max = 400, initial = settings.volume,
                format = { "$it%" },
                save = { settings.volume = it })
            MenuStructure.PAGE_CACHE -> buildCachePage(root, ::dp)
            else -> buildAboutPage(root, ::dp)
        }

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun buildVoicePage(root: LinearLayout, dp: (Int) -> Int) {
        root.addView(TextView(this).apply {
            text = "Pilih suara Bahasa Indonesia yang dipakai PLA TTS:"
            textSize = 15f; setPadding(0, dp(4), 0, dp(8))
        })
        val spinner = Spinner(this)
        val names = VoiceCatalog.ALL_VOICES.map { it.name }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        val idx = VoiceCatalog.ALL_VOICES.indexOfFirst { it.id == settings.activeVoice }.coerceAtLeast(0)
        spinner.setSelection(idx)
        spinner.contentDescription = "Pilih suara"
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                settings.activeVoice = VoiceCatalog.ALL_VOICES[pos].id
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        root.addView(spinner)
        root.addView(TextView(this).apply {
            text = "Suara Piper adalah mesin cepat (sekali proses langsung bunyi), cocok untuk CSR dan TalkBack."
            textSize = 13f; setPadding(0, dp(12), 0, 0)
        })
    }

    private fun buildModelPage(root: LinearLayout, dp: (Int) -> Int) {
        statusView = TextView(this).apply { textSize = 15f; setPadding(0, dp(4), 0, dp(8)) }
        root.addView(statusView)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(progress)
        modelButton = Button(this).apply { setOnClickListener { onModelBtn() } }
        root.addView(modelButton)
        refreshModel()
    }

    private fun refreshModel(msg: String? = null) {
        val vm = VoiceManager(this)
        val inst = vm.isPiperInstalled()
        statusView?.text = msg ?: if (inst) "Model Piper terpasang." else "Model Piper belum diunduh."
        statusView?.contentDescription = statusView?.text
        modelButton?.text = if (inst) "Hapus Model Piper" else "Unduh Model Piper Cepat (65MB)"
        val busy = VoiceInstaller.running.get()
        modelButton?.isEnabled = !busy
    }

    private fun onModelBtn() {
        if (VoiceManager(this).isPiperInstalled()) {
            AlertDialog.Builder(this)
                .setTitle("Hapus Model Piper?")
                .setMessage("Model Piper 65MB akan dihapus dari penyimpanan. PLA TTS tidak bisa bicara sampai model diunduh lagi.")
                .setPositiveButton("Hapus") { _, _ ->
                    VoiceManager(this).deletePiper()
                    releaseEng()
                    refreshModel("Model Piper dihapus.")
                }
                .setNegativeButton("Batal", null)
                .show()
        } else {
            startPiperDownload()
        }
    }

    private fun startPiperDownload() {
        if (!VoiceInstaller.running.compareAndSet(false, true)) return
        releaseEng()
        progress?.progress = 0
        refreshModel("Mengunduh model Piper...")
        Thread {
            val r = runCatching {
                VoiceInstaller.installPiper(this) { p: Int, l: String ->
                    runOnUiThread {
                        if (!destroyed) {
                            progress?.isIndeterminate = p < 0
                            if (p >= 0) progress?.progress = p
                            statusView?.text = l
                        }
                    }
                }
            }
            runOnUiThread {
                VoiceInstaller.running.set(false)
                r.onSuccess { refreshModel("Model Piper terpasang! Pilih suara Piper lalu tes.") }
                    .onFailure { refreshModel("Gagal: ${it.message}") }
            }
        }.start()
    }

    private fun buildTestPage(root: LinearLayout, dp: (Int) -> Int) {
        statusView = TextView(this).apply { textSize = 15f; setPadding(0, dp(4), 0, dp(8)) }
        root.addView(statusView)
        val input = EditText(this).apply {
            setText(VoiceCatalog.SAMPLE_TEXT); minLines = 2
            contentDescription = "Teks untuk dites"
        }
        root.addView(input)
        testButton = Button(this).apply {
            text = "Tes Suara"
            setOnClickListener { speakTest(input.text.toString()) }
        }
        root.addView(testButton)
        statusView?.text = if (VoiceManager(this).isPiperInstalled()) "Ketuk Tes Suara untuk mendengar contoh." else "Unduh dulu model Piper di menu Model Suara Piper."
    }

    private fun speakTest(rawText: String) {
        if (!VoiceManager(this).isInstalled(settings.activeVoice)) {
            statusView?.text = "Unduh dulu model untuk suara yang dipilih."
            return
        }
        if (!speaking.compareAndSet(false, true)) return
        statusView?.text = "Memuat..."
        testButton?.isEnabled = false

        Thread {
            try {
                val eng = TtsEngine(applicationContext)
                engine = eng
                if (!eng.load(settings.activeVoice)) {
                    runOnUiThread { speaking.set(false); testButton?.isEnabled = true; statusView?.text = "Gagal muat model." }
                    return@Thread
                }
                val sr = eng.sampleRate()
                val buf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    .coerceAtLeast(sr * 2)
                val t = AudioTrack(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                    AudioFormat.Builder().setSampleRate(sr)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    buf, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE
                )
                t.setVolume(1.0f)
                track = t; t.play()
                runOnUiThread { if (!destroyed) statusView?.text = "Menghasilkan suara..." }

                val text = rawText.trim().ifBlank { VoiceCatalog.SAMPLE_TEXT }
                val ok = eng.synthesize(settings.activeVoice, text, settings.speed, settings.pitch, settings.volume) { pcm: ByteArray ->
                    if (destroyed || !speaking.get()) false else t.write(pcm, 0, pcm.size) > 0
                }

                t.stop(); t.release(); track = null; eng.unload(); engine = null
                runOnUiThread {
                    speaking.set(false); testButton?.isEnabled = true
                    if (!destroyed) statusView?.text = if (ok) "Berhasil!" else "Gagal menghasilkan suara."
                }
            } catch (e: Throwable) {
                runCatching { track?.stop() }; runCatching { track?.release() }; track = null
                runCatching { engine?.unload() }; engine = null
                runOnUiThread {
                    speaking.set(false); testButton?.isEnabled = true
                    if (!destroyed) statusView?.text = "Error: ${e.message}"
                }
            }
        }.start()
    }

    private fun buildSeekPage(root: LinearLayout, dp: (Int) -> Int, label: String, max: Int, initial: Int, format: (Int) -> String, save: (Int) -> Unit) {
        root.addView(TextView(this).apply { text = label; textSize = 15f; setPadding(0, dp(4), 0, dp(4)) })
        val valueLabel = TextView(this).apply { textSize = 15f; text = format(initial) }
        root.addView(valueLabel)
        val seek = SeekBar(this).apply {
            this.max = max
            progress = initial
            contentDescription = label
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fu: Boolean) {
                    valueLabel.text = format(p)
                    if (fu) save(p)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        root.addView(seek)
    }

    private fun buildCachePage(root: LinearLayout, dp: (Int) -> Int) {
        cacheInfo = TextView(this).apply { textSize = 15f; setPadding(0, dp(4), 0, dp(8)) }
        root.addView(cacheInfo)
        val btn = Button(this).apply {
            text = "Bersihkan Cache"
            setOnClickListener {
                PhraseCache.clear(this@MenuPageActivity)
                refreshCache()
            }
        }
        root.addView(btn)
        root.addView(TextView(this).apply {
            text = "Cache menyimpan suara label yang pernah dibacakan (per suara), agar pengulangan label yang sama langsung bunyi tanpa proses ulang."
            textSize = 13f; setPadding(0, dp(12), 0, 0)
        })
        refreshCache()
    }

    private fun refreshCache() {
        cacheInfo?.text = "Cache: ${PhraseCache.count(this)} frasa tersimpan"
        cacheInfo?.contentDescription = cacheInfo?.text
    }

    private fun buildAboutPage(root: LinearLayout, dp: (Int) -> Int) {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Throwable) { "?" }
        root.addView(TextView(this).apply {
            text = "PLA TTS versi $version\n\n" +
                "Mesin suara: Piper VITS Bahasa Indonesia (cepat, sekali proses langsung bunyi).\n\n" +
                "Cara memakai: unduh model di menu Model Suara Piper, lalu pilih PLA TTS sebagai mesin teks ke ucapan di pengaturan Android, dan pilih PLA TTS di pengaturan TTS CSR atau TalkBack."
            textSize = 15f; setPadding(0, dp(4), 0, 0)
        })
    }

    private fun releaseEng() {
        runCatching { track?.stop() }; runCatching { track?.release() }; track = null
        runCatching { engine?.unload() }; engine = null
    }

    override fun onDestroy() {
        destroyed = true; speaking.set(false); releaseEng(); super.onDestroy()
    }

    companion object {
        const val EXTRA_PAGE = "page"
    }
}
