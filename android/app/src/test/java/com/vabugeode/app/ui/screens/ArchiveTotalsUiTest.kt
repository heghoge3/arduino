package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h720dp-xhdpi")
class ArchiveTotalsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun trip(name: String, date: String, km: Double): HikeSummary {
        val start = Instant.parse("${date}T11:00:00Z").toEpochMilli()
        val end = start + 7_200_000L
        return HikeSummary("unit", start / 1000, name, start, end, km, 1.0, 5.0, 2, 0, 100,
            phase = HikeStateMsg.ENDED, completedAtMs = end)
    }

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

    @Test fun chooseYearAndMonthAndOpenOneTripWithoutMixingDemo() {
        val june = trip("Лесное озеро", "2024-06-11", 7.5)
        val july = trip("К старому мосту", "2024-07-14", 9.0)
        val next = trip("Перевал", "2025-04-04", 5.0)
        val demo = trip("Пробная запись", "2023-08-21", 2.0).copy(device = VIRTUAL_ID)
        val rows = listOf(next, july, june, demo)
        var opened: HikeSummary? = null
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Box { ArchiveTotalsButton(rows, { it.name.orEmpty() }) { opened = it } }
                }
            }
        }
        compose.onNodeWithContentDescription("Итоги походов").performClick()
        compose.onNodeWithText("21,5").assertIsDisplayed()
        capture("archive-totals-ui")
        compose.onNodeWithText("Демо").performClick()
        compose.onNodeWithText("август 2023").assertIsDisplayed()
        compose.onNodeWithText("2024").assertDoesNotExist()
        compose.onNodeWithText("Мои походы").performClick()
        compose.onNodeWithText("2024").performClick()
        compose.onNodeWithText("16,5").assertIsDisplayed()
        compose.onNodeWithText("апрель 2025").assertDoesNotExist()
        compose.onNodeWithText("июнь 2024").performScrollTo().performClick()
        compose.onNodeWithText("Лесное озеро").performScrollTo().performClick()
        assertEquals(june, opened)
        compose.onNodeWithContentDescription("Закрыть итоги").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun unavailableFinishOrDistanceDoNotBecomeRealZeros() {
        val unknownEnd = trip("Идём", "2024-06-11", 7.5).copy(phase = HikeStateMsg.ACTIVE)
        val missingDistance = trip("Привал", "2024-06-12", 0.0).copy(device = VIRTUAL_ID, points = 1)
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Box { ArchiveTotalsButton(listOf(unknownEnd, missingDistance), { it.name.orEmpty() }) {} }
                }
            }
        }
        compose.onNodeWithContentDescription("Итоги походов").performClick()
        compose.onNodeWithText("Пока нет походов", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Демо").performClick()
        compose.onAllNodesWithText("Дистанция неизвестна").onFirst().assertIsDisplayed()
        compose.onNodeWithText("0 км", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Закрыть итоги").performClick()
        compose.onNodeWithContentDescription("Закрыть итоги").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowTotalsWithLargeText() {
        val fontScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(1.8f)
        try {
            val hike = trip("Лесное озеро", "2024-06-11", 17.5)
            compose.setContent {
                VabuTheme {
                    Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                        Box { ArchiveTotalsButton(listOf(hike), { it.name.orEmpty() }) {} }
                    }
                }
            }
            compose.onNodeWithContentDescription("Итоги походов").performClick()
            compose.onNodeWithText("17,5").assertIsDisplayed()
            capture("archive-totals-large-ui")
            compose.onNodeWithText("июнь 2024").performScrollTo().performClick()
            compose.onNodeWithText("Лесное озеро").assertIsDisplayed()
            capture("archive-totals-expanded-ui")
        } finally {
            RuntimeEnvironment.setFontScale(fontScale)
        }
    }
}
