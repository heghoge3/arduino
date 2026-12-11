package com.vabugeode.app.ui.components

import android.app.ActivityManager
import android.os.Build
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.vabugeode.app.R
import kotlin.math.atan
import kotlin.math.tan
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun PolimerModel(
    modifier: Modifier = Modifier,
    reveal: () -> Float = { 1f },
    onConnect: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val guided = onConnect != null
    val initial = if (guided) PolimerOrbit(-65f, 12f) else PolimerOrbit()
    val scope = rememberCoroutineScope()
    var motion by remember { mutableStateOf<Job?>(null) }
    var yaw by rememberSaveable { mutableFloatStateOf(25f) }
    var pitch by rememberSaveable { mutableFloatStateOf(initial.pitch) }
    // Robolectric has no EGL surface. The same Compose gestures still drive the camera state.
    val usePreview = Build.FINGERPRINT == "robolectric"
    var unavailable by remember(context) {
        val graphics = context.getSystemService(ActivityManager::class.java)?.deviceConfigurationInfo
        mutableStateOf(!usePreview && (graphics?.reqGlEsVersion ?: 0) < 0x20000)
    }
    val useSurface = !usePreview && !unavailable
    val orbit = PolimerOrbit(yaw, pitch)
    fun setView(next: PolimerOrbit) {
        yaw = next.yaw
        pitch = next.pitch
    }
    fun settle(intro: Boolean = false) {
        motion?.cancel()
        if (!guided) return
        val from = PolimerOrbit(yaw, pitch)
        motion = scope.launch {
            val spec = if (intro) {
                tween<Float>(1700, 1150, FastOutSlowInEasing)
            } else {
                spring<Float>(dampingRatio = .84f, stiffness = 95f)
            }
            animate(0f, 1f, animationSpec = spec) { fraction, _ ->
                setView(PolimerOrbit(
                    from.yaw + (initial.yaw - from.yaw) * fraction,
                    from.pitch + (initial.pitch - from.pitch) * fraction,
                ))
            }
        }
    }
    LaunchedEffect(guided) { settle(intro = true) }
    fun accessibleTurn(degrees: Float): Boolean {
        motion?.cancel()
        setView(if (guided) initial.copy(yaw = initial.yaw + degrees) else orbit.turn(degrees, 0f))
        settle()
        return true
    }
    val tap = if (onConnect == null) Modifier else Modifier.clickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null,
        onClickLabel = "Начать поиск устройства", onClick = onConnect,
    )
    Box(
        modifier.testTag("polimer-model").then(tap).semantics {
            contentDescription = "3D-модель корпуса ПОЛИМЕРА"
            if (!unavailable) {
                stateDescription = orbit.viewName
                customActions = listOf(
                    CustomAccessibilityAction("Повернуть влево") { accessibleTurn(50f) },
                    CustomAccessibilityAction("Повернуть вправо") { accessibleTurn(-50f) },
                    CustomAccessibilityAction("Вернуть начальный ракурс") {
                        motion?.cancel()
                        setView(initial)
                        true
                    },
                )
            }
        },
    ) {
        if (useSurface) {
            val surface = remember(context) { PolimerSurface(context) { unavailable = true } }
            if (guided) {
                LaunchedEffect(surface, lifecycle) {
                    var phase = 0f
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        var last = android.os.SystemClock.elapsedRealtime()
                        while (true) {
                            val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (scale > 0f) {
                                phase = (phase + (now - last) * .0001f / scale) % 6.2831855f
                                surface.drift(phase)
                            }
                            last = now
                            delay(if (scale > 0f) 50L else 500L)
                        }
                    }
                }
            }
            DisposableEffect(surface, lifecycle) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> surface.onResume()
                        Lifecycle.Event.ON_PAUSE -> surface.onPause()
                        else -> Unit
                    }
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            AndroidView(factory = { surface }, modifier = Modifier.fillMaxSize(), update = { it.display(orbit, reveal(), guided) })
        } else {
            Image(
                painterResource(if (guided) R.drawable.polimer_switch_preview else R.drawable.polimer_v2_preview),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
            )
        }
        if (!unavailable) {
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                var drag = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        motion?.cancel()
                        // Invert the resistance curve so re-grabbing during return never jumps.
                        drag = Offset(unbend(yaw - initial.yaw, 105f), unbend(pitch - initial.pitch, 45f))
                    },
                    onDragCancel = { settle() },
                    onDragEnd = { settle() },
                ) { change, delta ->
                    change.consume()
                    val scale = 200f / minOf(size.width, size.height).coerceAtLeast(1)
                    if (guided) {
                        drag += Offset(delta.x, -delta.y) * scale
                        setView(PolimerOrbit(initial.yaw + bend(drag.x, 105f), initial.pitch + bend(drag.y, 45f)))
                    } else {
                        setView(PolimerOrbit(yaw, pitch).turn(delta.x * scale, -delta.y * scale))
                    }
                }
            })
        }
    }
}

// Unit slope near the switch, decreasing continuously towards the travel limits.
private fun bend(distance: Float, radius: Float) = radius * atan(distance / radius)
private fun unbend(angle: Float, radius: Float) = radius * tan(angle / radius)
