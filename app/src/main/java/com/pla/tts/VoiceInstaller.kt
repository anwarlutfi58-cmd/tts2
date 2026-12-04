package com.pla.tts

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

object VoiceInstaller {
    val running = AtomicBoolean(false)

    fun install(context: Context, progress: (Int, String) -> Unit) {
        val vm = VoiceManager(context)
        if (vm.isSupertonicInstalled()) { progress(100, "Model sudah terpasang."); return }

        val staging = File(context.cacheDir, "voice-staging")
        val archive = File(context.cacheDir, "supertonic.tar.bz2")
        staging.deleteRecursively(); archive.delete(); staging.mkdirs()

        try {
            download(VoiceCatalog.SUPERTONIC_URL, archive, progress)
            progress(-1, "Membuka paket suara…")
            extract(archive, staging)

            val extracted = File(staging, VoiceCatalog.SUPERTONIC_DIR)
            require(extracted.isDirectory) { "Folder model tidak ditemukan dalam arsip." }
            VoiceCatalog.SUPERTONIC_FILES.forEach { f ->
                require(File(extracted, f).isFile) { "File hilang: $f" }
            }

            vm.voicesDir.mkdirs()
            vm.supertonicDir.deleteRecursively()
            if (!extracted.renameTo(vm.supertonicDir)) extracted.copyRecursively(vm.supertonicDir, true)
            require(vm.isSupertonicInstalled()) { "Pemasangan gagal." }
            progress(100, "Model Supertonic-3 terpasang!")
        } finally {
            archive.delete(); staging.deleteRecursively()
        }
    }

    /** Mesin CEPAT Piper VITS (ronde 3) — mekanisme unduh/ekstrak yang sama
     *  persis dengan Supertonic agar jalur lama tidak berubah. */
    fun installPiper(context: Context, progress: (Int, String) -> Unit) {
        val vm = VoiceManager(context)
        if (vm.isPiperInstalled()) { progress(100, "Model Piper sudah terpasang."); return }

        val staging = File(context.cacheDir, "voice-staging-piper")
        val archive = File(context.cacheDir, "piper.tar.bz2")
        staging.deleteRecursively(); archive.delete(); staging.mkdirs()

        try {
            download(VoiceCatalog.PIPER_URL, archive, progress)
            progress(-1, "Membuka paket suara cepat…")
            extract(archive, staging)

            val extracted = File(staging, VoiceCatalog.PIPER_DIR)
            require(extracted.isDirectory) { "Folder model Piper tidak ditemukan dalam arsip." }
            VoiceCatalog.PIPER_FILES.forEach { f ->
                require(File(extracted, f).isFile) { "File hilang: $f" }
            }
            require(File(extracted, "espeak-ng-data").isDirectory) { "Folder espeak-ng-data hilang." }

            vm.voicesDir.mkdirs()
            vm.piperDir.deleteRecursively()
            if (!extracted.renameTo(vm.piperDir)) extracted.copyRecursively(vm.piperDir, true)
            require(vm.isPiperInstalled()) { "Pemasangan Piper gagal." }
            progress(100, "Model Piper (cepat) terpasang!")
        } finally {
            archive.delete(); staging.deleteRecursively()
        }
    }

    private fun download(url: String, target: File, progress: (Int, String) -> Unit) {
        var current = url; var redirects = 0
        while (true) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false; conn.connectTimeout = 30000; conn.readTimeout = 120000
            conn.setRequestProperty("User-Agent", "PlaTTS/1.0")
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: throw RuntimeException("No redirect")
                current = if (loc.startsWith("/")) "https://github.com$loc" else loc
                conn.disconnect(); if (++redirects > 10) throw RuntimeException("Too many redirects"); continue
            }
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            val total = conn.contentLengthLong; var downloaded = 0L
            progress(0, "Mengunduh model (0%)…")
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); downloaded += n
                        if (total > 0) {
                            val pct = (downloaded * 100 / total).toInt()
                            progress(pct, "Mengunduh model ($pct%)…")
                        }
                    }
                }
            }
            conn.disconnect(); break
        }
    }

    private fun extract(archive: File, dest: File) {
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(archive.inputStream()))).use { tar ->
            var entry = tar.nextTarEntry
            while (entry != null) {
                val out = File(dest, entry.name)
                if (entry.isDirectory) { out.mkdirs() }
                else { out.parentFile?.mkdirs(); FileOutputStream(out).use { tar.copyTo(it) } }
                entry = tar.nextTarEntry
            }
        }
    }
}