package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.Source
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.fittedLabel
import com.vabugeode.app.ui.components.quietClick
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun CampClockButton(vm: AppViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(
        onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(6.dp),
    ) {
        Icon(Icons.Filled.NightlightRound, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Ночлег")
    }
    if (!open) return
    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        val status by vm.repo.status.collectAsStateWithLifecycle()
        val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
        val link by vm.repo.link.collectAsStateWithLifecycle()
        val source by vm.link.source.collectAsStateWithLifecycle()
        val sun by vm.sun.collectAsStateWithLifecycle()
        val owner = LocalLifecycleOwner.current
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        // No wake lock or extra BLE reads. Keep local time useful while the device sleeps.
        LaunchedEffect(owner) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    now = System.currentTimeMillis()
                    delay(60_000L - now % 60_000L)
                }
            }
        }
        CampClockFace(campReadings(now, status, link == LinkState.CONNECTED && fresh,
            source == Source.EMULATOR, sun)) { open = false }
    }
}

internal data class CampReadings(
    val time: Long, val demo: Boolean, val temperature: Double?, val battery: Int?, val sunrise: Long?,
)

internal fun campReadings(
    now: Long, status: DeviceStatus?, live: Boolean, demo: Boolean, sun: SunSchedule?,
): CampReadings {
    val st = status?.takeIf { live }
    val synced = st?.takeIf { it.timeUtcMs > 0 && it.timeSynced != false }
    val time = if (demo) synced?.timeUtcMs ?: now else now
    val sunrise = if (synced != null && !synced.gps.spoof && !synced.gps.recovering)
        sun?.next(SunSchedule.Kind.SUNRISE, time)?.timeMs else null
    return CampReadings(
        time, demo, st?.env?.tempRaw?.takeIf(Double::isFinite),
        st?.power?.takeIf { it.batteryKnown && it.percent in 0..100 }?.percent, sunrise,
    )
}

@Composable
internal fun CampClockFace(readings: CampReadings, close: () -> Unit) {
    var level by rememberSaveable { mutableIntStateOf(1) }
    val ink = Color(0xFFFF4631).copy(alpha = when (level) { 0 -> .45f; 1 -> .72f; else -> 1f })
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().testTag("camp-clock")) {
        Column(
            Modifier.align(Alignment.Center).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 56.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(if (readings.demo) "НОЧЛЕГ  ·  ДЕМО" else "НОЧЛЕГ", color = ink,
                letterSpacing = 2.sp, style = MaterialTheme.typography.labelLarge)
            val clock = Fmt.time(readings.time)
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = 84.sp, lineHeight = 100.sp, fontFamily = FontFamily.Monospace)
                Text(clock, Modifier.testTag("camp-time").semantics {
                    stateDescription = "Яркость ${level + 1} из 3"
                }.quietClick("Изменить яркость цифр") { level = (level + 1) % 3 }.padding(vertical = 8.dp),
                    color = ink, style = fittedLabel(clock, style, constraints.maxWidth), maxLines = 1)
            }
            val row = listOfNotNull(readings.temperature?.let { Fmt.num(it) + " °C" },
                readings.battery?.let { "$it %" }).joinToString("   ·   ")
            if (row.isNotBlank()) Text(row, color = ink, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.headlineSmall)
            readings.sunrise?.let {
                Text("Восход в " + Fmt.time(it), Modifier.padding(top = 20.dp),
                    color = ink, textAlign = TextAlign.Center)
            }
        }
        IconButton(close, Modifier.align(Alignment.TopEnd)) {
            Icon(Icons.Filled.Close, "Закрыть часы", tint = ink)
        }
    }
}
