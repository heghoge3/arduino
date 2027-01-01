package com.vabugeode.app.ui.screens

import android.graphics.Matrix
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vabugeode.app.R
import com.vabugeode.app.ui.components.Logo
import com.vabugeode.app.ui.components.ModelFrame
import com.vabugeode.app.ui.components.modelCamera
import com.vabugeode.app.ui.components.pocketLogoSize
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.roundToInt

// B8b/J1 anchors in millimetres. Rotate the projected LCD with the mesh until the
// front is level. After that the same pixels can move freely in screen space.
private class Projection {
    private val rotation = FloatArray(16)
    private val transform = Matrix()
    private val values = FloatArray(9)
    private var origin = Offset.Zero
    var mm = 0f
        private set
    val front get() = rotation[10]
    val right get() = rotation[2]
    val lcd get() = point(0f, 25.75f, 19.5f)

    fun update(scope: DrawScope, frame: ModelFrame, fallback: Boolean) {
        origin = scope.center
        val scale = modelCamera(rotation, scope.size.width.roundToInt(), scope.size.height.roundToInt(), frame)
        mm = if (fallback) minOf(scope.size.width * .66f, scope.size.height * .396f) *
            (1f + .095f * frame.boot) / 74f else scale / 74f
    }

    fun point(x: Float, y: Float, z: Float): Offset {
        fun project(i: Int) = (x * rotation[i] + y * rotation[i+4] + z * rotation[i+8]) * mm
        return origin + Offset(project(0), -project(1))
    }

    fun plane(center: Offset, scale: Float = 1f): Matrix {
        values[0] = rotation[0] * scale
        values[1] = -rotation[4] * scale
        values[2] = center.x
        values[3] = -rotation[1] * scale
        values[4] = rotation[5] * scale
        values[5] = center.y
        values[8] = 1f
        transform.setValues(values)
        return transform
    }
}

@Composable
internal fun PairingDisplay(frame: ModelFrame, fallback: Boolean, step: PairingStep, animate: Boolean) {
    // One pass through the firmware menu or hold animation. No simulated
    // measurements and no assumption that we know the physical menu position.
    val progress = remember(step, animate) { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(progress) {
        if (!animate) return@LaunchedEffect
        val duration = when (step) {
            PairingStep.FIND -> 1800
            PairingStep.HOLD -> 1500
            else -> return@LaunchedEffect
        }
        progress.animateTo(1f, tween(duration, easing = LinearEasing))
    }
    val lcd = ImageBitmap.imageResource(R.drawable.polimer_lcd)
    val light = Color(0xFFDBF5FF)
    val tint = remember { ColorFilter.tint(light) }
    val projection = remember { Projection() }
    Canvas(Modifier.fillMaxSize().testTag("guide-lcd")) {
        projection.update(this, frame, fallback)
        val mm = projection.mm
        if (projection.front > .25f) drawIntoCanvas {
            val canvas = it.nativeCanvas
            canvas.save()
            // 44 x 22 mm active area inside the 49 x 25 mm lens.
            canvas.concat(projection.plane(projection.lcd, mm * 44f / 128f))
            canvas.translate(-64f, -32f)
            val row = if (step == PairingStep.FIND) {
                step.lcdRow + ((PairingStep.OPEN.lcdRow - step.lcdRow) * progress.value).roundToInt()
            } else step.lcdRow
            drawRect(Color(0x99315A70), Offset.Zero, Size(128f, 64f))
            drawImage(lcd, srcOffset = IntOffset(0, 64 * row), srcSize = IntSize(128, 64),
                dstSize = IntSize(128, 64), colorFilter = tint, filterQuality = FilterQuality.Low)
            if (step == PairingStep.HOLD) {
                // Same position and integer fill as panel::confirm in firmware 0.1.53.
                drawRect(light, Offset(4f, 42f), Size((120 * progress.value).toInt().toFloat(), 3f))
            }
            canvas.restore()
        }
        if (projection.right > .12f && step != PairingStep.WAIT) {
            val upper = step == PairingStep.MENU || step == PairingStep.OPEN
            val key = projection.point(39.62f, if (upper) 35.65f else 15.9f, 3.7f)
            val radius = 11f * mm
            drawCircle(Brush.radialGradient(listOf(Amber.copy(alpha = .8f), Color.Transparent), key, radius), radius, key)
            val ring = 6.7f * mm
            val stroke = Stroke(1.05f * mm)
            if (step == PairingStep.HOLD && animate) {
                drawCircle(Amber.copy(alpha = .28f), ring, key, style = stroke)
                drawArc(Amber, -90f, 360f * progress.value, false, key - Offset(ring, ring),
                    Size(ring * 2, ring * 2), style = stroke)
            } else drawCircle(Amber, ring, key, style = stroke)
            drawCircle(Color(0xFFFFEAD0), 1.65f * mm, key)
        }
    }
}

@Composable
internal fun Awakening(frame: ModelFrame, fallback: Boolean, time: Float) {
    val projection = remember { Projection() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var slot by remember { mutableStateOf(Rect.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
        .background(Palette.Bg.copy(alpha = smooth(.48f, .85f, time))).testTag("awakening")) {
        // Same start inset, row height and responsive wordmark as the home app bar.
        Box(Modifier.padding(start = 16.dp, top = 6.dp).height(48.dp)
            .graphicsLayer { alpha = smooth(.59f, .83f, time) }, contentAlignment = Alignment.CenterStart) {
            Logo(pocketLogoSize()) { modifier ->
                Box(modifier.onGloballyPositioned { slot = it.boundsInRoot() }.testTag("landing-o"))
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            projection.update(this, frame, fallback)
            if (time < .09f || slot.isEmpty || projection.front <= 0f) return@Canvas
            val flight = smooth(.51f, .93f, time)
            val start = projection.lcd
            val target = slot.center - origin
            val arc = 4f * flight * (1f - flight)
            val location = lerp(start, target, flight) + Offset(
                size.width * .055f * arc, -(start.y - target.y) * .17f * arc,
            )
            val opening = .085f + .915f * smooth(.105f, .245f, time) -
                .91f * (smooth(.296f, .333f, time) - smooth(.345f, .411f, time))
            val light = lerp(Palette.Geo, Amber, smooth(.22f, .45f, time))
            val step = androidx.compose.ui.util.lerp(projection.mm * 1.44f, slot.width / 14f, flight)
            drawIntoCanvas {
                val canvas = it.nativeCanvas
                canvas.save()
                canvas.concat(projection.plane(location))
                drawAwakeningEyes(step, opening, light.copy(alpha = smooth(.09f, .155f, time)))
                canvas.restore()
            }
        }
    }
}
