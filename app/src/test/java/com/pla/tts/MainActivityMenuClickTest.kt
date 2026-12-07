package com.pla.tts

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Uji klik menu utama dengan cara TalkBack/CSR mengaktifkannya:
 * ACTION_CLICK aksesibilitas pada baris (diterjemahkan Android menjadi
 * performClick) — baris wajib clickable + punya OnClickListener sendiri.
 * Setiap baris harus membuka MenuPageActivity dengan halaman yang benar,
 * dan setiap halaman harus bisa dibangun dengan judul menu yang sama.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityMenuClickTest {

    @Test
    fun everyMenuRowOpensItsOwnPage() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        val rows = mutableListOf<View>()
        MainActivity.collectMenuRows(root, rows)

        val expected = MenuStructure.GROUPS.flatMap { it.items }
        assertEquals("jumlah baris menu harus sama dengan struktur menu",
            expected.size, rows.size)

        for (item in expected) {
            val row = rows.find { it.tag == item.pageId }
            assertNotNull("baris menu tidak ditemukan: ${item.pageId}", row)
            row!!
            assertTrue("baris harus clickable: ${item.pageId}", row.isClickable)
            assertTrue("baris harus punya label aksesibilitas: ${item.pageId}",
                !row.contentDescription.isNullOrBlank())
            assertTrue("satu pengumuman per baris harus menyebut judul: ${item.pageId}",
                row.contentDescription.toString().contains(item.title))

            // Cara TalkBack mengaktifkan: ACTION_CLICK aksesibilitas.
            val info = AccessibilityNodeInfo.obtain(row)
            val clicked = row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
            info.recycle()
            assertTrue("ACTION_CLICK gagal: ${item.pageId}", clicked)

            val next = shadowOf(activity).nextStartedActivity
            assertNotNull("klik tidak membuka halaman: ${item.pageId}", next)
            assertEquals(MenuPageActivity::class.java.name, next.component?.className)
            assertEquals(item.pageId, next.getStringExtra(MenuPageActivity.EXTRA_PAGE))
        }
        controller.destroy()
    }

    @Test
    fun everyPageBuildsWithItsMenuTitle() {
        val ctx = RuntimeEnvironment.getApplication()
        for (item in MenuStructure.GROUPS.flatMap { it.items }) {
            val intent = Intent(ctx, MenuPageActivity::class.java)
                .putExtra(MenuPageActivity.EXTRA_PAGE, item.pageId)
            val controller = Robolectric.buildActivity(MenuPageActivity::class.java, intent).setup()
            val page = controller.get()
            assertEquals("judul halaman salah: ${item.pageId}", item.title, page.title.toString())
            controller.destroy()
        }
    }

    @Test
    fun legacyVoiceSettingMigratesToPiper() {
        val ctx = RuntimeEnvironment.getApplication()
        // Simulasikan setelan lama: suara aktif menunjuk id yang sudah
        // dihapus dari katalog (mesin lama). Getter wajib mengembalikan
        // suara bawaan Piper, bukan id lama itu.
        ctx.getSharedPreferences("pla_tts", Context.MODE_PRIVATE)
            .edit().putString("active_voice", "suara-lama-yang-sudah-dihapus").apply()
        val settings = PlaSettings(ctx)
        assertEquals(VoiceCatalog.PIPER_ID, settings.activeVoice)
        // Dan nilai tersimpan ikut diperbaiki.
        val stored = ctx.getSharedPreferences("pla_tts", Context.MODE_PRIVATE)
            .getString("active_voice", null)
        assertEquals(VoiceCatalog.PIPER_ID, stored)
    }
}
