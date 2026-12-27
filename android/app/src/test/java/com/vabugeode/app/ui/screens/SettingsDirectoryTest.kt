package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.Source
import org.junit.Assert.*
import org.junit.Test

class SettingsDirectoryTest {
    @Test fun queriesFindTasksAndRespectTheSource() {
        fun find(text: String) = matchingSettings(Source.GADGET, text)
        assertEquals(listOf(SettingsPage.MAPS), find("  ОФЛАЙН    карты "))
        assertEquals(listOf(SettingsPage.WATCH), find("xos уведом"))
        assertEquals(listOf(SettingsPage.LOOK), find("звук стекло"))
        assertEquals(listOf(SettingsPage.FIRMWARE), find("OTA"))
        assertEquals(listOf(SettingsPage.CONNECTION), find("блюТуз"))
        assertEquals(listOf(SettingsPage.GPS), find("шаг длина"))
        assertTrue(find("климат").isEmpty())
        assertFalse(SettingsPage.GUIDE in find(""))
        assertTrue(matchingSettings(Source.EMULATOR, "OTA").isEmpty())
        assertEquals(listOf(SettingsPage.WALK), matchingSettings(Source.EMULATOR, "привал"))
        for (page in SettingsPage.entries - SettingsPage.GUIDE) {
            assertTrue(page in matchingSettings(page.source ?: Source.GADGET, page.title))
        }
    }
}
