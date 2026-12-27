package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.Source
import com.vabugeode.app.data.OfflineMap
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

    @Test fun statesDoNotPromiseACopyOrMapUntilItExists() {
        val none = OfflineMap.State.None
        val ready = OfflineMap.State.Ready(200, OfflineMap.Format.PMTILES_VECTOR)
        assertEquals("Проверяем файлы…", offlineSummary(null, null))
        assertEquals("Нет загруженных карт", offlineSummary(none, none))
        assertEquals("Копирование карты…", offlineSummary(ready, OfflineMap.State.Copying(0.5f)))
        assertEquals("На телефоне · схема", offlineSummary(ready, none))
        assertEquals("На телефоне · спутник", offlineSummary(none, ready))
        assertEquals("На телефоне · схема и спутник", offlineSummary(ready, ready))
        assertTrue("копий пока нет" in backupSummary(true, false, null))
        assertTrue("выкл." in backupSummary(false, false, null))
        assertTrue("Идёт" in backupSummary(false, true, null))
    }
}
