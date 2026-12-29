package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import android.view.View.MeasureSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.theme.Palette
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class LampFrameBudgetTest {
    private val clock = BroadcastFrameClock()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private val pulse = mutableStateOf(false)
    private val hidden = mutableStateOf(false)
    private lateinit var view: ComposeView
    private val loop = shadowOf(Looper.getMainLooper())

    private fun withLamp(scale: Float = 1f, body: () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val duration = object : MotionDurationScale { override val scaleFactor = scale }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock + duration)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val activity = controller.get()
        view = ComposeView(activity)
        view.setParentCompositionContext(recomposer)
        activity.setContentView(view)
        view.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Box(Modifier.clipToBounds()) {
                    Box(Modifier.offset { if (hidden.value) IntOffset(0, 2000.dp.roundToPx()) else IntOffset.Zero }) {
                        SignalLamp(Palette.Good, lit = true, pulsing = pulse.value, flickering = !pulse.value)
                    }
                }
            }
        }
        try {
            val spec = MeasureSpec.makeMeasureSpec(64, MeasureSpec.EXACTLY)
            view.measure(spec, spec)
            view.layout(0, 0, 64, 64)
            frames(12)
            body()
        } finally {
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }

    private fun frames(steps: Int, sample: ((Int) -> Unit)? = null): Int {
        var requests = 0
        repeat(steps) { i ->
            loop.idleFor(Duration.ofMillis(16))
            if (clock.hasAwaiters) {
                requests++
                clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                loop.idle()
            }
            sample?.invoke(i)
        }
        return requests
    }

    private fun lampHash(): Int {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val data = IntArray(48 * 48)
        bitmap.getPixels(data, 0, 48, 0, 0, 48, 48)
        bitmap.recycle()
        return data.contentHashCode()
    }

    @Test fun recordingStillFlickersTwiceButRestsBetweenBursts() = withLamp {
        val steady = lampHash()
        val changes = mutableListOf<Int>()
        val count = frames(460) { if (it % 4 == 0 && lampHash() != steady) changes += it * 16 }
        assertTrue("First burst missing $changes", changes.any { it in 1100..2200 })
        assertTrue("Second burst missing $changes", changes.any { it in 5100..5900 })
        assertFalse(changes.any { it in 2300..4900 })
        assertTrue("Requested $count frames out of 460", count in 45..100)
    }

    @Test fun noContinuousFrameRequestsInBackgroundAndPulseRestarts() = withLamp {
        pulse.value = true
        frames(24)
        assertTrue(frames(30) > 20)
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        frames(8)
        assertEquals(0, frames(60))
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        frames(8)
        assertTrue(frames(30) > 20)
    }

    @Test fun offscreenLampSuspendsAnimationAndRestartsWhenScrolledBack() = withLamp {
        pulse.value = true
        frames(15)
        assertTrue(frames(30) > 20)
        hidden.value = true
        frames(15)
        lampHash()
        frames(4)
        assertEquals(0, frames(60))
        hidden.value = false
        frames(15)
        lampHash()
        frames(4)
        assertTrue(frames(30) > 20)
    }

    @Test fun animationScaleZeroStopsSchedulingFrames() = withLamp(scale = 0f) {
        assertEquals(0, frames(180))
    }
}
