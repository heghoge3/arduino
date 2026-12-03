package com.vabugeode.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.model.Satellite
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.launch

private const val SLOTS = 16

/**
 * Сила сигнала спутников (SNR). Мест под столбики всегда одинаково — блок не прыгает:
 * спутников нет или GPS выключен — столбики серые и низкие. Высота меняется плавно.
 */
@Composable
fun SnrBars(sats: List<Satellite>, modifier: Modifier = Modifier, showLabels: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val n = maxOf(SLOTS, sats.size)
    val heights = remember(n) { List(n) { Animatable(0.06f) } }
    LaunchedEffect(sats, n) {
        heights.forEachIndexed { i, a ->
            val target = sats.getOrNull(i)?.let { (it.snr / 50f).coerceIn(0.06f, 1f) } ?: 0.06f
            launch { a.animateTo(target, tween(450)) }
        }
    }
    Canvas(modifier) {
        val labelH = if (showLabels) 14.dp.toPx() else 0f
        val plotHeight = size.height - labelH
        val inset = 3.dp.toPx()
        val innerWidth = size.width - 2 * inset
        val innerHeight = plotHeight - 2 * inset
        if (innerWidth <= 0f || innerHeight <= 0f) return@Canvas

        val baseline = plotHeight - inset

        val gap = minOf(3.dp.toPx(), innerWidth / n * 0.35f)
        val bw = (innerWidth - gap * (n - 1)) / n
        for (i in 0 until n) {
            val s = sats.getOrNull(i)
            val bh = heights[i].value * innerHeight
            val x = inset + i * (bw + gap)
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
            if (showLabels) {
                val tl = measurer.measure("${s.prn}", TextStyle(color = Palette.TextFaint, fontSize = 9.sp))
                drawText(tl, topLeft = Offset(x + (bw - tl.size.width) / 2, plotHeight + 2.dp.toPx()))
            }
        }
    }
}
