package com.pla.tts

import android.content.Context

class PlaSettings(context: Context) {
    private val prefs = context.getSharedPreferences("pla_tts", Context.MODE_PRIVATE)

    var activeVoice: String
        // Migrasi aman (2026-12-07): mesin lama dihapus dari aplikasi.
        // Bila setelan lama masih menunjuk suara yang sudah tidak ada di
        // katalog, kembalikan suara bawaan (Piper) agar aplikasi tidak
        // bisu/rusak setelah update — dan perbaiki nilai tersimpannya.
        get() {
            val stored = prefs.getString("active_voice", null)
            if (stored != null && VoiceCatalog.findById(stored) != null) return stored
            val fallback = VoiceCatalog.defaultVoiceId()
            if (stored != null) prefs.edit().putString("active_voice", fallback).apply()
            return fallback
        }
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
