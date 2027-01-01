package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import java.time.ZoneId
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.sin
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.theme.VabuTheme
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
@Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
class ReplayClockUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun capture(name: String, dialog: android.app.Dialog? = null) {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val view = checkNotNull((dialog ?: org.robolectric.shadows.ShadowDialog.getLatestDialog()).window).decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
    }

    private fun checkMap(name: String) {
        val start = LocalDateTime.parse("2026-12-28T23:19:33").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val sample = HikeImprintTest().walk(0).first()
        val track = (0..100).map { minute ->
            val t = 2 * Math.PI * minute / 100
            sample.copy(tsUtcMs = start + minute * 60_000L, steps = minute * 93,
                lat = 60.1 + .007 * sin(t) + .0007 * sin(7 * t),
                lon = 30.4 + .011 * kotlin.math.cos(t) + .002 * sin(4 * t),
                tempRaw = 18.5, tempCorr = 18.5, speedKmh = 4.2, relativeAltitudeM = 30.0)
        }
        val hike = summarize("sample", start / 1000, null, track, emptyList())
        val pins = HikeGoals(compose.activity.getSharedPreferences("clock", 0))
        val key = HikeGoalKey(hike.device, hike.hike)
        var exported = emptyList<com.vabugeode.app.model.Mark>()
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                        HikeDetailsReview(hike, track to emptyList(), .75, true, {}, {}, {}, {}, pins,
                            export = { _, visible, _ -> androidx.compose.runtime.SideEffect { exported = visible } })
                    }
                }
            }
        }
        compose.waitUntil(15_000) {
            compose.onAllNodesWithContentDescription("Развернуть карту").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Развернуть карту").performScrollTo().performClick()
        val time = compose.onNode(hasTestTag("replay-time") and hasAnyAncestor(isDialog()))
        time.assertIsDisplayed()
        val map = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        time.performClick()
        val input = compose.onNodeWithTag("replay-clock-input")
        input.assertTextContains("00:59:33")
        input.performTextClearance()
        compose.onNodeWithText("Показать").assertIsNotEnabled()
        input.performTextReplacement("0815")
        compose.onNodeWithText("Показать").assertIsNotEnabled()
        input.performTextReplacement("0015")
        compose.onNodeWithText("Поставить метку").assertDoesNotExist()
        compose.onNodeWithText("Рядом нет надёжной точки GPS").assertExists()
        capture("clock-day-$name")
        compose.onNodeWithText("Показать").performScrollTo().performClick()
        time.assertTextContains("29 дек · 00:15")
        capture("clock-track-$name", map)
        time.performClick()
        compose.onNodeWithContentDescription("Предыдущий день").performClick()
        compose.onNodeWithContentDescription("Предыдущий день").assertIsNotEnabled()
        compose.onNodeWithTag("replay-clock-input").performTextReplacement("23:19:33")
        capture("clock-start-$name")
        compose.onNodeWithText("Показать").performScrollTo().performClick()
        time.assertTextContains("28 дек · 23:19")
        compose.onNodeWithContentDescription("Закрыть карту").performClick()
        compose.onNodeWithTag("replay-time").performScrollTo().assertTextContains("28 дек · 23:19").performClick()
        compose.onNodeWithText("Момент на треке").assertIsDisplayed()
        compose.onNodeWithTag("replay-clock-input").performTextReplacement("234133")
        compose.onNodeWithText("Поставить метку").performScrollTo()
        capture("pin-choice-$name")
        compose.onNodeWithText("Поставить метку").performClick()
        compose.onNodeWithContentDescription("Вернуться ко времени").performClick()
        assertTrue(pins.savedMarks(key).isEmpty())
        compose.onNodeWithText("Поставить метку").performScrollTo().performClick()
        compose.onNodeWithTag("replay-pin-name").performScrollTo().performTextReplacement("Тихая бухта")
        compose.onNodeWithText("Сохранить").performScrollTo()
        capture("pin-edit-$name")
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitForIdle()
        val pin = pins.savedMarks(key).single()
        assertEquals("Тихая бухта", pin.text)
        assertEquals(track[22].tsUtcMs, pin.tsUtcMs)
        assertEquals(track[22].lat, pin.lat!!, .0000001)
        assertTrue(exported.contains(pin))
        compose.onNodeWithTag("replay-time").performScrollTo().assertTextContains("28 дек · 23:41").performClick()
        compose.onNodeWithText("Здесь уже есть метка").assertExists()
        compose.onNodeWithText("Поставить метку").assertDoesNotExist()
        compose.runOnIdle { pins.deleteMark(key, pin, archive = true) }
        compose.onNodeWithText("Поставить метку").assertExists()
        assertFalse(exported.contains(pin))
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun aTapThenIndividualDigitsReplacesThePresetButKeepsSubsequentCaretEdits() {
        var jump: Long? = null
        compose.setContent {
            VabuTheme { ReplayClockSheet(0, 86_399_999, 13 * 3600000L, java.time.ZoneOffset.UTC, {}) { jump = it } }
        }
        val text = compose.onNodeWithTag("replay-clock-input")
        text.performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(300)
        for (c in "0815") text.performTextInput(c.toString())
        compose.onNodeWithText("Показать").assertIsEnabled().performClick()
        assertEquals(29_700_000L, jump)
        text.performTextInputSelection(androidx.compose.ui.text.TextRange(2, 4))
        text.performTextInput("30")
        compose.onNodeWithText("Показать").performClick()
        assertEquals(30_600_000L, jump)
    }

    @Test fun digitFormattingTracksEveryCursorPositionIncludingPastedTimes() {
        for ((raw, display) in mapOf("0" to "0", "08" to "08", "815" to "8:15", "0015" to "00:15",
                "81529" to "8:15:29", "081529" to "08:15:29", "8:15" to "8:15", "1234567" to "1234567")) {
            val result = ClockDigits.filter(androidx.compose.ui.text.AnnotatedString(raw))
            assertEquals(display, result.text.text)
            val offsets = result.offsetMapping
            for (p in 0..raw.length)
                assertEquals(p, offsets.transformedToOriginal(offsets.originalToTransformed(p)))
            val back = (0..display.length).map(offsets::transformedToOriginal)
            assertEquals((0..raw.length).toList(), back.distinct())
            assertEquals(back.sorted(), back)
        }
    }

    @Test fun jumpInEitherDirectionAcrossMidnight() = checkMap("normal")

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowAndLarge() {
        RuntimeEnvironment.setFontScale(2f)
        checkMap("large")
    }
}
