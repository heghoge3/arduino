package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.util.LruCache
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.withSave
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.toSize
import com.vabugeode.app.data.HikeImprint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

// Scoped to the open archive. Includes route and sensor values in the key so a corrected
// recording with the same ID cannot reuse a stale thumbnail.
internal class ImprintThumbnails : LruCache<HikeImprint, ImprintArt>(16)

@Composable
internal fun rememberImprintArt(print: HikeImprint, cache: ImprintThumbnails? = null): ImprintArt? {
    // The parent is keyed by hike ID. Keep the last complete frame while a final sync
    // replaces the summary for this same hike, including during the reveal.
    val cached = remember(print, cache) { cache?.get(print) }
    var art by remember { mutableStateOf(cached) }
    LaunchedEffect(print, cache) {
        art = cached ?: withContext(Dispatchers.Default) {
            ImprintArt(print, small = cache != null)
        }.also { cache?.put(print, it) }
    }
    return art
}

private const val GRID = 28
private const val TURN_RAD = 2 * PI

/** Warp the contour band only. Both the actual trail and the time scale are fixed. */
private class Waves {
    private val vertices = FloatArray(2 * (GRID + 1) * (GRID + 1))

    fun mesh(side: Float, phase: Float): FloatArray {
        var i = 0
        for (row in 0..GRID) for (col in 0..GRID) {
            val x = col * 2.0 / GRID - 1
            val y = row * 2.0 / GRID - 1
            val r = sqrt(x * x + y * y)
            val delta = if (r in .29.. .88) {
                val angle = atan2(y, x)
                val envelope = sin(PI * (r - .29) / .59)
                envelope * (.022 * sin(3 * angle - phase * 3 + 9 * r) +
                    .009 * sin(5 * angle + phase * 4 - 14 * r)) / r
            } else 0.0
            vertices[i++] = ((1 + x * (1 + delta)) * side / 2).toFloat()
            vertices[i++] = ((1 + y * (1 + delta)) * side / 2).toFloat()
        }
        return vertices
    }
}

private class ImprintFrame(val art: ImprintArt) {
    private val bitmap = Bitmap.createBitmap(art.side, art.side, Bitmap.Config.ARGB_8888).apply {
        density = Bitmap.DENSITY_NONE
    }
    private val paint = Paint(0)
    private val pixels by lazy { IntArray(art.pixels.size) }
    private val waves by lazy { Waves() }
    private var last = -1f

    fun draw(canvas: android.graphics.Canvas, diameter: Float, fraction: Float, phase: Float?) {
        if (last != fraction) {
            val buffer = if (fraction == 1f) art.pixels else pixels.also { art.expose(fraction, it) }
            bitmap.setPixels(buffer, 0, art.side, 0, 0, art.side, art.side)
            last = fraction
        }
        canvas.save()
        canvas.translate(-diameter / 2, -diameter / 2)
        if (phase == null) {
            canvas.scale(diameter / art.side, diameter / art.side)
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
        } else {
            canvas.drawBitmapMesh(bitmap, GRID, GRID, waves.mesh(diameter, phase), 0, null, 0, paint)
        }
        canvas.restore()
    }
}

// Short outings leave more negative space. Close inspection always keeps the centre legible.
private fun HikeImprint.scale(detail: Boolean): Float {
    val growth = (ln(1 + km) / ln(56.0)).toFloat().coerceIn(0f, 1f)
    return if (detail) .73f + .27f * growth else .58f + .42f * growth
}

@Composable
internal fun ImprintPicture(
    art: ImprintArt?,
    modifier: Modifier,
    detail: Boolean = false,
    moving: Boolean = false,
    selected: Int? = null,
    exposure: () -> Float = { 1f },
) {
    if (art == null) return Spacer(modifier)
    val print = art.imprint
    val scale = print.scale(detail)
    val frame = remember(art) { ImprintFrame(art) }
    val phase = remember(art) { mutableFloatStateOf(0f) }
    // Only the foreground sheet (or the brief finish sequence) owns an animation clock.
    LaunchedEffect(art, moving) {
        if (!moving) return@LaunchedEffect
        val initial = phase.floatValue
        val start = withFrameMillis { it }
        var previous = start
        while (true) withFrameMillis { now ->
            if (now - previous >= 32) {
                previous = now
                phase.floatValue = (initial + (now - start) * TURN_RAD / 24_000).toFloat()
            }
        }
    }
    Canvas(modifier) {
        val fraction = exposure().coerceIn(0f, 1f)
        val angle = phase.floatValue
        val diameter = size.minDimension * scale
        val radius = diameter / 2
        if (detail || art.small) {
            val dial = ((fraction - .63f) / .37f).coerceIn(0f, 1f)
            drawCircle(Brush.radialGradient(listOf(Palette.Geo.copy(alpha = .115f), Color.Transparent),
                center, radius), radius, alpha = fraction)
            // Only the decorative outer dial rotates. The white origin and amber stops are stationary.
            rotate(angle * 360f / TURN_RAD.toFloat()) {
                for (i in 0 until 60) {
                    val major = i % 5 == 0
                    val a = i * TURN_RAD / 60
                    val dir = Offset(sin(a).toFloat(), -cos(a).toFloat())
                    val ink = if (major) Palette.Geo else Palette.TextDim
                    drawLine(ink, center + dir * radius * (if (major) .91f else .94f),
                        center + dir * radius * .966f, if (major && detail) 2.dp.toPx() else 1.dp.toPx(),
                        alpha = dial * (if (major) .76f else .38f))
                }
                drawCircle(Palette.Geo, if (detail) 2.5.dp.toPx() else 1.5.dp.toPx(), center + Offset(0f, -radius * .94f), alpha = dial)
            }
        }
        val canvas = drawContext.canvas
        canvas.withSave {
            canvas.translate(center.x, center.y)
            frame.draw(canvas.nativeCanvas, diameter, fraction, if (moving || angle != 0f) angle else null)
        }
        val tip = art.trailTip(fraction)
        if (tip >= 0) {
            val point = center + Offset((tip % art.side - art.side / 2).toFloat(),
                (tip / art.side - art.side / 2).toFloat()) * (diameter / art.side)
            val glow = 14.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(Palette.Geo, Color.Transparent), point, glow), glow, point)
            drawCircle(Color.White, 2.8.dp.toPx(), point)
        }
        if (selected != null) {
            val step = 360f / print.sectors.size
            val start = -90f + step * selected
            val corner = center - Offset(radius, radius)
            val bounds = Size(diameter, diameter)
            drawArc(Color.White.copy(alpha = .19f), start, step, true, corner, bounds)
            drawArc(Color.White, start, step, false, corner, bounds, style = Stroke(2.dp.toPx()))
        }
    }
}

@Composable
internal fun FinishImprint(art: ImprintArt?, target: () -> Offset) {
    val progress = LocalImprintProgress.current
    var origin by remember { mutableStateOf(Offset.Unspecified) }
    ImprintPicture(art, Modifier.size(270.dp).testTag("finish-imprint")
        .onGloballyPositioned { origin = it.positionInRoot() + it.size.toSize().center }
        .graphicsLayer {
            val p = FastOutSlowInEasing.transform(((progress() - .85f) / .15f).coerceIn(0f, 1f))
            val seed = 1 - FastOutSlowInEasing.transform(((progress() - .10f) / .165f).coerceIn(0f, 1f))
            val dest = target()
            if (origin != Offset.Unspecified && dest != Offset.Unspecified && art != null) {
                val ratio = 52.dp.toPx() / size.minDimension * art.imprint.scale(false) / art.imprint.scale(true)
                scaleX = 1 + .68f * seed - (1 - ratio) * p
                scaleY = scaleX
                translationX = (dest.x - origin.x) * p
                translationY = (dest.y - origin.y) * p
            } else alpha = 1 - p
        }, detail = true, moving = true, exposure = { progress() / .78f })
}

private fun ringCount(n: Int) = when (n) {
    in 2..4 -> "$n кольца"
    else -> "$n колец"
}

@Composable
internal fun ImprintSheet(art: ImprintArt, onClose: () -> Unit) {
    val print = art.imprint
    val canMove = finishMotion()
    var playing by rememberSaveable { mutableStateOf(true) }
    var selected by rememberSaveable(print) { mutableStateOf<Int?>(null) }
    val index = selected?.takeIf { it in print.sectors.indices }
    val count = print.sectors.size
    val exposure = remember(art) { Animatable(if (canMove) 0f else 1f) }
    LaunchedEffect(art, canMove, playing, index != null) {
        if (canMove && playing && index == null) exposure.animateTo(1f, tween(2120, easing = LinearEasing))
        else exposure.snapTo(1f)
    }
    val side = (LocalConfiguration.current.screenHeightDp * .38f).dp.coerceIn(208.dp, 304.dp)
    HikeConfirmationSheet(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Отпечаток похода", style = MaterialTheme.typography.titleLarge)
                Text("${Fmt.num(print.km)} км  ·  ${ringCount(print.rings)}",
                    style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
            }
            if (canMove) IconButton(onClick = { playing = !playing }) {
                if (playing) Icon(Icons.Filled.Pause, "Остановить волны", tint = Palette.TextDim)
                else Icon(Icons.Filled.PlayArrow, "Включить волны", tint = Palette.Geo)
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Закрыть отпечаток", tint = Palette.TextDim) }
        }
        Column(Modifier.fillMaxWidth().recessedDisplay().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ImprintPicture(art, Modifier.size(side).testTag("imprint-dial")
                .pointerInput(print) {
                    fun pick(point: Offset) {
                        val delta = point - Offset(size.width / 2f, size.height / 2f)
                        if (delta.getDistance() < min(size.width, size.height) * .1f) {
                            selected = null
                            return
                        }
                        val turn = (atan2(delta.x.toDouble(), -delta.y.toDouble()) + TURN_RAD) % TURN_RAD
                        selected = (turn * count / TURN_RAD).toInt().coerceIn(0, count - 1)
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        pick(down.position)
                        do {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            pick(change.position)
                        } while (true)
                    }
                }, detail = true, moving = canMove && playing, selected = index, exposure = { exposure.value })
            val readoutHeight = with(LocalDensity.current) { 90.sp.toDp() }
            Row(Modifier.fillMaxWidth().heightIn(min = readoutHeight), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected = Math.floorMod((index ?: 0) - 1, count) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий отрезок", tint = Palette.Geo)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (index == null) {
                        Text("Проведи по кругу", style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
                        Text("От верхней точки по часовой", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    } else {
                        SectorReading(print.sectors[index], print.sectors.last().untilMs - print.sectors.first().fromMs >= 86_400_000)
                    }
                }
                IconButton(onClick = { selected = ((index ?: -1) + 1) % count }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий отрезок", tint = Palette.Geo)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val trail = if (print.path.isEmpty()) "Ромб в центре означает, что трек не записан."
                else "Белая линия в центре повторяет твой маршрут."
            Text("$trail Чем длиннее путь, тем больше колец.", style = MaterialTheme.typography.bodyMedium)
            Text("Изгибы передают рельеф и ритм шага. Оттенки зависят от температуры и времени суток.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            if (print.sectors.any { it.restingMs > it.duration * .05 }) Text("Янтарные дуги отмечают остановки.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
            if (print.sectors.any { it.observedMs < it.duration }) Text("Разрывы и штрихи показывают пропуски в записи.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        }
    }
}

@Composable
private fun SectorReading(s: HikeImprint.Sector, includeDate: Boolean) {
    val seconds = s.duration < 60_000 || s.duration < 600_000 && s.duration % 60_000L != 0L
    fun time(t: Long) = if (seconds) Fmt.timeSec(t) else Fmt.time(t)
    val multiDay = s.duration >= 86_400_000 || Fmt.dayMonth(s.fromMs) != Fmt.dayMonth(s.untilMs)
    val period = if (multiDay) "${Fmt.dayMonth(s.fromMs)} ${time(s.fromMs)} — ${Fmt.dayMonth(s.untilMs)} ${time(s.untilMs)}"
        else if (includeDate) "${Fmt.dayMonth(s.fromMs)} · ${time(s.fromMs)} — ${time(s.untilMs)}"
        else "${time(s.fromMs)} — ${time(s.untilMs)}"
    Text(period, style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
    val values = buildList {
        s.temperature?.let { add("${Fmt.signed(it)} °C") }
        s.elevation?.let { add("${Fmt.signed(it, 0)} м от старта") }
        if (s.steps >= .5) add("Шагов ≈ ${Fmt.num(s.steps, 0)}")
    }
    if (values.isNotEmpty()) Text(values.joinToString("  ·  "), style = MaterialTheme.typography.labelMedium)
    if (s.restingMs > 0) {
        val duration = if (s.restingMs in 60_000L..<600_000L && s.restingMs % 60_000L >= 1000)
            "${s.restingMs / 60_000} мин ${s.restingMs / 1000 % 60} с" else Fmt.activityDuration(s.restingMs)
        Text("На месте $duration", style = MaterialTheme.typography.labelMedium, color = Palette.Warn)
    }
    if (s.observedMs < s.duration || values.isEmpty() && s.restingMs == 0L) {
        Text(if (s.observedMs == 0L) "Нет замеров" else if (s.observedMs < s.duration) "Неполная запись" else "Нет показателей",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
    }
}
