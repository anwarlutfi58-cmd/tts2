package com.pla.tts

import android.content.Context

class PlaSettings(context: Context) {
    private val prefs = context.getSharedPreferences("pla_tts", Context.MODE_PRIVATE)

    var activeVoice: String
        get() = prefs.getString("active_voice", VoiceCatalog.defaultVoiceId()) ?: VoiceCatalog.defaultVoiceId()
        set(v) { prefs.edit().putString("active_voice", v).apply() }

    var speed: Float
        get() = prefs.getFloat("speed", 1.0f).coerceIn(0.5f, 3.0f)
        set(v) { prefs.edit().putFloat("speed", v.coerceIn(0.5f, 3.0f)).apply() }

    var volume: Int
        get() = prefs.getInt("volume", 150).coerceIn(0, 400)
        set(v) { prefs.edit().putInt("volume", v.coerceIn(0, 400)).apply() }

    var pitch: Float
        get() = prefs.getFloat("pitch", 1.0f).coerceIn(0.5f, 2.0f)
        set(v) { prefs.edit().putFloat("pitch", v.coerceIn(0.5f, 2.0f)).apply() }
}