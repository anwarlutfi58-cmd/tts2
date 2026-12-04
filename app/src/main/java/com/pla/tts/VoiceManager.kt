package com.pla.tts

import android.content.Context
import java.io.File

class VoiceManager(private val context: Context) {
    val voicesDir: File get() = File(context.filesDir, "voices").apply { mkdirs() }
    val supertonicDir: File get() = File(voicesDir, VoiceCatalog.SUPERTONIC_DIR)
    val piperDir: File get() = File(voicesDir, VoiceCatalog.PIPER_DIR)

    fun isSupertonicInstalled(): Boolean {
        if (!supertonicDir.exists()) return false
        return VoiceCatalog.SUPERTONIC_FILES.all { File(supertonicDir, it).isFile && File(supertonicDir, it).length() > 0 }
    }

    fun isPiperInstalled(): Boolean {
        if (!piperDir.exists()) return false
        return VoiceCatalog.PIPER_FILES.all { File(piperDir, it).isFile && File(piperDir, it).length() > 0 } &&
            File(piperDir, "espeak-ng-data").isDirectory
    }

    fun isInstalled(voiceId: String): Boolean =
        if (VoiceCatalog.isFast(voiceId)) isPiperInstalled() else isSupertonicInstalled()

    fun anyInstalled(): Boolean = isSupertonicInstalled() || isPiperInstalled()

    fun deleteAll() {
        voicesDir.deleteRecursively()
        voicesDir.mkdirs()
    }

    fun deletePiper() {
        piperDir.deleteRecursively()
    }

    fun deleteSupertonic() {
        supertonicDir.deleteRecursively()
    }
}