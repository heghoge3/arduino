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
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class GoalNearUiTest {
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


    @Test fun nearbyShowsOnlyTheSectorAndKeepsTheTwoFixArrivalRule() {
        RuntimeEnvironment.setFontScale(1.6f)
        val key = HikeGoalKey("phone", 20)
        val store = HikeGoals(RuntimeEnvironment.getApplication().getSharedPreferences("near-route", 0))
        store.select(key)
        store.add(key, 49.99988, 20.00015, GoalIcon.CIRCLE, "Родник")
        val plan = store.plan.value
        var here by androidx.compose.runtime.mutableStateOf(GoalFix(1_000, 50.0, 20.0))
        compose.setContent { VabuTheme {
            HikeGoalsSheet(plan, { _, _ -> }, { _, _ -> }, {}, null, {}, {}, fix = here)
        } }
        compose.onNodeWithText("Рядом · 17 м").performScrollTo().assertIsDisplayed()
        capture("goal-near-ordinary")
        compose.runOnIdle { here = here.copy(nearbyGuide = true) }
        compose.onNodeWithText("Рядом · 17\u00a0м\u00a0ЮВ").performScrollTo().assertIsDisplayed()
        capture("goal-near-good")
        store.accept(here)
        assertEquals(1, store.plan.value.activeId)
        store.accept(here.copy(timeMs = 2_000, lat = 50.00001))
        assertEquals(null, store.plan.value.activeId)
        compose.runOnIdle { here = here.copy(lat = 49.99988, lon = 20.00010) }
        compose.onNodeWithText("Рядом · 4 м").performScrollTo().assertIsDisplayed()
        capture("goal-near-arrived")
        compose.runOnIdle { here = here.copy(lat = 50.0005, lon = 20.0) }
        val text = checkNotNull(here.directionTo(plan.goals.single())).description()
        compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        capture("goal-near-far")
    }

    @Test fun bearingAndDistanceEachKeepTheirOwnUnitAtLineBreaks() {
        assertEquals("323\u00a0м · 180°\u00a0Ю", com.vabugeode.app.data.GoalDirection(323.0, 180).description())
        assertEquals("27,45\u00a0км · 270°\u00a0З", com.vabugeode.app.data.GoalDirection(27_450.0, 270).description())
    }
}
