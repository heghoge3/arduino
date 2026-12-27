package com.vabugeode.app.ui.screens

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlin.math.PI

/** Only the decorative motion depends on identity. A rename, sync or reordering
 * doesn't change the phase or period of an existing hike. */
internal class ImprintRhythm(id: String) {
    private val seed = id.hashCode() * -1640531527
    private val offset = (seed ushr 16) / 65536.0
    private val periodMs = 29_000L + (seed and 0xffff) * 10_000L / 65_536

    fun angle(elapsedMs: Long) =
        ((offset + (elapsedMs % periodMs).toDouble() / periodMs) * (2 * PI)).toFloat()
}

@Composable
internal fun imprintMotionAllowed(): Boolean {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return state == Lifecycle.State.RESUMED && !powerSaving() && finishMotion()
}

/** One elapsed time for the archive and its detail screen, read only while drawing.
 * Stop advancing time during flings, behind sheets and when all the signs are clipped. */
@Stable
internal class ImprintClock {
    private var visible by mutableIntStateOf(0)
    private var elapsedMs by mutableLongStateOf(0)

    @Composable
    fun Tick(scroll: ScrollableState, covered: Boolean = false) {
        if (covered || visible == 0 || scroll.isScrollInProgress || !imprintMotionAllowed()) return
        LaunchedEffect(this) {
            var last = withFrameMillis { it }
            while (true) {
                // Slow waves need about 16 updates/s. Don't wake for every display refresh.
                delay(48)
                val now = withFrameMillis { it }
                elapsedMs += (now - last).coerceIn(0, 120)
                last = now
            }
        }
    }

    @Composable
    fun Miniature(id: String, art: ImprintArt?, modifier: Modifier) {
        val rhythm = remember(id) { ImprintRhythm(id) }
        var inView by remember { mutableStateOf(false) }
        if (inView && art != null) {
            DisposableEffect(this) {
                visible++
                onDispose { visible-- }
            }
        }
        ImprintPicture(art, modifier.onGloballyPositioned {
            inView = !it.boundsInWindow().isEmpty
        }.graphicsLayer(), miniaturePhase = { rhythm.angle(if (inView) elapsedMs else 0) })
    }
}
