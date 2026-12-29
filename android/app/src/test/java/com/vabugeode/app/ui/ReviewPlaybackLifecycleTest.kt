package com.vabugeode.app.ui

import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.data.HikeImprintTest
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.data.HikeGoals
import com.vabugeode.app.data.HikeGoalKey
import com.vabugeode.app.ui.screens.HikeDetailsReview
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class ReviewPlaybackLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private fun state(next: Lifecycle.State) {
        compose.runOnUiThread { owner.lifecycle.currentState = next }
        ShadowLooper.idleMainLooper()
    }

    private fun open(store: HikeGoals? = null) {
        val track = HikeImprintTest().walk(1).mapIndexed { i, p -> p.copy(tsUtcMs = 1_750_075_200_000L + i * 60_000L) }
        val start = track.first().tsUtcMs
        val hike = HikeSummary("replay", start / 1000, null, start, track.last().tsUtcMs, 9.7, -9.0, 5.0, 0, 0, track.size)
        state(Lifecycle.State.RESUMED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                VabuTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        HikeDetailsReview(hike, track to emptyList(), .75, true, {}, {}, {}, {}, markStore = store)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("Время на треке").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Время на треке").performScrollTo()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Воспроизвести маршрут").performClick()
        compose.mainClock.advanceTimeBy(544)
        assertTrue(position() in 0.005f..0.03f)
    }

    private fun position() = compose.onNodeWithContentDescription("Время на треке")
        .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    @Test fun backgroundTimeNeverConsumesTheTrackAndReturningStartsAtTheSamePoint() {
        open()
        val before = position()
        state(Lifecycle.State.STARTED)
        compose.mainClock.advanceTimeBy(640)
        state(Lifecycle.State.CREATED)
        compose.mainClock.advanceTimeBy(960)
        assertEquals(before, position(), 0f)
        state(Lifecycle.State.RESUMED)
        compose.mainClock.advanceTimeBy(448)
        val delta = position() - before
        assertTrue("Unexpected 300x progress $delta", delta in 0.005f..0.02f)
    }

    @Test fun editsDuringStopAreReadOnceWhenReturning() {
        var reads = 0
        val prefs = compose.activity.getSharedPreferences("review-visibility", 0)
        val store = HikeGoals(object : SharedPreferences by prefs {
            override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? {
                if (key.startsWith("hidden/")) reads++
                return prefs.getStringSet(key, defValues)
            }
        })
        open(store)
        compose.onNodeWithContentDescription("Пауза воспроизведения").performClick()
        compose.mainClock.advanceTimeBy(180)
        assertTrue(reads > 0)
        state(Lifecycle.State.CREATED)
        compose.mainClock.advanceTimeBy(120)
        reads = 0
        repeat(8) {
            store.restoreMarks(HikeGoalKey("replay", 1_750_075_200L))
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
        }
        assertEquals(0, reads)
        state(Lifecycle.State.RESUMED)
        compose.mainClock.advanceTimeBy(180)
        assertEquals(1, reads)
    }

    @Test fun manualPauseSurvivesSeveralTripsToTheBackground() {
        open()
        compose.onNodeWithContentDescription("Пауза воспроизведения").performClick()
        compose.mainClock.advanceTimeBy(180)
        val paused = position()
        repeat(3) {
            state(Lifecycle.State.CREATED)
            compose.mainClock.advanceTimeBy(500)
            state(Lifecycle.State.RESUMED)
            compose.mainClock.advanceTimeBy(320)
        }
        assertEquals(paused, position(), 0f)
        compose.onNodeWithContentDescription("Воспроизвести маршрут").performClick()
        compose.mainClock.advanceTimeBy(320)
        assertTrue(position() > paused)
    }
}
