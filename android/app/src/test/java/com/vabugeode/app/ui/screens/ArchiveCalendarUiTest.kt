package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.ui.theme.VabuTheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h784dp-xhdpi")
class ArchiveCalendarUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun trip(name: String, date: String): HikeSummary {
        val start = LocalDate.parse(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val end = start + 3_600_000L
        return HikeSummary("unit", start / 1000, name, start, end, 2.4, 3.0, 7.0, 1, 0, 12,
            phase = HikeStateMsg.ENDED, completedAtMs = end)
    }

    private fun open(rows: List<HikeSummary>, choose: (HikeSummary) -> Unit = {}) {
        compose.setContent { VabuTheme { ArchiveTotalsButton(rows, { it.name.orEmpty() }, choose) } }
        compose.onNodeWithContentDescription("Итоги походов").performClick()
        compose.onNodeWithText("Месяцы").assertIsSelected()
        compose.onNodeWithText("Дни").assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
    }

    private fun month(title: String) = compose.onNodeWithContentDescription(title, substring = true)

    @Test fun demoSwitchClearsTheSelectionAndBothHikesOnOneDayRemainReachable() {
        val morning = trip("Лес", "2024-02-29")
        val archived = morning.copy(device = "restored:2", name = "К озеру")
        val sample = trip("Демонстрация", "2024-02-01").copy(device = VIRTUAL_ID)
        var opened: HikeSummary? = null
        open(listOf(morning, archived, sample)) { opened = it }
        month("Январь 2024").assertHasNoClickAction()
        month("Февраль 2024. Дней со стартом 1. Походов 2").performClick()
        compose.onNodeWithText("Лес").assertIsDisplayed()
        compose.onNodeWithText("К озеру").assertIsDisplayed()
        compose.onNodeWithText("Демо").performClick()
        compose.onNodeWithText("Лес").assertDoesNotExist()
        month("Февраль 2024").performClick()
        compose.onNodeWithText("Демонстрация").assertIsDisplayed()
        compose.onNodeWithText("Мои походы").performClick()
        compose.onNodeWithText("Демонстрация").assertDoesNotExist()
        month("Февраль 2024").performTouchInput { click() }
        compose.onNodeWithText("К озеру").performClick()
        assertEquals(archived, opened)
    }

    @Test fun restoreKeepsTheMonthButClosingAndReopeningStartsFresh() {
        val restore = StateRestorationTester(compose)
        val rows = listOf(trip("На север", "2024-01-07"), trip("Поляна", "2025-03-01"))
        restore.setContent { VabuTheme { ArchiveTotalsButton(rows, { it.name.orEmpty() }) {} } }
        compose.onNodeWithContentDescription("Итоги походов").performClick()
        compose.onNodeWithText("2024").performClick()
        compose.onNodeWithText("Дни").performClick()
        month("Январь 2024").performClick()
        compose.onNodeWithText("На север").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Дни").assertIsSelected()
        compose.onNode(hasText("2024") and hasClickAction()).assertIsSelected()
        compose.onNodeWithText("На север").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть итоги").performClick()
        compose.onNodeWithContentDescription("Итоги походов").performClick()
        compose.onNodeWithText("Месяцы").assertIsSelected()
        compose.onNodeWithText("Все годы").assertIsSelected()
        compose.onNodeWithText("На север").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun lastRowIsReachableAndCollapsibleWithLargeType() {
        val old = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(1.6f)
        try {
            open(listOf(trip("Первый снег", "2025-12-10")))
            compose.onNode(hasScrollToIndexAction())
                .performScrollToNode(hasContentDescription("Декабрь 2025", substring = true))
            month("Декабрь 2025").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                .performTouchInput { click() }
            compose.onNodeWithText("Первый снег").assertIsDisplayed()
            month("Декабрь 2025").performClick()
            compose.onNodeWithText("Первый снег").assertDoesNotExist()
        } finally {
            RuntimeEnvironment.setFontScale(old)
        }
    }
}
