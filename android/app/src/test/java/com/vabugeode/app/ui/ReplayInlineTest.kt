package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
class ReplayInlineTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun leavingFullscreenRestoresItsLastFrameInBothDirections() {
        val track = HikeImprintTest().walk(1)
        val hike = summarize("sample", track.first().tsUtcMs / 1000, null, track, emptyList())
        compose.setContent {
            VabuTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    HikeDetailsReview(hike, track to emptyList(), .75, true, {}, {}, {}, {})
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("review-timeline").fetchSemanticsNodes().isNotEmpty() }
        val inline = compose.onNodeWithContentDescription("Время на треке").performScrollTo()
        inline.performSemanticsAction(SemanticsActions.SetProgress) { it(.1f) }
        val frames = (2..9).toList()
        for (order in listOf(frames, frames.reversed())) {
            compose.onNodeWithContentDescription("Развернуть карту").performScrollTo().performClick()
            val full = compose.onNode(hasAnyAncestor(isDialog()) and hasContentDescription("Время на треке"))
            for (step in order) {
                val time = step / 10f
                full.performSemanticsAction(SemanticsActions.SetProgress) { it(time) }
                assertEquals(time, full.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .0001f)
            }
            val label = full.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            compose.onNodeWithContentDescription("Закрыть карту").performClick()
            assertEquals(label, inline.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        }
    }
}
