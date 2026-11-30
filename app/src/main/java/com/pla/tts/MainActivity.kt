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
    private lateinit var status: TextView; private lateinit var input: EditText; private lateinit var progress: ProgressBar
    private lateinit var voiceButton: Button; private lateinit var testButton: Button; private lateinit var cacheButton: Button
    private lateinit var voiceSpinner: Spinner; private lateinit var cacheInfo: TextView
    private lateinit var speedLabel: TextView; private lateinit var speedSeek: SeekBar
    private lateinit var volLabel: TextView; private lateinit var volSeek: SeekBar
    private lateinit var pitchLabel: TextView; private lateinit var pitchSeek: SeekBar
    private val speaking = AtomicBoolean(false); private val caching = AtomicBoolean(false)
    private var destroyed = false; private var engine: TtsEngine? = null; private var track: AudioTrack? = null
    private lateinit var settings: PlaSettings

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); settings = PlaSettings(this)
        val d = resources.displayMetrics.density; fun dp(v: Int) = (v * d).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }

        root.addView(TextView(this).apply { text = "PLA TTS — Supertonic-3"; textSize = 22f })
        status = TextView(this).apply { textSize = 15f; setPadding(0, dp(12), 0, dp(8)) }; root.addView(status)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }; root.addView(progress)

        // PILIH SUARA (10 speaker)
        root.addView(TextView(this).apply { text = "Pilih Suara:"; textSize = 15f; setPadding(0, dp(12), 0, dp(4)) })
        voiceSpinner = Spinner(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, VoiceCatalog.INDONESIAN_VOICES.map { it.name })
        voiceSpinner.adapter = adapter
        val idx = VoiceCatalog.INDONESIAN_VOICES.indexOfFirst { it.id == settings.activeVoice }.coerceAtLeast(0)
        voiceSpinner.setSelection(idx)
        voiceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) { settings.activeVoice = VoiceCatalog.INDONESIAN_VOICES[pos].id }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        root.addView(voiceSpinner)

        voiceButton = Button(this).apply { setOnClickListener { onVoiceBtn() } }; root.addView(voiceButton)
        input = EditText(this).apply { setText(VoiceCatalog.SAMPLE_TEXT); minLines = 2 }; root.addView(input)
        testButton = Button(this).apply { text = "🔊 Tes Suara"; setOnClickListener { speakTest() } }; root.addView(testButton)

        cacheInfo = TextView(this).apply { textSize = 13f; setPadding(0, dp(8), 0, dp(4)) }; root.addView(cacheInfo)
        cacheButton = Button(this).apply { text = "🧠 Bangun Cache Frasa"; setOnClickListener { buildCache() } }; root.addView(cacheButton)

        // KECEPATAN
        root.addView(TextView(this).apply { text = "⚡ Kecepatan (0.5–3.0x)"; textSize = 15f; setPadding(0, dp(16), 0, dp(4)) })
        speedLabel = TextView(this).apply { textSize = 13f }; root.addView(speedLabel)
        speedSeek = SeekBar(this).apply { max = 250; progress = ((settings.speed - 0.5f) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar?, p: Int, fu: Boolean) { speedLabel.text = String.format("%.1fx", 0.5f + p / 100f); if (fu) settings.speed = 0.5f + p / 100f }; override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {} })
        }; speedLabel.text = String.format("%.1fx", settings.speed); root.addView(speedSeek)

        // NADA
        root.addView(TextView(this).apply { text = "🎵 Nada (0.5–2.0x)"; textSize = 15f; setPadding(0, dp(12), 0, dp(4)) })
        pitchLabel = TextView(this).apply { textSize = 13f }; root.addView(pitchLabel)
        pitchSeek = SeekBar(this).apply { max = 150; progress = ((settings.pitch - 0.5f) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar?, p: Int, fu: Boolean) { pitchLabel.text = String.format("%.1fx", 0.5f + p / 100f); if (fu) settings.pitch = 0.5f + p / 100f }; override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {} })
        }; pitchLabel.text = String.format("%.1fx", settings.pitch); root.addView(pitchSeek)

        // VOLUME
        root.addView(TextView(this).apply { text = "🔊 Volume (0–400%)"; textSize = 15f; setPadding(0, dp(12), 0, dp(4)) })
        volLabel = TextView(this).apply { textSize = 13f }; root.addView(volLabel)
        volSeek = SeekBar(this).apply { max = 400; progress = settings.volume
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar?, p: Int, fu: Boolean) { volLabel.text = "$p%"; if (fu) settings.volume = p }; override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {} })
        }; volLabel.text = "${settings.volume}%"; root.addView(volSeek)

        setContentView(ScrollView(this).apply { addView(root) }); refresh()
    }

    private fun refresh(msg: String? = null) {
        val inst = VoiceManager(this).isSupertonicInstalled()
        status.text = msg ?: if (inst) "✅ Model Supertonic-3 terpasang." else "❌ Model belum diunduh."
        voiceButton.text = if (inst) "🗑 Hapus Model" else "⬇ Unduh Model Supertonic-3 (122MB)"
        voiceButton.isEnabled = !VoiceInstaller.running.get() && !speaking.get() && !caching.get()
        testButton.isEnabled = inst && !VoiceInstaller.running.get() && !speaking.get() && !caching.get()
        cacheButton.isEnabled = inst && !VoiceInstaller.running.get() && !speaking.get() && !caching.get()
        cacheInfo.text = "🧠 Cache: ${PhraseCache.count(this)} frasa"
    }

    private fun onVoiceBtn() {
        if (VoiceManager(this).isSupertonicInstalled()) AlertDialog.Builder(this).setTitle("Hapus Model?").setMessage("Model 122MB akan dihapus.").setPositiveButton("Hapus") { _, _ -> VoiceManager(this).deleteAll(); PhraseCache.clear(this); releaseEng(); refresh("Model dihapus.") }.setNegativeButton("Batal", null).show()
        else startDownload()
    }

    private fun startDownload() {
        if (!VoiceInstaller.running.compareAndSet(false, true)) return
        releaseEng(); progress.progress = 0; refresh("Mengunduh…")
        Thread { val r = runCatching { VoiceInstaller.install(this) { p, l -> runOnUiThread { if (!destroyed) { progress.isIndeterminate = p < 0; if (p >= 0) progress.progress = p; status.text = l } } } }
            runOnUiThread { VoiceInstaller.running.set(false); r.onSuccess { refresh("Terpasang! Membangun cache…"); buildCache() }.onFailure { refresh("Gagal: ${it.message}") } } }.start()
    }

    private fun buildCache() {
        if (!caching.compareAndSet(false, true)) return; refresh("Membangun cache…")
        Thread { try {
            val eng = TtsEngine(applicationContext); if (!eng.load(settings.activeVoice)) { runOnUiThread { caching.set(false); refresh("Gagal muat model.") }; return@Thread }
            val built = PhraseCache.buildCache(this, eng, settings.activeVoice, settings.speed, settings.pitch, settings.volume) { p, l -> runOnUiThread { if (!destroyed) { progress.progress = p; status.text = l } } }
            eng.unload(); runOnUiThread { caching.set(false); refresh("✅ Cache: $built frasa siap!") }
        } catch (e: Throwable) { runOnUiThread { caching.set(false); refresh("Cache error: ${e.message}") } } }.start()
    }

    private fun speakTest() {
        if (!VoiceManager(this).isSupertonicInstalled()) { refresh("Unduh dulu."); return }
        if (!speaking.compareAndSet(false, true)) return; refresh("Memuat…"); testButton.isEnabled = false
        Thread { try {
            val eng = TtsEngine(applicationContext); engine = eng
            if (!eng.load(settings.activeVoice)) { runOnUiThread { speaking.set(false); refresh("Gagal muat.") }; return@Thread }
            val sr = eng.sampleRate()
            val buf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(sr * 2)
            val t = AudioTrack(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(), AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(), buf, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
            t.setVolume(1.0f); track = t; t.play()
            runOnUiThread { if (!destroyed) status.text = "Menghasilkan suara…" }
            val text = input.text.toString().trim().ifBlank { VoiceCatalog.SAMPLE_TEXT }
            val ok = eng.synthesize(settings.activeVoice, text, settings.speed, settings.pitch, settings.volume) { pcm -> if (destroyed || !speaking.get()) false else t.write(pcm, 0, pcm.size) > 0 }
            t.stop(); t.release(); track = null; eng.unload(); engine = null
            runOnUiThread { speaking.set(false); if (!destroyed) refresh(if (ok) "✅ Berhasil!" else "❌ Gagal.") }
        } catch (e: Throwable) { runCatching { track?.stop() }; runCatching { track?.release() }; track = null; runCatching { engine?.unload() }; engine = null; runOnUiThread { speaking.set(false); if (!destroyed) refresh("Error: ${e.message}") } } }.start()
    }

    private fun releaseEng() { runCatching { track?.stop() }; runCatching { track?.release() }; track = null; runCatching { engine?.unload() }; engine = null }
    override fun onDestroy() { destroyed = true; speaking.set(false); caching.set(false); releaseEng(); super.onDestroy() }
}