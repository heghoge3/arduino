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
class ReplayReadingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun tappingTheEmptyPartOfATemperatureChartDoesNotOpenTheMapAtAnotherTime() {
        val path = HikeImprintTest().walk(0)
        val track = listOf(path[0], path[1], path[5].copy(measurementGap = true), path[6], path[10])
        val start = track.first().tsUtcMs
        val hike = summarize("sample", start / 1000, null, track, emptyList())
        compose.setContent {
            VabuTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    HikeDetailsReview(hike, track to emptyList(), .75, true, {}, {}, {}, {})
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("hike-measurement-detail").fetchSemanticsNodes().isNotEmpty() }
        val chart = compose.onNode(hasContentDescription("График") and hasAnyAncestor(hasTestTag("hike-measurement-detail")))
        chart.performScrollTo().assertIsDisplayed()
        chart.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .40f, height * .45f)) }
        compose.onNodeWithContentDescription("Закрыть карту").assertDoesNotExist()
        chart.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .83f, height * .45f)) }
        compose.onNodeWithContentDescription("Закрыть карту").assertIsDisplayed().performClick()
    }

    @Test fun restartAndMissingReadingLeaveTheMapEmptyButGpsLossAloneDoesNot() {
        val track = HikeImprintTest().walk(0).take(11).mapIndexed { i, point ->
            point.copy(measurementGap = i == 3, breakBefore = i == 6,
                src = when (i) {
                    6 -> PositionSource.PAUSE
                    8 -> PositionSource.NONE
                    else -> point.src
                },
                tempRaw = if (i == 9 || i == 0) Double.NaN else point.tempRaw)
        }
        val start = track.first().tsUtcMs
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
        fun temperature(fraction: Float, present: Boolean) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(fraction) }
            val temperature = compose.onNode(panel and hasText("°C", substring = true))
            if (present) temperature.assertExists() else temperature.assertDoesNotExist()
        }
        temperature(.2f, true)
        temperature(.25f, false)
        temperature(.3f, true)
        temperature(.55f, false)
        temperature(.6f, true)
        temperature(.8f, true)
        temperature(.9f, false)
        temperature(.05f, false)
    }
}
