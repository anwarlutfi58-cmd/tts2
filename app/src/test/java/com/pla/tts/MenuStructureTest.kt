package com.pla.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uji struktur menu + katalog suara (murni JVM, tanpa Android). */
class MenuStructureTest {

    @Test
    fun everyPageAppearsExactlyOnceInMenu() {
        val ids = MenuStructure.GROUPS.flatMap { it.items }.map { it.pageId }
        assertEquals(MenuStructure.ALL_PAGES.sorted(), ids.sorted())
        assertEquals("tidak boleh ada baris menu ganda", ids.size, ids.toSet().size)
    }

    @Test
    fun everyMenuRowHasTitleAndSubtitle() {
        for (g in MenuStructure.GROUPS) {
            assertTrue(g.title.isNotBlank())
            for (item in g.items) {
                assertTrue("judul kosong: ${item.pageId}", item.title.isNotBlank())
                assertTrue("keterangan kosong: ${item.pageId}", item.subtitle.isNotBlank())
                assertNotNull(MenuStructure.itemFor(item.pageId))
            }
        }
    }

    @Test
    fun onlyPiperVoiceRemains() {
        assertEquals(1, VoiceCatalog.ALL_VOICES.size)
        assertEquals(VoiceCatalog.PIPER_ID, VoiceCatalog.ALL_VOICES.first().id)
        assertEquals(VoiceCatalog.PIPER_ID, VoiceCatalog.defaultVoiceId())
        assertEquals(22050, VoiceCatalog.sampleRateFor(VoiceCatalog.PIPER_ID))
    }
}
