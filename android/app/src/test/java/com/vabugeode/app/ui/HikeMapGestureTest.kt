package com.vabugeode.app.ui

import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vabugeode.app.ui.screens.TrackMapTouchContainer
import com.vabugeode.app.ui.screens.reviewFrameUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HikeMapGestureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun frameContainsTheWholeLoopAndKeepsTheBottomOverlayClear() {
        val start = LatLng(60.2, 30.3)
        val loop = listOf(start, LatLng(60.3, 30.1), LatLng(60.1, 30.4), start)
        val bounds = LatLngBounds.Builder().include(LatLng(60.1, 30.1)).include(LatLng(60.3, 30.4)).build()
        assertEquals(CameraUpdateFactory.newLatLngBounds(bounds, 24, 24, 24, 104),
            reviewFrameUpdate(loop, inset = 24, bottom = 80))
    }

    @Test
    fun fullTrackKeepsPinsBetweenLegendAndReadings() {
        val points = listOf(LatLng(59.0, 29.5), LatLng(59.2, 29.6))
        val bounds = LatLngBounds.Builder().includes(points).build()
        val frame = com.vabugeode.app.ui.screens.reviewInsets(320,24,64,96)
        assertEquals(64, frame.top)
        assertEquals(96, frame.bottom)
        assertEquals(CameraUpdateFactory.newLatLngBounds(bounds, 24, 88, 24, 120),
            reviewFrameUpdate(points, 24, frame.bottom, frame.top))
        for (height in 49..640) for (top in listOf(0, 32, 120)) for (bottom in listOf(0, 64, 165, 240)) {
            val fit = com.vabugeode.app.ui.screens.reviewInsets(height,24,top,bottom)
            assertTrue(fit.top in 0..top && fit.bottom in 0..bottom)
            assertTrue(fit.top + fit.bottom + 48 < height)
        }
    }

    @Test
    fun stationaryTrackUsesOneCentreAndEmptyTrackLeavesCameraAlone() {
        val point = LatLng(60.2, 30.3)
        val single = reviewFrameUpdate(listOf(point), 24, 0)
        org.junit.Assert.assertNotNull(single)
        assertEquals(single, reviewFrameUpdate(listOf(point, point), 24, 0))
        org.junit.Assert.assertNull(reviewFrameUpdate(emptyList(), 24, 0))
    }

    @Test
    fun freshHikeOrDeviceGetsOneNewFrameEvenWhenTheViewIsReused() {
        val view = androidx.compose.runtime.mutableStateOf(View(compose.activity))
        val session = androidx.compose.runtime.mutableStateOf("north" to 123L, androidx.compose.runtime.neverEqualPolicy())
        var current: com.vabugeode.app.ui.screens.MapFrameState? = null
        var fits = 0
        compose.setContent {
            val camera = com.vabugeode.app.ui.screens.rememberMapFrame(view.value, session.value)
            androidx.compose.runtime.SideEffect { current = camera }
            androidx.compose.runtime.LaunchedEffect(camera) {
                if (!camera.fitted) {
                    fits++
                    camera.fitted = true
                }
            }
        }
        compose.runOnIdle {
            assertEquals(1, fits)
            current!!.following.value = true
            current!!.fittedRoute = true
        }
        val original = checkNotNull(current)
        repeat(5) {
            compose.runOnIdle { session.value = "north" to 123L }
            compose.runOnIdle {
                org.junit.Assert.assertSame(original, current)
                assertTrue(current!!.following.value && current!!.fittedRoute)
                assertEquals(1, fits)
            }
        }
        compose.runOnIdle { session.value = "south" to 123L }
        compose.runOnIdle {
            assertEquals(2, fits)
            assertTrue(!current!!.following.value && !current!!.fittedRoute)
            current!!.fittedRoute = true
        }
        compose.runOnIdle { session.value = "south" to 456L }
        compose.runOnIdle {
            assertEquals(3, fits)
            assertTrue(!current!!.fittedRoute)
        }
        compose.runOnIdle { view.value = View(compose.activity) }
        compose.runOnIdle { assertEquals(4, fits) }
    }

    @Test
    fun mapKeepsVerticalAndDiagonalDragsWhilePageScrollsOutsideIt() {
        val scroll = ScrollState(0)
        val mapActions = mutableListOf<Int>()
        compose.setContent {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                AndroidView(
                    factory = { context ->
                        val map = View(context).apply {
                            setOnTouchListener { _, event ->
                                mapActions += event.actionMasked
                                true
                            }
                        }
                        TrackMapTouchContainer(context, map)
                    },
                    modifier = Modifier.fillMaxWidth().height(180.dp).testTag("map"),
                )
                Spacer(Modifier.fillMaxWidth().height(1_200.dp).testTag("outside"))
            }
        }

        val map = compose.onNodeWithTag("map")
        map.performTouchInput { swipeUp() }
        map.performTouchInput {
            swipe(Offset(width * 0.25f, height * 0.85f), Offset(width * 0.75f, height * 0.15f))
        }
        compose.runOnIdle {
            assertEquals(2, mapActions.count { it == MotionEvent.ACTION_UP })
            assertTrue(MotionEvent.ACTION_MOVE in mapActions)
            assertTrue(MotionEvent.ACTION_CANCEL !in mapActions)
            assertEquals(0, scroll.value)
        }

        compose.onNodeWithTag("outside").performTouchInput { swipeUp() }
        compose.runOnIdle { assertTrue(scroll.value > 0) }
    }
}
