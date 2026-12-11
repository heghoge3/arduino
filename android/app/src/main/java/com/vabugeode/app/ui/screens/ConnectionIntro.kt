package com.vabugeode.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vabugeode.app.ui.components.PolimerModel

@Composable
internal fun ConnectionIntro(onConnect: () -> Unit) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(2400, easing = LinearEasing)) }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF060A12)).windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("first-connection"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PolimerModel(Modifier.fillMaxWidth().weight(1f), reveal = { reveal.value }, onConnect = onConnect)
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Включите ПОЛИМЕР", color = Color(0xFFEAF6FF), fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text("Сдвиньте выключатель вверх до «ВКЛ»\nи коснитесь модели для поиска",
                fontSize = 14.sp, lineHeight = 20.sp, color = Color(0xFFA8C1D5), textAlign = TextAlign.Center)
        }
    }
}
