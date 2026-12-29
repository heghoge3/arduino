package com.vabugeode.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal fun Modifier.recessedDisplay() = drawWithCache {
    val bow = 3.dp.toPx()
    fun curvedGlass(inset: Float): Path {
        val left = inset
        val top = inset
        val right = size.width - inset
        val bottom = size.height - inset
        val corner = minOf(19.dp.toPx(), (right - left) / 4, (bottom - top) / 4)
        val centerX = size.width / 2
        val centerY = size.height / 2
        return Path().apply {
            moveTo(left + corner, top + bow)
            quadraticTo(centerX, top - bow, right - corner, top + bow)
            quadraticTo(right - bow, top + bow, right - bow, top + corner)
            quadraticTo(right + bow, centerY, right - bow, bottom - corner)
            quadraticTo(right - bow, bottom - bow, right - corner, bottom - bow)
            quadraticTo(centerX, bottom + bow, left + corner, bottom - bow)
            quadraticTo(left + bow, bottom - bow, left + bow, bottom - corner)
            quadraticTo(left - bow, centerY, left + bow, top + corner)
            quadraticTo(left + bow, top + bow, left + corner, top + bow)
            close()
        }
    }
    val casing = curvedGlass(0.8.dp.toPx())
    val screen = curvedGlass(3.1.dp.toPx())
    val rim = Brush.verticalGradient(
        0f to Palette.Geo.copy(alpha = 0.74f),
        0.20f to Palette.Geo.copy(alpha = 0.25f),
        0.79f to Palette.Geo.copy(alpha = 0.20f),
        1f to Palette.Geo.copy(alpha = 0.72f),
    )
    val glass = Brush.radialGradient(
        0f to lerp(Palette.SurfaceHigh, Palette.Geo, 0.08f),
        0.68f to lerp(Palette.Bg, Palette.Geo, 0.06f),
        1f to Palette.Bg,
        center = Offset(size.width / 2f, size.height * 0.46f), radius = size.maxDimension * 0.66f,
    )
    val reflection = Brush.verticalGradient(
        0f to Palette.Geo.copy(alpha = 0.25f),
        0.13f to Color.Transparent,
        0.86f to Color.Transparent,
        1f to Palette.Geo.copy(alpha = 0.20f),
    )
    onDrawBehind {
        drawPath(casing, glass)
        drawPath(casing, reflection)
        drawPath(casing, Palette.Geo.copy(alpha = 0.13f), style = Stroke(3.5.dp.toPx()))
        drawPath(casing, rim, style = Stroke(1.dp.toPx()))
        drawPath(screen, rim, alpha = 0.60f, style = Stroke(0.7.dp.toPx()))
    }
}

internal fun Modifier.readingPanelSurface(accent: Color = Palette.Geo): Modifier {
    val shape = RoundedCornerShape(7.dp)
    return background(
        Brush.verticalGradient(listOf(lerp(Palette.Surface, accent, 0.046f), Palette.Bg)), shape,
    ).border(1.dp, lerp(Palette.Outline, accent, 0.18f), shape)
}

/** При нажатии движется поверхность клавиши, область касания остаётся на месте. */
@Composable
internal fun ConsoleKey(
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val depth by animateFloatAsState(
        if (pressed) 1f else 0f,
        animationSpec = tween(if (pressed) 70 else 130),
        label = "key depth",
    )
    val input = if (selected == null) {
        Modifier.clickable(interaction, null, enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected, interaction, null, enabled = enabled, role = Role.Tab, onClick = onClick)
    }
    Box(
        modifier.heightIn(min = 48.dp).then(input).drawWithCache {
            val edge = 1.dp.toPx()
            val corner = CornerRadius(2.dp.toPx())
            val raised = Brush.verticalGradient(listOf(lerp(Palette.SurfaceHigh, color, 0.10f), Palette.Surface))
            val recessed = Brush.verticalGradient(listOf(lerp(Palette.Bg, color, 0.10f), lerp(Palette.SurfaceHigh, color, 0.22f)))
            onDrawBehind {
                val down = depth
                if (selected == null) {
                    drawRoundRect(raised, cornerRadius = corner)
                    drawRoundRect(recessed, cornerRadius = corner, alpha = down)
                    val bottom = size.height - edge
                    drawLine(lerp(color.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.45f), down), Offset(edge, edge), Offset(size.width - edge, edge), edge)
                    drawLine(lerp(Color.Black.copy(alpha = 0.7f), color.copy(alpha = 0.54f), down), Offset(edge, bottom), Offset(size.width - edge, bottom), 2 * edge)
                } else {
                    drawRoundRect(lerp(Palette.Surface, color, 0.10f), cornerRadius = corner, alpha = if (selected) 1f else down)
                    if (selected) {
                        val halfMark = 6.dp.toPx()
                        val x = size.width / 2
                        drawLine(color.copy(alpha = 0.75f), Offset(x - halfMark, edge), Offset(x + halfMark, edge), edge)
                    }
                }
                if (focused) {
                    val outline = Size((size.width - edge).coerceAtLeast(0f), (size.height - edge).coerceAtLeast(0f))
                    drawRoundRect(color.copy(alpha = 0.86f), Offset(edge / 2, edge / 2), outline, corner, style = Stroke(edge))
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer { translationY = 1.dp.toPx() * depth }) { content() }
    }
}

@Composable
internal fun ConnectionIndicator(
    text: String, lampColor: Color?, modifier: Modifier = Modifier, status: String? = null,
    transferring: Boolean = false,
) {
    Row(
        modifier.padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (transferring) {
            CircularProgressIndicator(Modifier.size(13.dp), color = lampColor ?: Palette.Geo, strokeWidth = 2.dp)
        } else SignalLamp(lampColor ?: Palette.TextDim, lit = lampColor != null)
        Column(horizontalAlignment = Alignment.End) {
            HeaderLabel(text.uppercase(), MaterialTheme.typography.labelMedium,
                if (lampColor == null) Palette.TextDim else Palette.Text)
            if (status != null) {
                HeaderLabel(status, MaterialTheme.typography.labelSmall, Palette.TextDim)
            }
        }
    }
}

// Re-measure the fitted size as Android can round each glyph or scale sp non-linearly.
@Composable
internal fun fittedLabel(value: String, style: TextStyle, availablePx: Int): TextStyle {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(measurer, value, style, availablePx, density) {
        val base = style.copy(letterSpacing = 0.sp)
        var size = base.fontSize
        val limit = (availablePx - 2).coerceAtLeast(1)
        repeat(5) {
            val width = measurer.measure(value, base.copy(fontSize = size), maxLines = 1, softWrap = false)
                .multiParagraph.maxIntrinsicWidth
            if (width <= limit) return@remember base.copy(fontSize = size, lineHeight = size * 1.25f)
            size = with(density) { (size.toPx() * limit / width * .95f).coerceAtLeast(1f).toSp() }
        }
        base.copy(fontSize = size, lineHeight = size * 1.25f)
    }
}

@Composable
internal fun HeaderLabel(value: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        Text(value, style = fittedLabel(value, style, constraints.maxWidth), color = color, maxLines = 1, softWrap = false)
    }
}

// Keep the original brightness curve, but ask for frames only during the
// two bursts. The recording lamp is steady for 6.29 s of each 7.4 s cycle.
private val lampCurve = TargetBasedAnimation(
    animationSpec = keyframes {
        durationMillis = 7_400
        1f at 1_400
        0.83f at 1_540
        1f at 1_730
        0.91f at 1_950
        1f at 2_080
        1f at 5_400
        0.86f at 5_570
        1f at 5_830
    },
    typeConverter = Float.VectorConverter,
    initialValue = 1f,
    targetValue = 1f,
)

@Composable
private fun recordingFlicker(): FloatState {
    val light = remember { mutableFloatStateOf(1f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        val duration = coroutineContext[MotionDurationScale]
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var elapsed = 0L
            var last = withFrameNanos { it }
            while (true) {
                val scale = duration?.scaleFactor ?: 1f
                if (scale <= 0f) {
                    light.floatValue = 1f
                    snapshotFlow { duration?.scaleFactor ?: 1f }.first { it > 0f }
                    last = withFrameNanos { it }
                    elapsed = 0L
                    continue
                }
                val wait = when (val ms = elapsed / 1_000_000L) {
                    in 0L until 1_400L -> 1_400L - ms
                    in 2_080L until 5_400L -> 5_400L - ms
                    in 5_830L until 7_400L -> 7_400L - ms + 1_400L
                    else -> 0L
                }
                if (wait > 0L) delay((wait * scale).toLong())
                val now = withFrameNanos { it }
                elapsed = (elapsed + ((now - last) / scale.toDouble()).toLong()) % lampCurve.durationNanos
                last = now
                light.floatValue = lampCurve.getValueFromNanos(elapsed)
            }
        }
    }
    return light
}

@Composable
internal fun SignalLamp(
    color: Color,
    lit: Boolean,
    pulsing: Boolean = false,
    flashOnLight: Boolean = false,
    flickering: Boolean = false,
) {
    val brightness = animateFloatAsState(
        targetValue = when {
            pulsing && flashOnLight -> 0.76f
            lit -> 1f
            else -> 0.22f
        },
        animationSpec = if (lit && !pulsing && flashOnLight) keyframes {
            durationMillis = 360
            1.28f at 110
        } else tween(200),
        label = "lamp brightness",
    )
    val dynamic = pulsing || (flickering && lit)
    var visible by remember { mutableStateOf(true) }
    val active = dynamic && visible &&
        LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val pulse = if (pulsing && active) {
        rememberInfiniteTransition(label = "lamp pulse").animateFloat(
            0.55f, 1f,
            infiniteRepeatable(tween(950), RepeatMode.Reverse),
            label = "lamp pulse",
        )
    } else null
    val flicker = if (active && flickering && lit) recordingFlicker() else null
    val size = Modifier.size(16.dp)
    Canvas(if (dynamic) size.onGloballyPositioned { visible = !it.boundsInWindow().isEmpty } else size) {
        val intensity = brightness.value * (pulse?.value ?: 1f) * (flicker?.floatValue ?: 1f)
        val halo = 8.dp.toPx()
        val lens = 4.dp.toPx()
        val reflection = center - Offset(0.65.dp.toPx(), 0.75.dp.toPx())
        drawCircle(
            Brush.radialGradient(
                0f to color.copy(alpha = 0.42f * intensity),
                0.5f to color.copy(alpha = 0.23f * intensity),
                1f to Color.Transparent,
                center = center, radius = halo,
            ),
            radius = halo,
        )
        drawCircle(Palette.SurfaceHigh, radius = 5.dp.toPx())
        drawCircle(
            Brush.radialGradient(
                listOf(
                    lerp(Palette.SurfaceHigh, lerp(color, Color.White, 0.58f), intensity.coerceAtMost(1f)),
                    lerp(Palette.Surface, color, intensity * 0.70f),
                ),
                center = reflection, radius = lens * 1.25f,
            ),
            radius = lens,
        )
    }
}
