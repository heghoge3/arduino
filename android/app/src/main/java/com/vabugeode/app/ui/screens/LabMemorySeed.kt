package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.HikeImprint
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

internal fun currentMemorySeed(hikes: List<HikeSummary>, device: String, startMs: Long?): HikeSummary? =
    hikes.firstOrNull {
        startMs != null && startMs > 0L && !it.localOnly && it.device == device && startMs == it.hike * 1_000 &&
            (it.phase == null || it.phase == HikeStateMsg.ACTIVE || it.phase == HikeStateMsg.RECOVERY)
    }

/** A visual growth curve, never a guess at distance remaining. Only observed intervals
 * contribute. Reserve part of the last ring until the actual finish. */
internal fun seedExposure(observedMs: Long, km: Double): Float {
    val distance = if (km.isFinite()) km.coerceAtLeast(0.0) else 0.0
    val growth = observedMs.coerceAtLeast(0) / 3_600_000.0 + distance / 4.0
    return (.315 + .556 * sqrt(growth / (growth + 1))).toFloat()
}

@Composable
internal fun MemorySeedCard(
    hike: HikeSummary, vm: AppViewModel, scroll: ScrollableState, thumbnails: ImprintThumbnails,
    onOpen: (String) -> Unit, match: String? = null,
) {
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val recording = fresh && status?.recording == true && hike.phase != HikeStateMsg.RECOVERY
    val state = when {
        hike.phase == HikeStateMsg.RECOVERY -> "Запись прервана"
        !fresh || status == null -> "Текущий поход"
        recording -> "Идёт запись"
        else -> "На паузе"
    }
    val ink = if (recording) Palette.Good else Palette.Warn
    val big = LocalDensity.current.fontScale > 1.2f
    Row(Modifier.fillMaxWidth().testTag("memory-seed").readingPanelSurface(ink).clip(RoundedCornerShape(7.dp))
        .frameAction(ink) { onOpen("${hike.device}|${hike.hike}") }
        .padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        key(hike.device, hike.hike) {
            MemorySeed(hike.imprint, thumbnails, scroll, recording, Modifier.size(if (big) 78.dp else 106.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(state, style = MaterialTheme.typography.labelLarge, color = ink)
            Text(hike.name?.takeIf { it.isNotBlank() } ?: "Поход " + (hike.number ?: Fmt.dayMonth(hike.startMs)),
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
            if (match != null) Text(match, style = MaterialTheme.typography.labelSmall, color = Palette.Geo)
            val distance = Fmt.num(hike.km)
            val pixelSize = with(LocalDensity.current) { (if (distance.length > 5) 28.dp else 34.dp).toSp() }
            BigValue(distance, "км", Palette.Geo, size = pixelSize)
            Text(if (hike.points < 2) "Ждём замеры" else Fmt.activityDuration((hike.endMs - hike.startMs).coerceAtLeast(0)),
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.TextDim, modifier = Modifier.size(18.dp))
    }
}

/** Reuse the final vector renderer so the trail, gaps and changing colours are identical
 * to the saved sign. Only the unfinished miniature gets a diffuse centre and a breathing tip. */
@Composable
internal fun MemorySeed(
    print: HikeImprint?, thumbnails: ImprintThumbnails, scroll: ScrollableState, recording: Boolean, modifier: Modifier,
) {
    val art = print?.let { rememberImprintArt(it, thumbnails) }
    val target = remember(art) {
        art?.imprint?.let { seedExposure(it.sectors.sumOf { s -> s.observedMs }, it.km) } ?: 0f
    }
    var visible by remember { mutableStateOf(false) }
    val motion = recording && imprintMotionAllowed()
    val elapsed = remember { mutableLongStateOf(0L) }
    val growth = remember { mutableFloatStateOf(0f) }
    val desired by rememberUpdatedState(target)
    if (motion && visible && !scroll.isScrollInProgress) {
        LaunchedEffect(Unit) {
            var last = withFrameMillis { it }
            while (true) {
                delay(if (growth.floatValue + .01f < desired) 24 else 68)
                val now = withFrameMillis { it }
                val delta = (now - last).coerceIn(0, 110)
                elapsed.longValue += delta
                growth.floatValue = minOf(desired, growth.floatValue + delta / 1_650f)
                last = now
            }
        }
    }
    // A resumed trip must not shrink to a dot if its first frame was static.
    if (!motion) SideEffect { growth.floatValue = target }
    MemorySeedPicture(art, recording, motion, modifier.onGloballyPositioned { visible = !it.boundsInWindow().isEmpty },
        time = { elapsed.longValue }, exposure = { if (motion) growth.floatValue else target })
}

@Composable
internal fun MemorySeedPicture(
    art: ImprintArt?, recording: Boolean, motion: Boolean, modifier: Modifier, time: () -> Long, exposure: () -> Float,
) {
    val drawing = remember(art) { art?.let { ImprintDrawing(it) } }
    // Match the final miniature as the distance grows, while keeping the first two fixes legible.
    val scale = remember(art) {
        val km = art?.imprint?.km?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        (.58 + .42 * ln(1 + km) / ln(56.0)).toFloat().coerceIn(.80f, 1f)
    }
    Canvas(modifier.graphicsLayer().semantics { contentDescription = "Отпечаток формируется" }) {
        val t = time()
        val pulse = if (!motion) .32f else .5f - .5f * cos(2 * PI * (t % 4_800) / 4_800).toFloat()
        val progress = exposure()
        val radius = size.minDimension * .5f * scale
        val ink = if (recording) Palette.Humidity else Palette.Warn
        val light = radius * (.62f + .2f * pulse)
        drawCircle(Brush.radialGradient(listOf(ink.copy(.26f), ink.copy(.08f), Color.Transparent), center, light), light)
        if (art == null || drawing == null || progress < .014f || art.trail.isEmpty() && progress < .12f) {
            drawCircle(ink.copy(.2f), radius * (.13f + pulse * .04f))
            drawCircle(ink, 2.8.dp.toPx())
            drawCircle(Color.White, 1.2.dp.toPx())
            return@Canvas
        }
        val angle = if (motion) (2 * PI * (t % 31_000) / 31_000).toFloat() else null
        val trailTip = drawing.draw(drawContext.canvas.nativeCanvas, center, radius, progress, angle)
        // The highlight follows the open edge of the outermost developing band.
        val ring = art.rings.lastOrNull { it.sweep(progress) > 0f && it.sweep(progress) < 1f }
        val tip = when {
            trailTip != null -> center + trailTip
            ring != null -> {
                val sweep = ring.sweep(progress)
                val i = (sweep * art.size).toInt().coerceIn(0, art.size - 1)
                val sector = art.imprint.sectors[i / art.perSector]
                if (sector.observedMs == 0L) return@Canvas
                val a = 2 * PI * sweep
                val distance = radius * .5f * (ring.outer[i] + ring.inner[i])
                center + Offset(sin(a).toFloat(), -cos(a).toFloat()) * distance
            }
            else -> return@Canvas
        }
        val glow = (7 + pulse * 4).dp.toPx()
        drawCircle(Brush.radialGradient(listOf(Palette.Geo.copy(.72f), Color.Transparent), tip, glow), glow, tip)
        drawCircle(Color.White, (1.2f + pulse * .65f).dp.toPx(), tip)
    }
}
