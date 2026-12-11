package com.vabugeode.app.ui.components

import android.app.ActivityManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.R
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun PolimerModel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val initial = PolimerOrbit()
    var yaw by rememberSaveable { mutableFloatStateOf(initial.yaw) }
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
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().weight(1f).testTag("polimer-model").semantics {
                contentDescription = "3D-модель корпуса ПОЛИМЕРА"
                if (!unavailable) {
                    stateDescription = orbit.viewName
                    customActions = listOf(
                        CustomAccessibilityAction("Повернуть влево") { setView(orbit.turn(50f, 0f)); true },
                        CustomAccessibilityAction("Повернуть вправо") { setView(orbit.turn(-50f, 0f)); true },
                        CustomAccessibilityAction("Вернуть начальный ракурс") { setView(initial); true },
                    )
                }
            },
        ) {
            if (useSurface) {
                val surface = remember(context) { PolimerSurface(context) { unavailable = true } }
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
                AndroidView(factory = { surface }, modifier = Modifier.fillMaxSize(), update = { it.display(orbit) })
            } else {
                Image(
                    painterResource(R.drawable.polimer_v2_preview), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                )
            }
            if (!unavailable) {
                Box(Modifier.matchParentSize().pointerInput(Unit) {
                    detectDragGestures { change, delta ->
                        change.consume()
                        val scale = 200f / minOf(size.width, size.height).coerceAtLeast(1)
                        setView(PolimerOrbit(yaw, pitch).turn(delta.x * scale, -delta.y * scale))
                    }
                })
                if (orbit != initial) {
                    IconButton(onClick = { setView(initial) }, modifier = Modifier.align(Alignment.BottomEnd)) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Вернуть начальный ракурс", tint = Palette.TextDim)
                    }
                }
            }
        }
        if (!unavailable) {
            Text(
                "Проведите по модели, чтобы повернуть",
                color = Palette.TextDim, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
            )
        }
    }
}
