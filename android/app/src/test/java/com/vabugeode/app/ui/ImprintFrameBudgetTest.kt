package com.vabugeode.app.ui

import android.os.Looper
import android.os.SystemClock
import android.view.View.MeasureSpec
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.data.HikeImprintTest
import com.vabugeode.app.ui.screens.ImprintArt
import com.vabugeode.app.ui.screens.ImprintPicture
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
class ImprintFrameBudgetTest {
    private val clock = BroadcastFrameClock()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private val hidden = mutableStateOf(false)
    private val moving = mutableStateOf(true)
    private val loop = shadowOf(Looper.getMainLooper())
    private lateinit var view: ComposeView

    private fun withPicture(body: () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val activity = controller.get()
        view = ComposeView(activity)
        view.setParentCompositionContext(recomposer)
        activity.setContentView(view)
        val fixture = HikeImprintTest()
        val art = ImprintArt(fixture.print(fixture.walk(1)))
        view.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Box(Modifier.clipToBounds()) {
                    Box(Modifier.offset { if (hidden.value) IntOffset(0, 2000.dp.roundToPx()) else IntOffset.Zero }) {
                        ImprintPicture(art, Modifier.size(120.dp), detail = true, moving = moving.value)
                    }
                }
            }
        }
        try {
            val spec = MeasureSpec.makeMeasureSpec(240, MeasureSpec.EXACTLY)
            view.measure(spec, spec)
            view.layout(0, 0, 240, 240)
            sample(16, 10)
            body()
        } finally {
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }

    private fun sample(step: Long, count: Int): Pair<Int, Int> {
        var requests = 0
        var updates = 0
        val observer = Snapshot.registerApplyObserver { values, _ ->
            updates += values.count { it is MutableFloatState }
        }
        try {
            repeat(count) {
                loop.idleFor(Duration.ofMillis(step))
                if (clock.hasAwaiters) {
                    requests++
                    clock.sendFrame(SystemClock.elapsedRealtimeNanos())
                    loop.idle()
                }
                Snapshot.sendApplyNotifications()
            }
        } finally {
            observer.dispose()
        }
        return requests to updates
    }

    @Test fun highRefreshRateDoesNotRequirePollingEveryFrame() = withPicture {
        val (requests, updates) = sample(8, 120)
        assertTrue("Unexpected animation rate $updates", updates in 29..31)
        assertTrue("Requested $requests frames out of 120", requests in 29..63)
    }

    @Test fun normalRefreshRatePreservesTheTurnAndManualStop() = withPicture {
        val (requests, updates) = sample(16, 120)
        assertTrue("Unexpected animation rate $updates", updates in 59..61)
        assertTrue("Requested $requests frames out of 120", requests in 59..63)
        moving.value = false
        sample(16, 10)
        assertEquals(0 to 0, sample(16, 60))
    }

    @Test fun closingTheActivityOrClippingTheDialStopsTheFrameClock() = withPicture {
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        sample(16, 8)
        assertEquals(0 to 0, sample(16, 30))
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        sample(16, 8)
        assertTrue(sample(16, 30).second >= 14)
        hidden.value = true
        sample(16, 8)
        val bitmap = android.graphics.Bitmap.createBitmap(240, 240, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            view.draw(android.graphics.Canvas(bitmap))
            sample(16, 8)
            assertEquals(0 to 0, sample(16, 30))
            hidden.value = false
            sample(16, 8)
            view.draw(android.graphics.Canvas(bitmap))
            sample(16, 8)
            assertTrue(sample(16, 30).second >= 14)
        } finally {
            bitmap.recycle()
        }
    }
}
