package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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

    private fun show(route: HikeGoalPlan = this.route) {
        compose.setContent { VabuTheme {
            HikeGoalsSheet(route, { _, _ -> }, { _, _ -> }, {},
                null, {}, {}, actions = GoalActions(null, { _, _ -> }, {}, { located = it }, null))
        } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun onlyDistancesRemainBetweenNeighboursEvenWithoutLiveGps() {
        show()
        compose.onNodeWithText("Между точками").assertDoesNotExist()
        compose.onNodeWithTag("leg-1-2").assertIsDisplayed()
        compose.onNodeWithTag("leg-2-3").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("leg-1-3").assertDoesNotExist()
        capture("goal-legs")
    }

    @Test fun canChangeSymbolAfterMovingAPoint() {
        var order by androidx.compose.runtime.mutableStateOf(route)
        compose.setContent { VabuTheme {
            HikeGoalsSheet(order,
                { id, _ -> order = order.copy(goals = order.goals.sortedByDescending { it.id == id }) },
                { id, icon -> order = order.copy(goals = order.goals.map { if (it.id == id) it.copy(icon = icon) else it }) },
                {}, null, {}, {})
        } }
        compose.onNodeWithContentDescription("Поднять точку 2").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        assertEquals(2, order.goals.first().id)
        compose.onNodeWithContentDescription("Значок точки 2").performClick()
        compose.mainClock.advanceTimeBy(600)
        capture("after-reorder")
        compose.onNodeWithText("Круг").performClick()
        assertEquals(GoalIcon.CIRCLE, order.goals.first().icon)
    }

    @Test fun aSinglePointHasNoDistanceRow() {
        show(route.copy(goals = route.goals.take(1)))
        compose.onNodeWithTag("leg-1-2").assertDoesNotExist()
        compose.onNodeWithText("Между точками").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aShortLegFitsTheNarrowScreen() {
        show(route.copy(goals = listOf(route.goals[0], route.goals[1].copy(lat = 59.911, lon = 30.20))))
        compose.onNodeWithText("111 м").performScrollTo().assertIsDisplayed()
        capture("goal-legs-large")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aRecoveredFirstPointCanBeExplicitlySelected() {
        show(route.copy(recovered = true, goals = route.goals.take(1)))
        capture("goal-review-needed")
        compose.onNodeWithContentDescription("Действия с точкой 1").performScrollTo().performClick()
        compose.onNodeWithText("Сделать следующей").assertIsDisplayed()
    }
}
