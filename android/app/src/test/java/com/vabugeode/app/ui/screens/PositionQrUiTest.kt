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
class PositionQrUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val point = Mark(24, 0, MarkType.TEXT, "Родник", 60.1510643, 30.5262899)
    private val plan = HikeGoalPlan(HikeGoalKey("phone", 43))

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

    private fun open(menu: String) {
        compose.onNodeWithContentDescription(menu).performScrollTo().performClick()
        compose.onNodeWithText("Показать QR-код").performScrollTo().performClick()
        compose.onNodeWithContentDescription("QR-код координат").assertIsDisplayed()
        compose.onNodeWithText("60.1510643, 30.5262899").assertIsDisplayed()
    }

    @Test fun shareCoordinatesDoesNotSelectTheMarkAndReplacementClosesTheCode() {
        val mark = mutableStateOf(point)
        compose.setContent { VabuTheme {
            HikeGoalsSheet(plan, { _, _ -> fail() }, { _, _ -> fail() }, { fail() }, null, {}, {}, browse = true,
                picker = MarkSelection(listOf(mark.value), emptyList(), { fail() }, { fail() }, { fail() }, { fail() }))
        } }
        open("Действия с меткой Родник")
        capture("point-qr")
        compose.runOnIdle { mark.value = point.copy(lon = null, lat = null) }
        compose.onNodeWithContentDescription("QR-код координат").assertDoesNotExist()
        compose.onNodeWithContentDescription("Действия с меткой Родник").performClick()
        compose.onNodeWithText("Показать QR-код").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aGoalCanBeShownAtDoubleScaleAndClosedWithoutChangingThePlan() {
        RuntimeEnvironment.setFontScale(2f)
        val goal = HikeGoal(7, point.lat!!, point.lon!!, GoalIcon.CIRCLE, name = "Родник")
        compose.setContent { VabuTheme {
            HikeGoalsSheet(plan.copy(goals = listOf(goal)), { _, _ -> fail() }, { _, _ -> fail() }, { fail() }, null, {}, {})
        } }
        open("Действия с точкой 1")
        capture("point-qr-large")
        compose.onNodeWithContentDescription("Закрыть QR-код").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("QR-код координат").assertDoesNotExist()
        compose.onNodeWithText("Родник").performScrollTo().assertIsDisplayed()
    }
}
