package com.vabugeode.app.ui.lab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.screens.climates
import com.vabugeode.app.ui.theme.Palette

@Composable
internal fun LabHost(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lab = remember(context) { LabState(context.getSharedPreferences("interface-lab", 0)) }
    CompositionLocalProvider(LocalLab provides lab, LocalLabRequest provides lab.request, content = content)
}

@Composable
internal fun SkySelector(vm: AppViewModel) {
    val sky by vm.climate.collectAsStateWithLifecycle()
    val scenes = rememberScrollState()
    DisposableEffect(vm) { onDispose { vm.climate.value = null } }
    Row(Modifier.horizontalScroll(scenes).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LabChip("По датчикам", sky == null) { vm.climate.value = null }
        climates.forEach { (name, scene) -> LabChip(name, sky == scene, Palette.Temp) { vm.climate.value = scene } }
    }
}

@Composable
internal fun CampClock(vm: AppViewModel, close: () -> Unit) {
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val st = status?.takeIf { fresh }
    val sun by vm.sun.collectAsStateWithLifecycle()
    val t = st?.timeUtcMs
    var intensity by remember { mutableIntStateOf(1) }
    val ink = Color(0xFFFF4631).copy(alpha = listOf(.40f,.72f,1f)[intensity])
    BackHandler(onBack = close)
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { } }
        .safeDrawingPadding().testTag("camp-clock")) {
        Column(Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()).padding(vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("НОЧЛЕГ  ·  ДЕМО", color = ink, letterSpacing = 2.sp, style = MaterialTheme.typography.labelLarge)
            Text(t?.let { Fmt.time(it) } ?: "–:–", Modifier.clickable(onClickLabel = "Яркость цифр") {
                intensity = (intensity + 1) % 3
            }.padding(vertical = 8.dp), color = ink, fontFamily = FontFamily.Monospace, fontSize = 74.sp, maxLines = 1)
            val temp = st?.env?.tempRaw?.takeIf { it.isFinite() }?.let { Fmt.num(it) + " °C" }
            val battery = st?.power?.takeIf { it.batteryKnown && it.percent in 0..100 }?.let { "${it.percent} %" }
            Text(listOfNotNull(temp, battery).joinToString("   ·   ").ifBlank { "Ждём замеры" },
                color = ink, style = MaterialTheme.typography.headlineSmall)
            t?.let { sun?.next(SunSchedule.Kind.SUNRISE, it) }?.let {
                Text("Восход в " + Fmt.time(it.timeMs), Modifier.padding(top = 20.dp), color = ink)
            }
        }
        IconButton(close, Modifier.align(Alignment.TopEnd)) { Icon(Icons.Filled.Close, "Закрыть часы", tint = ink) }
    }
}

private val pixelTabs = listOf(
    intArrayOf(16,56,108,198,387,130,186,170,238),
    intArrayOf(6,206,314,298,298,298,314,230,192),
    intArrayOf(256,257,259,294,364,408,272,256,511),
    intArrayOf(56,68,124,130,387,443,387,130,254),
    intArrayOf(84,254,214,387,443,387,214,254,84),
)

@Composable
internal fun PixelTab(index: Int, tint: Color, on: Boolean) {
    Canvas(Modifier.size(22.dp)) {
        val step = size.minDimension / 9
        if (on) drawCircle(tint.copy(alpha = .09f), step * 6f)
        pixelTabs[index].forEachIndexed { y, row ->
            for (x in 0..8) if (row and (1 shl (8-x)) != 0) {
                drawRect(tint, Offset(x * step, y * step), Size(step + .1f, step + .1f))
            }
        }
    }
}
