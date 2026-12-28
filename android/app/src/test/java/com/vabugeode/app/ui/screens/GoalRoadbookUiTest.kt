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
            HikeGoalsSheet(route, GoalIcon.CIRCLE, {}, {}, { _, _ -> }, { _, _ -> }, {},
                null, {}, {}, actions = GoalActions({}, null, { _, _ -> }, {}, { located = it }, null))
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

    @Test fun twoPointsNeedNoExtraMenuToPreviewEitherEnd() {
        show(route.copy(goals = route.goals.take(2)))
        compose.onNodeWithText("Между точками").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("1 → 2 · Родник").assertIsDisplayed().performClick()
        assertEquals(2, located?.id)
        compose.onNodeWithText("Обратно").performClick()
        compose.onNodeWithText("2 → 1 · Мост").assertIsDisplayed().performClick()
        assertEquals(1, located?.id)
        compose.onNodeWithText("По плану").performClick()
        compose.onNodeWithText("1 → 2 · Родник").assertIsDisplayed()
        assertEquals(1, route.activeId)
    }

    @Test fun onePointDoesNotOfferSegments() {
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
        compose.onNodeWithText("По прямой между", substring = true).performScrollTo().assertIsDisplayed()
        capture("goal-legs-large-bottom")
        compose.onNodeWithText("Обратно").performScrollTo().performClick()
        compose.onNodeWithText("2 → 1 · Мост").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, located?.id)
    }
}
