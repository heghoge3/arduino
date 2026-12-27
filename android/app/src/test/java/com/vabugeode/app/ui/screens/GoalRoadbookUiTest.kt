package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.theme.Palette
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
class GoalRoadbookUiTest {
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


    private var located: HikeGoal? = null
    private val route = HikeGoalPlan(HikeGoalKey("demo", 18), listOf(
        HikeGoal(1, 59.91, 30.20, GoalIcon.CIRCLE, name = "Мост"),
        HikeGoal(2, 59.92, 30.24, GoalIcon.DIAMOND, name = "Родник"),
        HikeGoal(3, 59.93, 30.31, GoalIcon.CIRCLE, name = "Лагерь"),
    ))

    private val position = androidx.compose.runtime.mutableStateOf<GoalFix?>(null)
    private fun show(route: HikeGoalPlan = this.route) {
        compose.setContent { VabuTheme {
            HikeGoalsSheet(route, GoalIcon.CIRCLE, {}, {}, { _, _ -> }, { _, _ -> }, {},
                null, {}, {}, fix = position.value, actions = GoalActions({}, null, { _, _ -> }, {}, { located = it }, null))
        } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun previewAndReverseLeaveTheHikeUntouched() {
        show()
        compose.onNodeWithText("Между точками").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("От точки 1 до точки 3").assertIsDisplayed()
        compose.onNodeWithText("Обратно").performClick()
        compose.onNodeWithText("От точки 3 до точки 1").assertIsDisplayed()
        compose.onNodeWithText("3 → 2 · Родник").performScrollTo().performClick()
        assertEquals(2, located?.id)
        assertEquals(1, route.activeId)
        compose.onNodeWithContentDescription("К списку точек").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Точка 1 · активная").assertIsDisplayed()
    }

    private fun openCheck() {
        position.value = GoalFix(100L, 59.916, 30.22)
        show()
        compose.onNodeWithText("Между точками").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Сверить с GPS").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
    }

    @Test fun liveOffsetNextLegAndDisconnect() {
        openCheck()
        compose.onNodeWithText("Слева от линии").assertIsDisplayed()
        compose.onNodeWithText("Отрезок 1 → 2").assertIsDisplayed()
        capture("leg-check")
        compose.onNodeWithContentDescription("Следующий отрезок").performClick()
        compose.onNodeWithText("До начала отрезка").assertIsDisplayed()
        compose.onNodeWithText("Отрезок 2 → 3").assertIsDisplayed()
        capture("leg-before")
        compose.runOnIdle { position.value = null }
        compose.onNodeWithText("До начала отрезка").assertDoesNotExist()
        compose.onNodeWithText("Нужны запись", substring = true).assertIsDisplayed()
        capture("leg-offline")
        compose.runOnIdle { position.value = GoalFix(200L, 59.94, 30.32) }
        compose.onNodeWithText("За концом отрезка").assertIsDisplayed()
        compose.onNodeWithContentDescription("К отрезкам").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("От точки 1 до точки 3").assertIsDisplayed()
        assertEquals(1, route.activeId)
        assertEquals(null, located)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun largeCheckReachesBottom() {
        RuntimeEnvironment.setFontScale(1.8f)
        openCheck()
        compose.onNodeWithText("Сверка с GPS").assertIsDisplayed()
        capture("leg-check-large")
        compose.onNodeWithText("Сторона указана", substring = true).performScrollTo().assertIsDisplayed()
        capture("leg-check-detail")
        compose.onNodeWithContentDescription("Следующий отрезок").performScrollTo().performClick()
        compose.onNodeWithText("2 → 3").assertIsDisplayed()
    }

    private fun openSight() {
        openCheck()
        compose.runOnIdle { position.value = GoalFix(201L, 59.925, 30.205) }
        compose.onNodeWithText("По ориентиру").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
    }

    @Test fun sightCanBeSwappedAndNeverSurvivesStaleGps() {
        openSight()
        compose.onNodeWithText("Левее").assertIsDisplayed()
        capture("leg-sight")
        compose.onNodeWithText("Поменять местами").performScrollTo().performClick()
        compose.onNodeWithText("Правее").assertIsDisplayed()
        capture("leg-swapped")
        compose.runOnIdle { position.value = GoalFix(202L, 59.91, 30.20) }
        compose.onNodeWithText("Правее").assertDoesNotExist()
        compose.onNodeWithText("хотя бы 100 м", substring = true).assertIsDisplayed()
        compose.runOnIdle { position.value = null }
        compose.onNodeWithText("Направление недоступно", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("К сверке с GPS").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Отрезок 1 → 2").assertIsDisplayed()
        assertEquals(1, route.activeId)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun sightOnSmallScreen() {
        RuntimeEnvironment.setFontScale(1.8f)
        openSight()
        compose.onNodeWithText("По ориентиру").assertIsDisplayed()
        capture("leg-sight-large")
        compose.onNodeWithText("Поменять местами").performScrollTo().performClick()
        compose.onNodeWithText("Правее").assertIsDisplayed()
        capture("leg-sight-swap-large")
        compose.onNodeWithText("Схема не вращается", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun noFabricatedLegFromGps() {
        show(route.copy(goals = route.goals.take(1)))
        compose.onNodeWithText("Между точками").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowWithLargeFont() {
        RuntimeEnvironment.setFontScale(1.8f)
        show()
        compose.onNodeWithText("Между точками").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("От точки 1 до точки 3").assertExists()
        compose.onNodeWithContentDescription("К списку точек").performScrollTo().assertIsDisplayed()
        capture("goal-legs-large")
        compose.onNodeWithText("Обратно").performScrollTo().performClick()
        compose.onNodeWithText("2 → 1 · Мост").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, located?.id)
    }
}
