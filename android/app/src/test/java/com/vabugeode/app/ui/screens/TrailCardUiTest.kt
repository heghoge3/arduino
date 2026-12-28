package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.theme.VabuTheme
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
class TrailCardUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val view = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }


    private val route = HikeGoalPlan(HikeGoalKey("demo", 18), listOf(
        HikeGoal(1, 59.9100, 30.20, GoalIcon.CIRCLE, name = "Мост"),
        HikeGoal(2, 59.9145, 30.20, GoalIcon.CIRCLE, name = "Брод"),
        HikeGoal(3, 59.9145, 30.22, GoalIcon.CIRCLE, name = "Лагерь"),
    ))

    private fun open(reverse: Boolean = false) {
        compose.setContent { VabuTheme { GoalRoadbook(route, null, null) {} } }
        compose.mainClock.advanceTimeBy(500)
        if (reverse) compose.onNodeWithText("Обратно").performScrollTo().performClick()
        compose.onNodeWithText("По участкам").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun previewLegsWithoutTurnPrompts() {
        open()
        compose.onNodeWithText("Поворот", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Мост → Брод").assertIsDisplayed()
        capture("trail-leg")
        compose.onNodeWithContentDescription("Следующий участок").performClick()
        compose.onNodeWithText("Конец плана · Лагерь").assertIsDisplayed()
        compose.onNodeWithText("Направо").assertDoesNotExist()
        capture("trail-end")
        compose.onNodeWithContentDescription("Предыдущий участок").performClick()
        compose.onNodeWithContentDescription("Вернуться к отрезкам").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("От точки 1 до точки 3").assertIsDisplayed()
    }

    @Test fun reverseStartsAtCamp() {
        open(true)
        compose.onNodeWithText("Налево").assertDoesNotExist()
        compose.onNodeWithText("Лагерь → Брод").assertIsDisplayed()
        capture("trail-reverse")
        assertEquals(1, route.activeId)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun largeLeg() {
        RuntimeEnvironment.setFontScale(1.8f)
        open()
        compose.onNodeWithText("Мост → Брод").performScrollTo().assertIsDisplayed()
        capture("trail-large")
        compose.onNodeWithText("Дальше · Лагерь").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Следующий участок").performScrollTo().performClick()
        compose.onNodeWithText("Конец плана · Лагерь").performScrollTo().assertIsDisplayed()
    }

    private fun pairs() {
        compose.onNodeWithText("Пары шагов").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun walkByPairsAndRetainRateWhileLookingThroughLegs() {
        open()
        pairs()
        compose.onNodeWithText("325").assertIsDisplayed()
        compose.onNodeWithText("6 × 50 + 25").assertIsDisplayed()
        capture("pairs-65")
        compose.onNodeWithContentDescription("На одну пару больше").performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("330").assertIsDisplayed()
        compose.onNodeWithContentDescription("К участку").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Следующий участок").performClick()
        pairs()
        compose.onNodeWithText("66").performScrollTo().assertIsDisplayed()
        capture("pairs-next")
        assertEquals(1, route.activeId)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun pairsLargeAdjustAndReturn() {
        RuntimeEnvironment.setFontScale(1.8f)
        open()
        pairs()
        capture("pairs-large")
        compose.onNodeWithContentDescription("На одну пару меньше").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("64").assertIsDisplayed()
        compose.onNodeWithText("Пройдите 100 м", substring = true).performScrollTo().assertIsDisplayed()
        capture("pairs-detail")
        compose.onNodeWithContentDescription("К участку").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Мост → Брод").performScrollTo().assertIsDisplayed()
    }

    private fun openCounter() {
        pairs()
        compose.onNodeWithText("Считать по 50").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun tallyUndoLimitAndSeparateLegs() {
        open()
        openCounter()
        compose.onNodeWithText("Отменить 50").assertIsNotEnabled()
        repeat(3) { compose.onNodeWithText("Ещё 50 пар").performClick() }
        compose.onNodeWithText("Отмечено · 150 из 325").assertIsDisplayed()
        capture("pairs-progress")
        compose.onNodeWithText("Отменить 50").performClick()
        compose.onNodeWithText("Отмечено · 100 из 325").assertIsDisplayed()
        repeat(4) { compose.onNodeWithText("Ещё 50 пар").performClick() }
        compose.onNodeWithText("Ещё 50 пар").assertIsNotEnabled()
        compose.onNodeWithText("Остаток отсчитайте", substring = true).assertIsDisplayed()
        capture("pairs-last")
        fun changeLeg(action: String) {
            compose.onNodeWithContentDescription("К расчёту пар").performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithContentDescription("К участку").performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithContentDescription(action).performClick()
            openCounter()
        }
        changeLeg("Следующий участок")
        compose.onNodeWithText("Отмечено · 0 из", substring = true).assertIsDisplayed()
        changeLeg("Предыдущий участок")
        compose.onNodeWithText("Отмечено · 300 из 325").assertIsDisplayed()
        assertEquals(1, route.activeId)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun counterAtLargeFont() {
        RuntimeEnvironment.setFontScale(1.8f)
        open()
        openCounter()
        compose.onNodeWithText("Ещё 50 пар").performScrollTo().performClick()
        compose.onNodeWithText("Счёт · 50/325").performScrollTo().assertIsDisplayed()
        capture("pairs-progress-large")
        compose.onNodeWithText("Отменить 50").performScrollTo().performClick()
        compose.onNodeWithText("Счёт · 0/325").performScrollTo().assertIsDisplayed()
    }
}
