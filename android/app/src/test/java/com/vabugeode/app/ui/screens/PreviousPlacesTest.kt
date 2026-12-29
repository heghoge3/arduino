package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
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
class PreviousPlacesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val point = Mark(24, 0, MarkType.TEXT, "Родник", 60.1510643, 30.5262899)
    private val current = HikeGoalKey("phone", 1_798_500_000L)
    private val trip = PreviousHike(1_797_000_000L, "Поход 5", 1L)
    private val past = listOf(trip, PreviousHike(1_795_000_000L, "Вдоль реки", 2L),
        PreviousHike(1_793_000_000L, "Каменная тропа", 3L))
    private var chosen: Mark? = null

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val view = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
    }

    private fun open(name: String) {
        val loaded = mutableListOf<HikeGoalKey>()
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent { VabuTheme {
            NewRouteMark(emptyList(), emptyList(), null, emptyList(), {}, {}, {}, {},
                history = { selected, choose ->
                    PreviousPlaces(past, current, selected, choose, 0, { key ->
                        loaded += key
                        listOf(point, point.copy(id = -5, text = "Сосновая поляна", lat = 59.93321),
                            point.copy(id = 8, text = "Развилка", lon = 30.51163))
                    }) { chosen = it }
                }) { _, _, _ -> fail() }
        } }
        capture("past-menu-$name")
        compose.onNodeWithText("Из прошлых походов").performScrollTo().performClick()
        compose.onNodeWithText("Поход 5").assertIsDisplayed()
        assertTrue(loaded.isEmpty())
        capture("past-hikes-$name")
        compose.onNodeWithText("Поход 5").performClick()
        compose.onNodeWithText("Родник").assertIsDisplayed()
        assertEquals(listOf(HikeGoalKey("phone", trip.hike)), loaded)
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Родник").assertIsDisplayed()
        capture("past-pins-$name")
        compose.onNodeWithContentDescription("Назад к выбору похода").performClick()
        compose.onNodeWithContentDescription("Назад к созданию метки").performClick()
        assertNull(chosen)
        compose.onNodeWithText("Из прошлых походов").performScrollTo().performClick()
        compose.onNodeWithText("Поход 5").performClick()
        compose.onNodeWithText("Родник").performClick()
        assertEquals(point, chosen)
    }

    @Test fun opensOnlyOneHikeAndReturnsWithoutSaving() = open("normal")

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowAndDoubleFont() {
        RuntimeEnvironment.setFontScale(2f)
        open("large")
    }

    @Test fun errorsAllowRetryAndAnEditCannotLeaveAStaleMarkOrHike() {
        var attempts = 0
        val hikes = mutableStateOf(past)
        val changes = mutableStateOf(0)
        compose.setContent { VabuTheme {
            PreviousPlaces(hikes.value, current, trip.hike, {}, changes.value, {
                when (++attempts) {
                    1 -> throw java.io.IOException()
                    2 -> listOf(point)
                    else -> emptyList()
                }
            }) { fail() }
        } }
        compose.onNodeWithText("Попробовать снова").performClick()
        compose.onNodeWithText("Родник").assertIsDisplayed()
        compose.runOnIdle { changes.value++ }
        compose.onNodeWithText("Родник").assertDoesNotExist()
        compose.onNodeWithText("В этом походе нет меток с координатами.").assertIsDisplayed()
        compose.runOnIdle { hikes.value = emptyList() }
        compose.onNodeWithText("Поход больше недоступен.").assertIsDisplayed()
        assertEquals(3, attempts)
    }
}
