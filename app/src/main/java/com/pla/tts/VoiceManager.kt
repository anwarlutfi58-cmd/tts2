package com.pla.tts

import android.content.Context
import java.io.File

class VoiceManager(private val context: Context) {
    private val voicesDir = File(context.filesDir, "voices").apply { mkdirs() }

    fun isInstalled(voiceId: String): Boolean {
        return when {
            voiceId.startsWith("supertonic") -> checkSupertonicFiles()
            else -> false
        }
    }

    private fun checkSupertonicFiles(): Boolean {
        val dir = File(voicesDir, VoiceCatalog.SUPERTONIC_DIR)
        if (!dir.exists()) return false
        
        return VoiceCatalog.SUPERTONIC_FILES.all { fileName ->
            File(dir, fileName).isFile
        }
    }

    fun markTested(sampleRate: Int, sampleCount: Int) {
        // Placeholder untuk menandai bahwa suara pernah berhasil diputar
        // Bisa dikembangkan nanti untuk menyimpan statistik atau flag cache
    }
}