package com.vabugeode.app.ui

import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.HikeGoalKey
import com.vabugeode.app.data.HikeGoals
import com.vabugeode.app.data.HikeImprintTest
import com.vabugeode.app.data.summarize
import com.vabugeode.app.ui.screens.HikeDetailsReview
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class ReplayMarkCacheTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class CountReads(private val preferences: SharedPreferences) : SharedPreferences by preferences {
        var count = 0
        override fun getString(key: String?, defValue: String?): String? {
            if (key?.startsWith("pins/") == true) count++
            return preferences.getString(key, defValue)
        }
    }

    @Test fun liveReviewDoesNotParseEveryPinAgainWhenTheNextPointArrives() {
        val prefs = CountReads(compose.activity.getSharedPreferences("active-pins", 0))
        val goals = HikeGoals(prefs)
        val track = HikeImprintTest().walk(0)
        val key = HikeGoalKey("active", track.first().tsUtcMs / 1000)
        goals.select(key)
        repeat(24) { i -> goals.saveMark(key, 51.0, .03, "Точка $i", track.first().tsUtcMs) }
        prefs.count = 0
        val count = mutableStateOf(11)
        val device = mutableStateOf(key.device)
        val done = mutableStateOf(false)
        compose.setContent {
            val current = track.take(count.value)
            val hike = summarize(device.value, key.hike, null, current, emptyList())
            VabuTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    HikeDetailsReview(hike, current to emptyList(), .75, done.value, {}, {}, {}, {}, goals)
                }
            }
        }
        fun awaitLength(size: Int) {
            compose.waitUntil(10_000) {
                val sliders = compose.onAllNodesWithContentDescription("Время на треке").fetchSemanticsNodes()
                sliders.singleOrNull()?.config?.get(SemanticsProperties.StateDescription) == Fmt.time(track[size - 1].tsUtcMs)
            }
        }
        awaitLength(11)
        for (size in 12..31) {
            compose.runOnIdle { count.value = size }
            awaitLength(size)
        }
        println("Replay pins JSON reads on 21 frames of 24 marks: ${prefs.count}")
        assertEquals(0, prefs.count)
        compose.runOnIdle { done.value = true }
        compose.onNodeWithText("Метки похода · 25").assertExists()
        val mark = compose.runOnIdle { checkNotNull(goals.saveMark(key, 51.0, .03, "Ещё", track.first().tsUtcMs)) }
        compose.onNodeWithText("Метки похода · 26").assertExists()
        compose.runOnIdle { goals.deleteMark(key, mark, archive = true) }
        compose.onNodeWithText("Метки похода · 25").assertExists()
        compose.runOnIdle { device.value = "other" }
        awaitLength(31)
        compose.onNodeWithText("Метки похода · 1").assertExists()
        compose.runOnIdle { device.value = key.device }
        awaitLength(31)
        compose.onNodeWithText("Метки похода · 25").assertExists()
    }
}
