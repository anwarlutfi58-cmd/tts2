package com.pla.tts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Layar utama = daftar menu bergaya WhatsApp (2026-12-07): dikelompokkan,
 * satu baris satu menu, tiap baris membuka halamannya sendiri
 * (MenuPageActivity). Baris adalah View sendiri yang clickable+focusable
 * dengan contentDescription berisi judul + keterangan, agar TalkBack/CSR
 * mengaktifkannya dengan ketuk dua kali (ACTION_CLICK -> performClick)
 * dan membacanya sebagai SATU pengumuman per baris.
 */
class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        // Bersihkan sisa model mesin lama di penyimpanan (di latar).
        Thread {
            try { VoiceManager(this).deleteLegacyModel() } catch (_: Throwable) {}
        }.apply { name = "pla-tts-cleanup"; isDaemon = true }.start()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        root.addView(TextView(this).apply {
            text = "PLA TTS"
            textSize = 22f
        })

        status = TextView(this).apply { textSize = 15f; setPadding(0, dp(8), 0, dp(8)) }
        root.addView(status)

        for (group in MenuStructure.GROUPS) {
            root.addView(TextView(this).apply {
                text = group.title
                textSize = 14f
                setPadding(0, dp(18), 0, dp(4))
                contentDescription = "Kelompok menu ${group.title}"
            })
            for (item in group.items) {
                val row = TextView(this).apply {
                    text = item.title
                    textSize = 17f
                    setPadding(dp(4), dp(14), dp(4), dp(14))
                    isClickable = true
                    isFocusable = true
                    tag = item.pageId
                    // Satu pengumuman utuh per baris untuk pembaca layar.
                    contentDescription = "${item.title}. ${item.subtitle}"
                    setOnClickListener { openPage(item.pageId) }
                }
                root.addView(row)
            }
        }

        setContentView(ScrollView(this).apply { addView(root) })
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshStatus()
    }

    private fun refreshStatus() {
        val vm = VoiceManager(this)
        status.text = if (vm.isPiperInstalled()) {
            "Model Piper terpasang. PLA TTS siap dipakai di CSR/TalkBack."
        } else {
            "Model Piper belum diunduh. Buka menu Model Suara Piper untuk mengunduh."
        }
        status.contentDescription = status.text
    }

    private fun openPage(pageId: String) {
        startActivity(Intent(this, MenuPageActivity::class.java).apply {
            putExtra(MenuPageActivity.EXTRA_PAGE, pageId)
        })
    }

    companion object {
        /** Untuk uji klik: semua baris menu yang terpasang di hierarki view. */
        fun collectMenuRows(root: View, out: MutableList<View>) {
            if (root.tag is String && root.tag in MenuStructure.ALL_PAGES && root.hasOnClickListeners()) {
                out.add(root)
            }
            if (root is android.view.ViewGroup) {
                for (i in 0 until root.childCount) collectMenuRows(root.getChildAt(i), out)
            }
        }
    }
}
