package com.vabugeode.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.ui.components.PolimerModel
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun ConnectionIntro(onConnect: () -> Unit) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(2400, easing = LinearEasing)) }
    Column(
        Modifier.fillMaxSize().background(Palette.Bg).windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("first-connection"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PolimerModel(Modifier.fillMaxWidth().weight(1f), reveal = { reveal.value })
        OutlinedButton(
            onClick = onConnect,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 40.dp)
                .widthIn(max = 336.dp).fillMaxWidth().heightIn(min = 60.dp)
                .signalReveal { reveal.value },
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color(0xFF0A1B2B), contentColor = Color(0xFFD8F6FF),
            ),
            border = BorderStroke(1.dp, Brush.linearGradient(listOf(
                Color(0xFF91EFFF), Color(0xFF245676), Color(0xFF76DAFF),
            ))),
        ) {
            Icon(Icons.Filled.Bluetooth, null, Modifier.size(22.dp), tint = Color(0xFF80E4FF))
            Spacer(Modifier.width(10.dp))
            Text("Подключить устройство", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.SansSerif, textAlign = TextAlign.Center)
        }
    }
}

// Slice only the drawing. Hit testing and accessibility stay stable from the first frame.
private fun Modifier.signalReveal(progress: () -> Float) = drawWithContent {
    val time = progress()
    val pulse = when {
        time < .24f -> 1f - time / .24f
        time in 0.32f..0.39f -> (.39f - time) * 7f
        else -> 0f
    }
    drawRect(
        Brush.radialGradient(listOf(Color(0x291AA8FF), Color.Transparent), center, size.width * .49f),
        Offset(0f, -size.width / 2), Size(size.width, size.height + size.width),
    )
    if (pulse == 0f) {
        drawContent()
    } else {
        val frame = (time * 48).toInt()
        val stride = size.height / 12
        repeat(12) { i ->
            val code = (i * 13 + frame * 7 + i * frame) % 17
            val shift = (code - 8) * 4.dp.toPx() * pulse
            clipRect(-32.dp.toPx(), i * stride, size.width + 32.dp.toPx(), (i + 1) * stride) {
                translate(left = shift) { this@drawWithContent.drawContent() }
                if (code % 3 == 0) {
                    drawRect(if (shift > 0) Color.Cyan else Color(0xFFFF633B),
                        Offset(size.width * code / 22f + shift, stride * i),
                        Size(size.width * .26f, 2.dp.toPx()), alpha = pulse)
                }
            }
        }
    }
}
