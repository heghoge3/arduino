package com.vabugeode.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.model.Satellite
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.ceil
import kotlinx.coroutines.launch

private const val SLOTS = 16

/**
 * Сила сигнала спутников (SNR). Мест под столбики всегда одинаково — блок не прыгает:
 * спутников нет или GPS выключен — столбики серые и низкие. Высота меняется плавно.
 */
@Composable
fun SnrBars(sats: List<Satellite>, modifier: Modifier = Modifier, showLabels: Boolean = false) {
    if (!showLabels || sats.isEmpty()) {
        SignalBars(sats, modifier, emptyList(), 0, 0)
        return
    }

    // Fit the measured PRNs, including 3-digit identifiers and scaled fonts.
    // Text layout is independent of every frame of the signal animation.
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = Palette.TextFaint, fontSize = 9.sp)
    val ids = sats.map { it.prn }
    val labels = remember(measurer, style, ids) { ids.map { measurer.measure(it.toString(), style) } }
    val widest = labels.maxOf { it.size.width }
    val lineHeight = labels.maxOf { it.size.height }
    val description = sats.joinToString(". ") {
        "${it.system} ${it.prn}, ${it.snr} дБ-Гц" + if (it.used) ", в решении" else ""
    }
    BoxWithConstraints(modifier.semantics { contentDescription = description }) {
        val density = LocalDensity.current
        val width = constraints.maxWidth
        val slots = satelliteSlots(width, sats.size, widest, density.density)
        val rows = satelliteLabelRows(width, slots, widest, density.density)
        val slotHeight = lineHeight + with(density) { 1.dp.roundToPx() }
        val height = 78.dp + with(density) { (slotHeight * rows).toDp() }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (start in sats.indices step slots) {
                val end = minOf(start + slots, sats.size)
                SignalBars(
                    sats.subList(start, end), Modifier.fillMaxWidth().height(height),
                    labels.subList(start, end), rows, slotHeight, slots, widest,
                )
            }
        }
    }
}

// More than two staggered rows make it hard to match an ID to its bar.
// In that case divide the same scale into equal strips, keeping wire order.
internal fun satelliteSlots(width: Int, count: Int, labelWidth: Int, density: Float): Int {
    val ideal = maxOf(SLOTS, count)
    val fits = (ideal downTo 2).firstOrNull {
        satelliteLabelRows(width, it, labelWidth, density) <= 2
    } ?: 2
    if (fits >= count) return fits
    val strips = (count + fits - 1) / fits
    return (count + strips - 1) / strips
}

internal fun satelliteLabelRows(width: Int, slots: Int, labelWidth: Int, density: Float): Int {
    val inner = width - 6 * density
    // First/last label must fit as well. The bar centres are spaced at least
    // this far apart even with the gap between the bars.
    val pitch = minOf(inner / slots, (inner - labelWidth) / (slots - 1)).coerceAtLeast(1f)
    return ceil((labelWidth + 2 * density) / pitch).toInt().coerceIn(1, slots)
}

@Composable
private fun SignalBars(
    sats: List<Satellite>,
    modifier: Modifier,
    labels: List<TextLayoutResult>,
    rows: Int,
    slotHeight: Int,
    n: Int = maxOf(SLOTS, sats.size),
    widest: Int = 0,
) {
    val heights = remember(n) { List(n) { Animatable(0.06f) } }
    LaunchedEffect(sats, n) {
        heights.forEachIndexed { i, a ->
            val target = sats.getOrNull(i)?.let { (it.snr / 50f).coerceIn(0.06f, 1f) } ?: 0.06f
            if (a.value != target) launch { a.animateTo(target, tween(450)) }
        }
    }
    Canvas(modifier) {
        val labelH = if (rows > 0) rows * slotHeight + 2.dp.toPx() else 0f
        val plotHeight = size.height - labelH
        val inset = 3.dp.toPx()
        val innerWidth = size.width - 2 * inset
        val innerHeight = plotHeight - 2 * inset
        if (innerWidth <= 0f || innerHeight <= 0f) return@Canvas

        val baseline = plotHeight - inset

        val gap = minOf(3.dp.toPx(), innerWidth / n * 0.35f)
        val regular = (innerWidth - gap * (n - 1)) / n
        val edge = maxOf(regular, widest.toFloat())
        val pitch = (innerWidth - edge) / (n - 1)
        val bw = pitch - gap
        if (bw <= 0f) return@Canvas
        for (i in 0 until n) {
            val s = sats.getOrNull(i)
            val bh = heights[i].value * innerHeight
            val x = inset + (edge - bw) / 2 + i * pitch
            val top = baseline - bh
            if (s == null) {
                drawRect(Palette.Outline, topLeft = Offset(x, top), size = Size(bw, bh))
                continue
            }

            val color = if (s.system == "GPS") Palette.Geo else Palette.Cold
            val intensity = if (s.used) 1f else 0.4f
            drawRect(
                Brush.verticalGradient(
                    0f to color.copy(alpha = 0.84f * intensity),
                    1f to color.copy(alpha = 0.26f * intensity),
                    startY = top, endY = baseline,
                ),
                topLeft = Offset(x, top), size = Size(bw, bh),
            )
            val cap = minOf(1.dp.toPx(), bh)
            val edge = top + cap / 2f
            drawLine(
                lerp(color, Palette.Text, 0.25f).copy(alpha = 0.78f * intensity),
                Offset(x, edge), Offset(x + bw, edge), strokeWidth = cap,
            )
            labels.getOrNull(i)?.let { tl ->
                drawText(tl, topLeft = Offset(
                    x + (bw - tl.size.width) / 2,
                    plotHeight + 2.dp.toPx() + (i % rows) * slotHeight,
                ))
            }
        }
    }
}
