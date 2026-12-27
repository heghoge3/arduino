package com.vabugeode.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.vabugeode.app.ui.theme.Palette

internal enum class PairingStep(val heading: String, val hint: String, val lcd: String, val key: String) {
    MENU("Откройте меню", "На главном экране прибора нажмите ▲. Если экран погас, первое нажатие только разбудит его.", "Главная", "▲ Меню"),
    FIND("Найдите «Телефон»", "Нажимайте нижнюю кнопку ▼, пока не выделите «Телефон».", "Меню", "▼ Вниз"),
    OPEN("Откройте «Телефон»", "Нажмите верхнюю кнопку ▲ на приборе.", "Телефон", "▲ Открыть"),
    ADD("Добавьте телефон", "На экране «Телефон» нажмите нижнюю кнопку ▼.", "Телефон", "▼ Добавить"),
    HOLD("Подтвердите на приборе", "Когда появится «Новый телефон?», удерживайте ▼ 1,5 секунды.", "Новый телефон?", "▼ 1,5 с"),
    WAIT("Ждём подключения", "Прибор ждёт новый телефон 2 минуты. Подтвердите запрос Android, если он появится.", "Жду новый", "телефон"),
}

@Composable
internal fun ConnectionIntro(
    detected: Boolean,
    ready: Boolean,
    title: String?,
    onFinished: () -> Unit,
    onEmulate: () -> Unit,
    onArchive: () -> Unit,
    status: @Composable () -> Unit,
) {
    val animate = finishMotion()
    val showEyes = companionVisible()
    val reveal = remember { Animatable(if (animate) 0f else 1f) }
    val glint = remember { Animatable(0f) }
    val boot = remember { Animatable(0f) }
    var index by rememberSaveable { mutableIntStateOf(-1) }
    var discovered by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(animate) {
        if (animate) reveal.animateTo(1f, tween(1450, easing = LinearEasing)) else reveal.snapTo(1f)
    }
    LaunchedEffect(detected, animate) {
        if (detected && !discovered) {
            discovered = true
            if (index < 0) index = 0
            if (animate) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                glint.animateTo(1f, tween(680, easing = LinearEasing))
            }
        } else glint.snapTo(0f)
    }
    val finish by rememberUpdatedState(onFinished)
    LaunchedEffect(ready, animate, showEyes) {
        if (!ready) {
            boot.snapTo(0f)
            return@LaunchedEffect
        }
        if (animate && showEyes) boot.animateTo(1f, tween(2450, easing = LinearEasing))
        finish()
    }
    val step = PairingStep.entries.getOrNull(index).takeIf { title == null }
    BackHandler(step != null && !ready) { index-- }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Palette.Bg).statusBarsPadding().navigationBarsPadding()
            .testTag("first-connection"),
    ) {
        // Keep the viewport fixed during the turn and the flight to the wordmark.
        val footer = minOf(264.dp, maxHeight * .48f)
        val time = boot.value
        PolimerModel(Modifier.fillMaxWidth().height(maxHeight - footer),
            reveal = reveal.value, boot = time, found = glint.value, buttons = index >= 0,
            animateScene = animate,
        ) { frame, fallback ->
            if (time > 0f) Awakening(frame, fallback, time)
            else if (step != null) PairingDisplay(frame, fallback, step)
        }
        if (time == 0f && !ready) {
            key(title, step) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(footer)
                        .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (step != null) {
                        Text("НА ПРИБОРЕ  ·  ${index + 1} / ${PairingStep.entries.size}",
                            color = Amber, fontSize = 12.sp, letterSpacing = 1.sp)
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(title ?: step?.heading ?: "Включите ПОЛИМЕР", color = Palette.Text,
                        fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    if (title == null) {
                        Text(step?.hint ?: "На нижнем торце сдвиньте ползунок к «ВКЛ».",
                            fontSize = 14.sp, lineHeight = 19.sp, color = Palette.TextDim, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (step != null) TextButton(onClick = { index-- }) { Text("Назад", color = Palette.TextDim) }
                            Button(
                                onClick = { index = if (step == PairingStep.WAIT) 0 else index + 1 },
                                modifier = Modifier.testTag("guide-next").heightIn(min = 48.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Palette.Bg),
                            ) {
                                Text(when (step) {
                                    null -> "Как подключить"
                                    PairingStep.WAIT -> "Сначала"
                                    else -> "Далее"
                                })
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    status()
                    if (title == null && step == null) {
                        TextButton(onClick = onEmulate, modifier = Modifier.testTag("enter-demo")) {
                            Text("Попробовать демо", color = Amber)
                        }
                        TextButton(onClick = onArchive) {
                            Text("Походы и копии без прибора", color = Palette.TextDim, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        } else if (time > 0f) {
            Box(Modifier.align(Alignment.BottomCenter).height(footer).graphicsLayer {
                alpha = smooth(.02f, .13f, time) * (1f - smooth(.37f, .54f, time))
            }, contentAlignment = Alignment.Center) {
                Text("На связи", color = Palette.Text, fontSize = 19.sp)
            }
        }
    }
}

internal val Amber = Color(0xFFFFA74D)

internal fun smooth(start: Float, end: Float, value: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
