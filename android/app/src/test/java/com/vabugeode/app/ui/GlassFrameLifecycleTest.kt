package com.vabugeode.app.ui

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View.MeasureSpec
import androidx.compose.ui.Modifier
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.ui.screens.Climate
import com.vabugeode.app.ui.screens.GlassLight
import com.vabugeode.app.ui.screens.Precipitation
import com.vabugeode.app.ui.screens.chamberGlass
import com.vabugeode.app.ui.screens.homeGlass
import com.vabugeode.app.ui.screens.rememberWipe
import com.vabugeode.app.ui.screens.WipeTrail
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlassFrameLifecycleTest {
    private val clock = BroadcastFrameClock()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private val loop = shadowOf(Looper.getMainLooper())

    private lateinit var trail: WipeTrail
    private lateinit var view: ComposeView

    private fun withGlass(rain: Boolean, wipe: Boolean = false, body: () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val activity = controller.get()
        activity.getSharedPreferences("home-glass", 0).edit().clear().commit()
        view = ComposeView(activity)
        view.setParentCompositionContext(recomposer)
        activity.setContentView(view)
        view.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                if (wipe) {
                    trail = requireNotNull(rememberWipe(true, true))
                    Box(Modifier.then(trail.input()))
                } else if (rain) Box(chamberGlass(Climate(14, GlassLight.DAY, humidity = 50, wind = 0, clouds = 0,
                    precipitation = Precipitation.RAIN, intensity = 95)))
                else Box(homeGlass(null, 0, -6.0, true, null, 50.0, null))
            }
        }
        try {
            val spec = MeasureSpec.makeMeasureSpec(240, MeasureSpec.EXACTLY)
            view.measure(spec, spec)
            view.layout(0, 0, 240, 240)
            repeat(10) {
                loop.idleFor(Duration.ofMillis(16))
                if (clock.hasAwaiters) clock.sendFrame(SystemClock.elapsedRealtimeNanos())
            }
            body()
        } finally {
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }

    // Keep the main looper awake while Compose's frame clock is suspended.
    private fun changes(count: Int, stepMs: Long, includeClock: Boolean = false): Int {
        var writes = 0
        val observer = Snapshot.registerApplyObserver { values, _ ->
            writes += values.count { if (includeClock) it is MutableLongState else it is MutableFloatState }
        }
        try {
            repeat(count) {
                loop.idleFor(Duration.ofMillis(stepMs))
                Snapshot.sendApplyNotifications()
            }
        } finally {
            observer.dispose()
        }
        return writes
    }

    @Test fun rainDoesNotKeepAdvancingWhenNoNewFrameIsDelivered() = withGlass(true) {
        assertTrue(changes(20, 50) >= 16)
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        assertEquals(0, changes(60, 50))
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        assertTrue(changes(20, 50) >= 16)
    }

    @Test fun frostPausesEvenDuringItsLongInitialFade() = withGlass(false) {
        assertTrue(changes(20, 50) >= 10)
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        assertEquals(0, changes(60, 50))
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        assertTrue(changes(20, 50) >= 10)
    }

    @Test fun noMinuteClockWithoutAForecast() = withGlass(false) {
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        assertEquals(0, changes(5, 60_000, includeClock = true))
    }

    @Test fun wipingSuspendsItsFadeAndExpiresWhenReturningAfterALongBreak() = withGlass(false, wipe = true) {
        val start = SystemClock.uptimeMillis()
        fun touch(action: Int, x: Float) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, 80f, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
            loop.idleFor(Duration.ofMillis(16))
            if (clock.hasAwaiters) clock.sendFrame(SystemClock.elapsedRealtimeNanos())
        }
        touch(MotionEvent.ACTION_DOWN, 30f)
        touch(MotionEvent.ACTION_MOVE, 120f)
        touch(MotionEvent.ACTION_MOVE, 190f)
        touch(MotionEvent.ACTION_UP, 195f)
        assertTrue(trail.visible)
        assertTrue(changes(10, 80, includeClock = true) >= 8)
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        assertEquals(0, changes(20, 1000, includeClock = true))
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        loop.idleFor(Duration.ofMillis(100))
        assertFalse(trail.visible)
    }
}
