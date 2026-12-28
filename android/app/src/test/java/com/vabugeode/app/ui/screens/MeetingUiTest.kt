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
class MeetingUiTest {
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


    private val route = HikeGoalPlan(HikeGoalKey("demo", 19), listOf(
        HikeGoal(1, 59.0, 30.0, GoalIcon.CIRCLE, name = "Стоянка"),
        HikeGoal(2, 59.0179864, 30.0, GoalIcon.CIRCLE, name = "Ручей"),
        HikeGoal(3, 59.0269796, 30.0, GoalIcon.CIRCLE, name = "Поляна"),
        HikeGoal(4, 59.0539593, 30.0, GoalIcon.CIRCLE, name = "Пристань"),
    ))
    private var shown: HikeGoal? = null

    private fun open() {
        compose.setContent { VabuTheme { GoalRoadbook(route, { shown = it }, null) {} } }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Встреча групп").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun waitMatchesBothVisibleMinuteReadings() {
        val stop = MeetingStop(route.goals[1], 2490.0, 4060.0, 2241, 3654)
        assertEquals("А ждёт · 24\u00a0мин", stop.displayedWait())
        assertEquals("Б ждёт · 24\u00a0мин", stop.copy(firstSeconds = 3654, secondSeconds = 2241).displayedWait())
        assertEquals("Почти одновременно", stop.copy(firstSeconds = 3640).displayedWait())
    }

    @Test fun chooseStopAndCompareWaitingWithoutChangingThePlan() {
        open()
        compose.onNodeWithText("Поляна").assertIsDisplayed()
        compose.onNodeWithText("До встречи · 45\u00a0мин").assertIsDisplayed()
        capture("meet-even")
        compose.onNodeWithContentDescription("Предыдущее место").performClick()
        compose.onNodeWithText("А ждёт · 30\u00a0мин").assertIsDisplayed()
        capture("meet-alternative")
        repeat(2) { compose.onNodeWithContentDescription("Медленнее · группа А").performScrollTo().performClick() }
        compose.onNodeWithContentDescription("Медленнее · группа А").assertIsNotEnabled()
        compose.onNodeWithText("Ручей").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Почти одновременно").assertIsDisplayed()
        capture("meet-slower")
        assertEquals(null, shown)
        compose.onNodeWithText("Место на карте").performScrollTo().performClick()
        assertEquals(2, shown?.id)
        assertEquals(1, route.activeId)
        compose.onNodeWithContentDescription("Вернуться к плану").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("От точки 1 до точки 4").performScrollTo().assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun largeMeeting() {
        RuntimeEnvironment.setFontScale(1.8f)
        open()
        capture("meet-large")
        compose.onNodeWithContentDescription("Быстрее · группа Б").performScrollTo().performClick()
        compose.onNodeWithText("5 км/ч").assertIsDisplayed()
        compose.onNodeWithText("Старт одновременно", substring = true).performScrollTo().assertIsDisplayed()
        capture("meet-detail")
        compose.onNodeWithContentDescription("Вернуться к плану").performScrollTo().performClick()
    }
}
