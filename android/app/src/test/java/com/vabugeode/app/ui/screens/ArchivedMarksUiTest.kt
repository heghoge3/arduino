package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h568dp-xhdpi")
class ArchivedMarksUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(500)
        val view = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun startHasItsOwnTimestampAndPlannedPinsHaveNoInventedEventTime() {
        val start = 1_780_050_000_000L
        val end = start + 180_000
        val rows = listOf(
            Mark(com.vabugeode.app.data.START_MARK, start, MarkType.TEXT, "Старт", 60.15, 30.01),
            Mark(1, start + 70_000, MarkType.TEXT, "Вода", 60.16, 30.02),
            Mark(-1, 0, MarkType.TEXT, "Перевал", 60.17, 30.03),
        )
        var opened: Long? = null
        compose.setContent {
            VabuTheme { ArchivedMarks(rows, start, end) { opened = it } }
        }
        compose.onNodeWithText("Метки похода · 3").performClick()
        compose.onNodeWithText("Старт").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("На телефоне").assertExists()
        capture("goal-archive")
        compose.onNodeWithText("Старт").performClick()
        assertEquals(start, opened)
        compose.onNodeWithText("Метки похода · 3").performClick()
        compose.onNodeWithText("Перевал").performScrollTo().performClick()
        assertEquals(end, opened)
    }

    @Test fun deletionNeedsConfirmationAndDoesNotSeek() {
        val point = Mark(1, 1500L, MarkType.TEXT, "Вода", 60.0, 30.0)
        var removed: Mark? = null
        compose.setContent {
            VabuTheme { ArchivedMarks(listOf(point), 1000, 3000, remove = { removed = it }) { error("unexpected seek") } }
        }
        compose.onNodeWithText("Метки похода · 1").performClick()
        compose.onNodeWithContentDescription("Удалить метку Вода").performClick()
        compose.onNodeWithText("Отмена").performClick()
        assertEquals(null, removed)
        compose.onNodeWithContentDescription("Удалить метку Вода").performClick()
        compose.onNodeWithText("Удалить").performClick()
        assertEquals(point, removed)
    }

    @Test fun onlyPositionedMarksOpenTheirOwnMoment() {
        val start = 1_780_050_000_000L
        val marks = listOf(
            Mark(1, start + 5_000L, MarkType.MARK, "Стоянка", null, null),
            Mark(2, start + 45_000L, MarkType.FOUND, "Ёлка на склоне", 54.0, 31.0),
            Mark(3, start + 60_000L, MarkType.INTERESTING, "Мост", null, null),
            Mark(4, start + 75_000L, MarkType.ENTER, "", 54.2, 31.2),
            Mark(5, start + 85_000L, MarkType.MARK, "Вода", null, null),
        )
        var opened: Long? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                VabuTheme {
                    Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                        Column {
                            ArchivedMarks(marks, start, start + 90_000L) { opened = it }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("На карте · 2 из 5").assertIsDisplayed()
        compose.onNodeWithText("Метки похода · 5").performClick()
        compose.onNodeWithText("№1 · Стоянка").assertIsDisplayed().assertHasNoClickAction()
        capture("archive-marks-ui")
        compose.onNode(hasSetTextAction()).performTextReplacement("елка")
        compose.onNodeWithText("№1 · Стоянка").assertDoesNotExist()
        assertNull(opened)
        compose.onNodeWithText("№2 · Ёлка на склоне").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("Закрыть метки").assertDoesNotExist()
        assertEquals(marks[1].tsUtcMs, opened)
    }

    @Test fun markListIsAvailableWithoutATrackAndSeeksToTheRecordedTime() {
        val start = LocalDateTime.parse("2026-07-14T10:00").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val mark = Mark(1, start + 75_000L, MarkType.MARK, "Стоянка", null, null)
        val marks = androidx.compose.runtime.mutableStateOf(listOf(mark))
        val row = HikeSummary("unit", start / 1000, null, start, start + 120_000L, 0.0, 0.0, 0.0, 1, 0, 0)
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        HikeDetailsReview(row, emptyList<com.vabugeode.app.model.TrackPoint>() to marks.value,
                            .75, true, {}, {}, {}, {})
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Метки похода · 2").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Маршрут не записан").assertExists()
        compose.onNodeWithText("Метки похода · 2").performScrollTo().performClick()
        compose.onNode(hasAnyAncestor(isDialog()) and hasText("Старт")).assertHasNoClickAction()
        compose.onNodeWithText("№1 · Стоянка").assertHasNoClickAction()
        compose.onNodeWithContentDescription("Закрыть метки").performClick()
        compose.runOnIdle { marks.value = listOf(mark.copy(lat = 54.0, lon = 31.0)) }
        compose.onNodeWithText("Метки похода · 2").performScrollTo().performClick()
        compose.onNodeWithText("№1 · Стоянка").performClick()
        val full = compose.onNode(hasAnyAncestor(isDialog()) and hasContentDescription("Время на треке"))
        assertEquals("10:01", full.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.onNodeWithContentDescription("Закрыть карту").performClick()
        compose.onNodeWithText("Метки похода · 2").assertExists()
    }
}
