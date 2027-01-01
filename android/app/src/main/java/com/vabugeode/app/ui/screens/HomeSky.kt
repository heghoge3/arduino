package com.vabugeode.app.ui.screens

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Kind
import com.vabugeode.app.data.switchValue
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.sin

/** Progress is a fraction of actual day or night, never a guess at the Moon's position. */
internal data class HomeSkyInterval(val start: Long, val end: Long, val now: Long, val day: Boolean) {
    val progress: Float get() = (now - start).toFloat() / (end - start)
}

internal fun homeSkyInterval(sun: SunSchedule?, now: Long): HomeSkyInterval? {
    fun isEdge(e: SunSchedule.Event) = e.kind == Kind.SUNRISE || e.kind == Kind.SUNSET
    val events = sun?.events ?: return null
    val index = events.binarySearchBy(now) { it.timeMs }
    val start = if (index >= 0) index + 1 else -index - 1
    val before = events.subList(0, start).lastOrNull(::isEdge) ?: return null
    val after = events.subList(start, events.size).firstOrNull(::isEdge) ?: return null
    // Do not connect separate days across a missing or polar transition.
    if (before.kind == after.kind || (after.timeMs - before.timeMs) !in 1L..86_400_000L) return null
    return HomeSkyInterval(before.timeMs, after.timeMs, now, before.kind == Kind.SUNRISE)
}

@Composable
internal fun HomeSolarArc(interval: HomeSkyInterval, onOpen: () -> Unit) {
    var whole by rememberSaveable { mutableStateOf(false) }
    val day = interval.day
    val title = when {
        whole -> if (day) "Световой день" else "Длина ночи"
        else -> if (day) "До заката" else "До восхода"
    }
    val value = Fmt.activityDuration(interval.end - if (whole) interval.start else interval.now)
    val color = if (day) Palette.Sunrise else Palette.Geo
    val arc: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier.heightIn(min = 48.dp).testTag("home-sun")
                .frameAction(color, if (whole) "Показать оставшееся время" else "Показать полную длительность") { whole = !whole },
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(Modifier.fillMaxWidth().height(29.dp)) {
                val pad = 8.dp.toPx()
                val width = (size.width - 2 * pad).coerceAtLeast(1f)
                fun position(f: Float) = Offset(
                    pad + f * width,
                    size.height - 6.dp.toPx() - 15.dp.toPx() * sin(f * PI).toFloat(),
                )
                val baseline = position(0f)
                drawLine(color.copy(alpha = .2f), baseline, position(1f), 1.dp.toPx())
                val path = Path()
                val past = Path()
                val ratio = interval.progress
                for (i in 0..64) {
                    val f = i / 64f
                    val p = position(f)
                    if (i == 0) {
                        path.moveTo(p.x, p.y)
                        past.moveTo(p.x, p.y)
                    } else {
                        path.lineTo(p.x, p.y)
                        if (f <= ratio) past.lineTo(p.x, p.y)
                    }
                    if (i % 8 == 0) {
                        drawLine(color.copy(alpha = .45f), Offset(p.x, baseline.y),
                            Offset(p.x, baseline.y + (if (i % 16 == 0) 4.dp else 2.dp).toPx()), 1.dp.toPx())
                    }
                }
                val marker = position(ratio)
                past.lineTo(marker.x, marker.y)
                drawPath(path, color.copy(alpha = .34f), style = Stroke(1.dp.toPx()))
                drawPath(past, if (day) Palette.Sunset else Palette.Pressure, style = Stroke(1.6.dp.toPx()))
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .6f), Color.Transparent),
                    marker, 10.dp.toPx()), 10.dp.toPx(), marker)
                drawCircle(color, 3.8.dp.toPx(), marker)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(Fmt.time(interval.start), color = Palette.TextDim, style = MaterialTheme.typography.labelSmall)
                Text(Fmt.time(interval.end), color = Palette.Text, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    val text: @Composable () -> Unit = {
        Column(
            Modifier.heightIn(min = 48.dp).testTag("daylight-open").quietClick("Открыть расчёт светового дня", onOpen),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(value, style = MaterialTheme.typography.titleMedium, color = color)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = color, modifier = Modifier.size(16.dp))
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth / LocalDensity.current.fontScale < 250.dp) {
            Column { text(); arc(Modifier.fillMaxWidth()) }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                text()
                arc(Modifier.weight(1f))
            }
        }
    }
}

/** A bevel light drifts with the solar interval. Touch reflection observes gestures
 * without consuming them. It has no animation loop, accelerometer or separate timer. */
@Composable
internal fun homeLight(sky: HomeSkyInterval?, motion: Boolean): Modifier {
    // Respect the original GlassSettings, including a change made with Home still on screen.
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("home-glass", 0) }
    fun options() = prefs.switchValue("LIGHT", true) to prefs.switchValue("STATIC", false)
    var effects by remember(prefs) { mutableStateOf(options()) }
    DisposableEffect(prefs) {
        val observer = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> effects = options() }
        prefs.registerOnSharedPreferenceChangeListener(observer)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(observer) }
    }
    val (lightEnabled, static) = effects
    if (!lightEnabled) return Modifier
    val touch = remember { mutableStateOf<Offset?>(null) }
    val input = if (!motion || static) Modifier else Modifier.pointerInput(Unit) {
        try {
            awaitEachGesture {
                val start = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touch.value = start.position
                while (true) {
                    val pointer = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.id == start.id && it.pressed } ?: break
                    touch.value = pointer.position
                }
                touch.value = null
            }
        } finally { touch.value = null }
    }
    // Light changes by the minute without a frame clock.
    val progress = sky?.let { ((it.now - it.start) / 60_000L * 60_000L).toFloat() / (it.end - it.start) } ?: .48f
    val elevation = sin(progress * PI).toFloat()
    val base = when (sky?.day) {
        true -> lerp(if (progress < .5f) Palette.Sunrise else Palette.Sunset, Palette.Geo, elevation)
        false -> lerp(if (progress < .5f) Palette.Sunset else Palette.Sunrise, Palette.Pressure, (elevation * 6f).coerceAtMost(1f))
        null -> Palette.Geo
    }
    return input.then(remember(base, progress, touch) { reflectionPaint(base, progress, touch) })
}

private fun reflectionPaint(base: Color, progress: Float, touch: State<Offset?>) =
    Modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val inset = 6.dp.toPx()
        val corner = 17.dp.toPx()
        val rim = Path().apply {
            moveTo(inset + corner, inset)
            quadraticTo(w / 2f, 0f, w - inset - corner, inset)
            quadraticTo(w - inset, inset, w - inset, inset + corner)
            lineTo(w - inset, h - inset - corner)
            quadraticTo(w - inset, h - inset, w - inset - corner, h - inset)
            quadraticTo(w / 2f, h, corner + inset, h - inset)
            quadraticTo(inset, h - inset, inset, h - inset - corner)
            lineTo(inset, inset + corner)
            quadraticTo(inset, inset, corner + inset, inset)
            close()
        }
        val apex = w * (.12f + .76f * progress)
        val glow = Brush.radialGradient(
            0f to base.copy(alpha = .43f), .38f to base.copy(alpha = .13f), 1f to Color.Transparent,
            center = Offset(apex, -inset), radius = .51f * w,
        )
        val beam = Brush.linearGradient(
            0f to Color.Transparent, .39f to Color.Transparent, .4f to base.copy(alpha = .08f),
            .59f to Color.White.copy(alpha = .042f), .6f to Color.Transparent,
            .66f to Color.Transparent, .67f to base.copy(alpha = .06f), .69f to Color.Transparent,
            start = Offset(apex - .28f * w, 0f), end = Offset(apex + .28f * w, .29f * w),
        )
        val edge = Brush.horizontalGradient(
            0f to Color.Transparent, .43f to base.copy(alpha = .76f), .5f to Color.White.copy(alpha = .9f),
            .57f to base.copy(alpha = .76f), 1f to Color.Transparent,
            startX = apex - .31f * w, endX = apex + .31f * w,
        )
        // The highlight extends beyond the fingertip. Cache both brushes, translate on touch.
        val radius = 69.dp.toPx()
        val prism = Brush.radialGradient(
            0f to base.copy(alpha = .30f), .37f to base.copy(alpha = .10f),
            .48f to Palette.Pressure.copy(alpha = .08f), .51f to Color.White.copy(alpha = .20f),
            .54f to base.copy(alpha = .18f), .72f to base.copy(alpha = .06f), 1f to Color.Transparent,
            center = Offset.Zero, radius = radius,
        )
        val mirrored = Brush.radialGradient(
            0f to Color.White.copy(alpha = .44f), .25f to base.copy(alpha = .18f), 1f to Color.Transparent,
            center = Offset.Zero, radius = radius * .43f,
        )
        onDrawBehind {
            clipPath(rim) {
                drawRect(glow)
                drawRect(beam)
                drawPath(rim, edge, style = Stroke(2.4.dp.toPx()))
                touch.value?.let { point ->
                    translate(point.x, point.y) {
                        drawCircle(prism, radius, Offset.Zero)
                    }
                    val nearestEdge = if (point.y < h / 2f) inset else h - inset
                    translate(point.x, nearestEdge) {
                        drawCircle(mirrored, radius * .43f, Offset.Zero)
                    }
                }
            }
        }
    }
