package com.pla.tts

import android.content.Context
import java.io.File

class VoiceManager(private val context: Context) {
    val voicesDir: File get() = File(context.filesDir, "voices").apply { mkdirs() }
    val piperDir: File get() = File(voicesDir, VoiceCatalog.PIPER_DIR)

    // Folder model mesin lama (sudah dihapus dari aplikasi 2026-12-07)
    // dikenali sebagai folder model apa pun di voicesDir yang BUKAN
    // folder Piper — dipakai hanya untuk membersihkan sisa unduhan lama.

    fun isPiperInstalled(): Boolean {
        if (!piperDir.exists()) return false
        return VoiceCatalog.PIPER_FILES.all { File(piperDir, it).isFile && File(piperDir, it).length() > 0 } &&
            File(piperDir, "espeak-ng-data").isDirectory
    }

    fun isInstalled(voiceId: String): Boolean =
        voiceId == VoiceCatalog.PIPER_ID && isPiperInstalled()

    fun anyInstalled(): Boolean = isPiperInstalled()

    /** Hapus sisa model mesin lama dari penyimpanan, bila ada: setiap
     *  subfolder di voicesDir selain folder Piper adalah sisa mesin lama. */
    fun deleteLegacyModel() {
        voicesDir.listFiles()?.forEach { f ->
            if (f.isDirectory && f.name != VoiceCatalog.PIPER_DIR) f.deleteRecursively()
        }
    }

    fun deleteAll() {
        voicesDir.deleteRecursively()
        voicesDir.mkdirs()
    }

    fun deletePiper() {
        piperDir.deleteRecursively()
    }
}
