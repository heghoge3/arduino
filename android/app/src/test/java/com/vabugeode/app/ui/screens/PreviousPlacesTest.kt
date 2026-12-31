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
                history = { selected, choose, _ ->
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

    private fun search(name: String) {
        val near = point.copy(text = "Лесной родник", lat = point.lat!! + .001)
        val far = point.copy(text = "Родник у дороги", lat = point.lat!! + .021)
        val gps = mutableStateOf<GoalFix?>(GoalFix(1_798_500_000_000L, point.lat!!, point.lon!!))
        val sources = mutableStateOf(past)
        val edits = mutableStateOf(0)
        var calls = 0
        val load: suspend (HikeGoalKey) -> List<Mark> = {
            calls++
            when (it.hike) {
                past[0].hike -> listOf(far)
                past[1].hike -> if (edits.value == 0) listOf(near) else emptyList()
                else -> listOf(point.copy(text = "Стоянка"))
            }
        }
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent { VabuTheme {
            NewRouteMark(emptyList(), emptyList(), gps.value, emptyList(), {}, {}, {}, {},
                history = { selected, choose, find ->
                    if (find) SearchPastPlaces(sources.value, current, edits.value, gps.value, load) { chosen = it }
                    else PreviousPlaces(sources.value, current, selected, choose, edits.value, load) { fail() }
                }) { _, _, _ -> fail() }
        } }
        fun awaitRow(text: String) {
            compose.waitUntil(5000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.onNodeWithText("Из прошлых походов").performScrollTo().performClick()
        assertEquals(0, calls)
        compose.onNodeWithContentDescription("Поиск меток во всех походах").performClick()
        awaitRow(far.text)
        compose.onNode(hasSetTextAction()).performTextInput("родник")
        compose.onNodeWithText("Ближе").performClick()
        awaitRow(near.text)
        compose.onNodeWithText(near.text).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("111 м", substring = true).assertExists()
        compose.onNodeWithText("Стоянка").assertDoesNotExist()
        assertEquals(3, calls)
        capture("past-near-$name")
        compose.runOnIdle { gps.value = gps.value!!.copy(lat = far.lat!!) }
        compose.onNodeWithText("111 м", substring = true).assertExists()
        compose.runOnIdle { gps.value = null }
        awaitRow(far.text)
        compose.onNodeWithText("Ближе").assertDoesNotExist()
        compose.onNodeWithText("111 м", substring = true).assertDoesNotExist()
        assertEquals(3, calls)
        restore.emulateSavedInstanceStateRestore()
        awaitRow(far.text)
        compose.onNodeWithText("Стоянка").assertDoesNotExist()
        capture("past-search-$name")
        compose.runOnIdle { edits.value++ }
        awaitRow(far.text)
        compose.onNodeWithText(near.text).assertDoesNotExist()
        compose.runOnIdle { sources.value = past.drop(1) }
        awaitRow("Метки не найдены")
        compose.onNodeWithText(far.text).assertDoesNotExist()
        compose.onNodeWithContentDescription("Назад к выбору похода").performScrollTo().performClick()
        assertNull(chosen)
        compose.onNodeWithContentDescription("Поиск меток во всех походах").performClick()
        awaitRow("Стоянка")
        compose.onNodeWithText("Стоянка").performScrollTo().performClick()
        assertEquals("Стоянка", chosen?.text)
    }

    @Test fun crossHikeSearchAndDistanceOrder() = search("normal")

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowSearchAndTextScale() {
        RuntimeEnvironment.setFontScale(2f)
        search("large")
    }

    @Test fun partialArchiveCanRecoverWithoutLosingQuery() {
        var damaged = true
        compose.setContent { VabuTheme {
            SearchPastPlaces(past, current, 0, null, {
                if (it.hike == trip.hike) {
                    if (damaged) throw java.io.IOException()
                    listOf(point)
                } else listOf(point.copy(text = "Лес"))
            }) { fail() }
        } }
        compose.onNode(hasSetTextAction()).performTextInput("родник")
        compose.onNodeWithText("Часть походов недоступна").assertExists()
        damaged = false
        compose.onNodeWithText("Попробовать снова").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText(point.text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Часть походов недоступна").assertDoesNotExist()
        compose.onNodeWithText("Лес").assertDoesNotExist()
    }
}
