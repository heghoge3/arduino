package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.Source
import com.vabugeode.app.data.OfflineMap
import org.junit.Assert.*
import org.junit.Test

class SettingsDirectoryTest {
    @Test fun mapToolsStayInQueryOrderAndNeverGuessArbitraryWords() {
        assertEquals(listOf(MapTool.GOALS, MapTool.MARKS), requestedMapTools("ЦЕЛИ, метки и точки маршрута"))
        assertEquals(listOf(MapTool.MARKS, MapTool.GOALS), requestedMapTools("К метке по маршруту"))
        assertTrue(requestedMapTools("точка доступа").isEmpty())
        assertTrue(requestedMapTools("заметки").isEmpty())
        assertEquals("метки и цели", settingsCorrection(Source.EMULATOR, "vtnrb b wtkb"))
        assertNull(layoutSuggestion(Source.GADGET, "vtnrb jksr"))
    }

    @Test fun queriesFindTasksAndRespectTheSource() {
        fun find(text: String) = matchingSettings(Source.GADGET, text)
        assertEquals(listOf(SettingsPage.MAPS), find("  ОФЛАЙН    карты "))
        assertEquals(listOf(SettingsPage.WATCH), find("xos уведом"))
        assertEquals(listOf(SettingsPage.LOOK), find("звук стекло"))
        assertFalse(SettingsPage.LOOK in find("Ночлег"))
        assertFalse(SettingsPage.LOOK in find("часы"))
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

    @Test fun localPhrasesAndCorrectionsDoNotSwitchModes() {
        fun find(query: String) = matchingSettings(Source.GADGET, query)
        assertEquals(listOf(SettingsPage.FIRMWARE), find("Как обновить прошивку?"))
        assertEquals(listOf(SettingsPage.BACKUPS), find("Резервная копия"))
        assertEquals(listOf(SettingsPage.GPS), find("Где изменить длину шага"))
        assertEquals(listOf(SettingsPage.MAPS), find("Карта без сети"))
        assertEquals(listOf(SettingsPage.LOOK), find("как отключить звук"))
        assertTrue(find("???").isEmpty())
        assertTrue(find("прошивак").isEmpty())
        assertEquals("прошивка", settingsCorrection(Source.GADGET, "ПРОШИВАК"))
        assertEquals("аккумулятор", settingsCorrection(Source.GADGET, "акумулятор"))
        assertEquals("компас", settingsCorrection(Source.GADGET, "компасс"))
        assertNull(settingsCorrection(Source.GADGET, "климаат"))
        assertNull(settingsCorrection(Source.GADGET, "зар"))
        assertNull(settingsCorrection(Source.GADGET, "два слова"))
    }

    @Test fun wrongLayoutIsAnExplicitSuggestionFromKnownWordsOnly() {
        assertEquals("прошивка", settingsCorrection(Source.GADGET, "GHJIBDRF"))
        assertEquals("как обновить прошивку", settingsCorrection(Source.GADGET, "rfr j,yjdbnm ghjibdre"))
        assertEquals("gps", settingsCorrection(Source.GADGET, "пзы"))
        assertEquals("bluetooth", settingsCorrection(Source.GADGET, "идгуещщер"))
        assertNull(layoutSuggestion(Source.EMULATOR, "ghjibdrf"))
        assertNull(layoutSuggestion(Source.GADGET, "ghjibdrф"))
        assertNull(layoutSuggestion(Source.GADGET, "xqvdt"))
        assertNull(layoutSuggestion(Source.GADGET, "rfr"))
        assertTrue(matchingSettings(Source.GADGET, "ghjibdrf").isEmpty())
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
