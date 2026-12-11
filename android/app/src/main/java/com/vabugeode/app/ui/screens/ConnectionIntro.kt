package com.vabugeode.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.ui.components.PolimerModel

@Composable
internal fun ConnectionIntro(
    connected: Boolean,
    onFinished: () -> Unit,
    onEmulate: () -> Unit,
    status: @Composable () -> Unit,
) {
    val reveal = remember { Animatable(0f) }
    val boot = remember { Animatable(0f) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(2400, easing = LinearEasing)) }
    LaunchedEffect(connected) {
        if (connected) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            boot.animateTo(1f, tween(4000, easing = LinearEasing))
            onFinished()
        } else boot.snapTo(0f)
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF060A12)).windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("first-connection"),
    ) {
        val footer = minOf(184.dp, maxHeight * .36f)
        val zoom = ((boot.value - .76f) / .24f).coerceIn(0f, 1f)
        PolimerModel(Modifier.fillMaxWidth().height(maxHeight - footer * (1f - zoom)),
            reveal = { reveal.value }, boot = boot.value, onEmulate = onEmulate)
        if (boot.value < .09f) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(footer)
                    .graphicsLayer { alpha = 1f - boot.value / .09f }
                    .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Включите ПОЛИМЕР", color = Color(0xFFEAF6FF), fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text("Для эмулятора нажмите на ползунок",
                    fontSize = 14.sp, lineHeight = 19.sp, color = Color(0xFFA8C1D5), textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                if (!connected) status()
            }
        }
    }
}
