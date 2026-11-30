package com.pla.tts

import android.content.Context
import java.io.File

class VoiceManager(private val context: Context) {
    val voicesDir: File get() = File(context.filesDir, "voices").apply { mkdirs() }
    val supertonicDir: File get() = File(voicesDir, VoiceCatalog.SUPERTONIC_DIR)

    fun isSupertonicInstalled(): Boolean {
        if (!supertonicDir.exists()) return false
        return VoiceCatalog.SUPERTONIC_FILES.all { File(supertonicDir, it).isFile && File(supertonicDir, it).length() > 0 }
    }

    fun isInstalled(voiceId: String): Boolean = isSupertonicInstalled()

    fun deleteAll() {
        voicesDir.deleteRecursively()
        voicesDir.mkdirs()
    }
}