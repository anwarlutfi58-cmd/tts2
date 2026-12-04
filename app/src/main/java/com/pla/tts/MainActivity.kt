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

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var input: EditText
    private lateinit var progress: ProgressBar
    private lateinit var voiceButton: Button
    private lateinit var piperButton: Button
    private lateinit var testButton: Button
    private lateinit var cacheInfo: TextView
    private lateinit var voiceSpinner: Spinner
    private lateinit var speedLabel: TextView
    private lateinit var speedSeek: SeekBar
    private lateinit var volLabel: TextView
    private lateinit var volSeek: SeekBar
    private lateinit var pitchLabel: TextView
    private lateinit var pitchSeek: SeekBar

    private val speaking = AtomicBoolean(false)
    private var destroyed = false
    private var engine: TtsEngine? = null
    private var track: AudioTrack? = null
    private lateinit var settings: PlaSettings

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        settings = PlaSettings(this)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        root.addView(TextView(this).apply { text = "PLA TTS — Supertonic-3 + Piper Cepat"; textSize = 22f })

        status = TextView(this).apply { textSize = 15f; setPadding(0, dp(12), 0, dp(8)) }
        root.addView(status)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(progress)

        root.addView(TextView(this).apply { text = "Pilih Suara:"; textSize = 15f; setPadding(0, dp(12), 0, dp(4)) })
        voiceSpinner = Spinner(this)
        val names = VoiceCatalog.ALL_VOICES.map { it.name }
        voiceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        val idx = VoiceCatalog.ALL_VOICES.indexOfFirst { it.id == settings.activeVoice }.coerceAtLeast(0)
        voiceSpinner.setSelection(idx)
        voiceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                settings.activeVoice = VoiceCatalog.ALL_VOICES[pos].id
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        root.addView(voiceSpinner)

        voiceButton = Button(this).apply { setOnClickListener { onVoiceBtn() } }
        root.addView(voiceButton)

        piperButton = Button(this).apply { setOnClickListener { onPiperBtn() } }
        root.addView(piperButton)

        input = EditText(this).apply { setText(VoiceCatalog.SAMPLE_TEXT); minLines = 2 }
        root.addView(input)

        testButton = Button(this).apply { text = "Tes Suara"; setOnClickListener { speakTest() } }
        root.addView(testButton)

        cacheInfo = TextView(this).apply { textSize = 13f; setPadding(0, dp(8), 0, dp(4)) }
        root.addView(cacheInfo)

        root.addView(TextView(this).apply { text = "Kecepatan (0.5-3.0x)"; textSize = 15f; setPadding(0, dp(16), 0, dp(4)) })
        speedLabel = TextView(this).apply { textSize = 13f }
        root.addView(speedLabel)
        speedSeek = SeekBar(this).apply {
            max = 250
            progress = ((settings.speed - 0.5f) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fu: Boolean) {
                    val v = 0.5f + p / 100f
                    speedLabel.text = String.format("%.1fx", v)
                    if (fu) settings.speed = v
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        speedLabel.text = String.format("%.1fx", settings.speed)
        root.addView(speedSeek)

        root.addView(TextView(this).apply { text = "Nada (0.5-2.0x)"; textSize = 15f; setPadding(0, dp(12), 0, dp(4)) })
        pitchLabel = TextView(this).apply { textSize = 13f }
        root.addView(pitchLabel)
        pitchSeek = SeekBar(this).apply {
            max = 150
            progress = ((settings.pitch - 0.5f) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fu: Boolean) {
                    val v = 0.5f + p / 100f
                    pitchLabel.text = String.format("%.1fx", v)
                    if (fu) settings.pitch = v
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        pitchLabel.text = String.format("%.1fx", settings.pitch)
        root.addView(pitchSeek)

        root.addView(TextView(this).apply { text = "Volume (0-400%, 100%=normal)"; textSize = 15f; setPadding(0, dp(12), 0, dp(4)) })
        volLabel = TextView(this).apply { textSize = 13f }
        root.addView(volLabel)
        volSeek = SeekBar(this).apply {
            max = 400
            progress = settings.volume
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fu: Boolean) {
                    volLabel.text = "$p%"
                    if (fu) settings.volume = p
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        volLabel.text = "${settings.volume}%"
        root.addView(volSeek)

        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    private fun refresh(msg: String? = null) {
        val vm = VoiceManager(this)
        val inst = vm.isSupertonicInstalled()
        val piper = vm.isPiperInstalled()
        status.text = msg ?: when {
            inst && piper -> "Model Supertonic-3 dan Piper (cepat) terpasang."
            inst -> "Model Supertonic-3 terpasang."
            piper -> "Model Piper (cepat) terpasang."
            else -> "Model belum diunduh."
        }
        voiceButton.text = if (inst) "Hapus Model Supertonic-3" else "Unduh Model Supertonic-3 (122MB)"
        piperButton.text = if (piper) "Hapus Model Piper Cepat" else "Unduh Model Piper Cepat (65MB)"
        val busy = VoiceInstaller.running.get() || speaking.get()
        voiceButton.isEnabled = !busy
        piperButton.isEnabled = !busy
        testButton.isEnabled = vm.isInstalled(settings.activeVoice) && !busy
        cacheInfo.text = "Cache: ${PhraseCache.count(this)} frasa siap (dari APK)"
    }

    private fun onVoiceBtn() {
        if (VoiceManager(this).isSupertonicInstalled()) {
            AlertDialog.Builder(this)
                .setTitle("Hapus Model Supertonic-3?")
                .setMessage("Model 122MB akan dihapus dari penyimpanan. Model Piper tidak ikut dihapus.")
                .setPositiveButton("Hapus") { _, _ ->
                    VoiceManager(this).deleteSupertonic()
                    PhraseCache.clear(this)
                    releaseEng()
                    refresh("Model Supertonic-3 dihapus.")
                }
                .setNegativeButton("Batal", null)
                .show()
        } else {
            startDownload()
        }
    }

    private fun onPiperBtn() {
        if (VoiceManager(this).isPiperInstalled()) {
            AlertDialog.Builder(this)
                .setTitle("Hapus Model Piper?")
                .setMessage("Model Piper 65MB akan dihapus dari penyimpanan. Model Supertonic-3 tidak ikut dihapus.")
                .setPositiveButton("Hapus") { _, _ ->
                    VoiceManager(this).deletePiper()
                    releaseEng()
                    refresh("Model Piper dihapus.")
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
        progress.progress = 0
        refresh("Mengunduh model Piper...")
        Thread {
            val r = runCatching {
                VoiceInstaller.installPiper(this) { p: Int, l: String ->
                    runOnUiThread {
                        if (!destroyed) {
                            progress.isIndeterminate = p < 0
                            if (p >= 0) progress.progress = p
                            status.text = l
                        }
                    }
                }
            }
            runOnUiThread {
                VoiceInstaller.running.set(false)
                r.onSuccess { refresh("Model Piper terpasang! Pilih suara CEPAT Piper lalu tes.") }
                    .onFailure { refresh("Gagal: ${it.message}") }
            }
        }.start()
    }

    private fun startDownload() {
        if (!VoiceInstaller.running.compareAndSet(false, true)) return
        releaseEng()
        progress.progress = 0
        refresh("Mengunduh model...")
        Thread {
            val r = runCatching {
                VoiceInstaller.install(this) { p: Int, l: String ->
                    runOnUiThread {
                        if (!destroyed) {
                            progress.isIndeterminate = p < 0
                            if (p >= 0) progress.progress = p
                            status.text = l
                        }
                    }
                }
            }
            runOnUiThread {
                VoiceInstaller.running.set(false)
                r.onSuccess { refresh("Model terpasang!") }
                    .onFailure { refresh("Gagal: ${it.message}") }
            }
        }.start()
    }

    private fun speakTest() {
        if (!VoiceManager(this).isInstalled(settings.activeVoice)) { refresh("Unduh dulu model untuk suara yang dipilih."); return }
        if (!speaking.compareAndSet(false, true)) return
        refresh("Memuat..."); testButton.isEnabled = false

        Thread {
            try {
                val eng = TtsEngine(applicationContext)
                engine = eng
                if (!eng.load(settings.activeVoice)) {
                    runOnUiThread { speaking.set(false); refresh("Gagal muat model.") }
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
                runOnUiThread { if (!destroyed) status.text = "Menghasilkan suara..." }

                val text = input.text.toString().trim().ifBlank { VoiceCatalog.SAMPLE_TEXT }
                val ok = eng.synthesize(settings.activeVoice, text, settings.speed, settings.pitch, settings.volume) { pcm: ByteArray ->
                    if (destroyed || !speaking.get()) false else t.write(pcm, 0, pcm.size) > 0
                }

                t.stop(); t.release(); track = null; eng.unload(); engine = null
                runOnUiThread {
                    speaking.set(false)
                    if (!destroyed) refresh(if (ok) "Berhasil!" else "Gagal menghasilkan suara.")
                }
            } catch (e: Throwable) {
                runCatching { track?.stop() }; runCatching { track?.release() }; track = null
                runCatching { engine?.unload() }; engine = null
                runOnUiThread {
                    speaking.set(false)
                    if (!destroyed) refresh("Error: ${e.message}")
                }
            }
        }.start()
    }

    private fun releaseEng() {
        runCatching { track?.stop() }; runCatching { track?.release() }; track = null
        runCatching { engine?.unload() }; engine = null
    }

    override fun onDestroy() {
        destroyed = true; speaking.set(false); releaseEng(); super.onDestroy()
    }
}