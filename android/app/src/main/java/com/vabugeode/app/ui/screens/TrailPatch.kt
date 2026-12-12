package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.vabugeode.app.achievements.AchievementProgress
import com.vabugeode.app.ui.theme.Palette
import kotlin.math.*

@Composable
internal fun PatchSwitch() {
    val prefs = LocalContext.current.getSharedPreferences("journal", 0)
    var enabled by remember { mutableStateOf(prefs.getBoolean("patches", true)) }
    Row(
        Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch) {
            enabled = it
            prefs.edit().putBoolean("patches", it).apply()
        }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Нашивки достижений", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
        Switch(enabled, onCheckedChange = null)
    }
}

@Composable
internal fun TrailPatch(p: AchievementProgress, symbol: ImageVector, modifier: Modifier) {
    val badge = p.badge
    val accent = badge.rarity.color()
    val thread = if (p.unlocked) accent else lerp(Palette.Outline, accent, .63f)
    val hue = listOf(Palette.Geo, Palette.Humidity, Palette.Warn, Palette.Pdr, Palette.Battery)[badge.group.ordinal % 5]
    val seed = badge.id.hashCode().and(Int.MAX_VALUE)
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val r = size.minDimension * .46f
            val sides = when (seed % 4) { 0 -> 6; 1 -> 8; 2 -> 12; else -> 64 }
            fun ring(scale: Float) = Path().apply {
                repeat(sides) { i ->
                    val theta = (i + if (sides == 8) .5 else 0.0) * 2 * PI / sides - PI / 2
                    val x = center.x + r * scale * cos(theta).toFloat()
                    val y = center.y + r * scale * sin(theta).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            val body = ring(1f)
            drawPath(body, lerp(Palette.SurfaceHigh, hue, if (p.unlocked) .23f else .05f))
            clipPath(body) {
                val spacing = max(2f, r / 18)
                for (i in -40..40) {
                    val y = center.y + i * spacing
                    drawLine(hue.copy(alpha = .14f), Offset(0f, y - r / 3), Offset(size.width, y + r / 3), spacing * .42f)
                }
            }
            drawPath(body, thread, style = Stroke(r * .092f, join = StrokeJoin.Round))
            drawPath(ring(.85f), thread.copy(alpha = .82f), style = Stroke(
                width = r * .035f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(r * .095f, r * .08f))
            ))
            val stitches = 1 + seed % 3
            repeat(stitches) { i ->
                drawCircle(if (p.unlocked) hue else thread, r * .046f,
                    Offset(center.x + (i - (stitches - 1) / 2f) * r * .16f, center.y + r * .56f))
            }
        }
        Icon(symbol, null, tint = if (p.unlocked) Palette.Text else thread, modifier = Modifier.fillMaxSize(.47f))
    }
}
