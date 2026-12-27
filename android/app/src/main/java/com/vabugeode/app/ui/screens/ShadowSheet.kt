package com.vabugeode.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.astro.SunCalc
import com.vabugeode.app.data.GoalFix
import com.vabugeode.app.data.valid
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.ZoneOffset

internal fun shadowAt(nowMs: Long, fix: GoalFix): Int? {
    if (!fix.valid || fix.timeMs != nowMs || (fix.lat == 0.0 && fix.lon == 0.0)) return null
    val utc = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC)
    return SunCalc.positionAt(utc, fix.lat, fix.lon)?.shadow
}

@Composable
internal fun ShadowSheet(shadow: Int?, onBack: () -> Unit) {
    HikeConfirmationSheet(onDismiss = onBack) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "К световому дню", tint = Palette.Geo)
            }
            Text("Север по тени", Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.titleLarge)
        }
        if (shadow == null) {
            Text("Направление недоступно. Нужны свежий GPS, точные часы и солнце на высоте от 5° до 80°.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
            return@HikeConfirmationSheet
        }
        Column(Modifier.fillMaxWidth().recessedDisplay().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("С", color = Palette.SunsetSun, style = MaterialTheme.typography.titleLarge)
            ShadowDial(shadow, Modifier.size(if (LocalDensity.current.fontScale > 1.4f) 144.dp else 190.dp))
            SectionLabel("Азимут тени")
            BigValue("$shadow°", Fmt.compass(shadow.toDouble()), Palette.Geo, 32.sp)
        }
        Text("Поставьте палку вертикально на ровном месте. Держите телефон горизонтально.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        Text("Поверните телефон так, чтобы голубая стрелка шла от палки вдоль тени. Верх экрана «С» укажет на север.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        Text("Приблизительный ориентир. На солнце не смотрите.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
    }
}

@Composable
private fun ShadowDial(shadow: Int, modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2
        for (i in 0 until 36) rotate(i * 10f) {
            val major = i % 9 == 0
            val color = if (i == 0) Palette.SunsetSun else if (major) Palette.Text else Palette.TextDim
            drawLine(color, Offset(center.x, 0f), Offset(center.x, r * if (major) .15f else .06f),
                if (major) 2.dp.toPx() else 1.dp.toPx())
        }
        rotate(shadow.toFloat()) {
            val end = Offset(center.x, r * .24f)
            val width = 3.dp.toPx()
            drawLine(Palette.Geo, center, end, width, StrokeCap.Round)
            for (sign in listOf(-1, 1)) {
                drawLine(Palette.Geo, end, end + Offset(sign * r * .13f, r * .19f), width, StrokeCap.Round)
            }
            drawCircle(Palette.Geo, 5.dp.toPx())
            drawCircle(Palette.SunsetSun, 7.dp.toPx(), center + Offset(0f, r * .65f))
        }
    }
}
