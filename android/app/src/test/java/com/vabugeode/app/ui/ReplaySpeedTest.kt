package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.HikeImprintTest
import com.vabugeode.app.data.summarize
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.ui.screens.HikeDetailsReview
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class ReplaySpeedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun speedBelongsToTheRecordedIntervalEvenAtDifferentCadences() {
        val seed = HikeImprintTest().walk(0).first()
        val start = seed.tsUtcMs
        val track = listOf(0 to 0, 60 to 80, 360 to 80, 420 to 160, 480 to 180, 540 to 260, 600 to 280)
            .map { (seconds, count) ->
                seed.copy(tsUtcMs = start + seconds * 1000L, steps = count, measurementGap = seconds == 480 || seconds == 600,
                    src = if (seconds in 1..479) PositionSource.NONE else PositionSource.GPS, speedKmh = 0.0)
            }
        val hike = summarize("sample", start / 1000, null, track, emptyList())
        compose.setContent {
            VabuTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    HikeDetailsReview(hike, track to emptyList(), .75, true, {}, {}, {}, {})
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("review-timeline").fetchSemanticsNodes().isNotEmpty() }
        val slider = compose.onNodeWithContentDescription("Время на треке").performScrollTo()
        val panel = hasAnyAncestor(hasTestTag("review-map-readings"))
        fun expect(seconds: Int, speed: String?) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(seconds / 600f) }
            if (speed == null) compose.onNode(panel and hasText("км/ч", substring = true)).assertDoesNotExist()
            else compose.onNode(panel and hasText("$speed км/ч")).assertExists()
        }
        expect(20, "3,6")
        expect(60, "0")
        expect(90, "0")
        expect(350, "0")
        expect(360, "3,6")
        expect(415, "3,6")
        expect(450, null)
        expect(481, "3,6")
        expect(590, null)
    }
}
