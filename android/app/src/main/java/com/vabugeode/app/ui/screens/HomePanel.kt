package com.vabugeode.app.ui.screens

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.cadencePerMinute
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.frameAction
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette

/** The ordered selection only affects the folded panel. Keep every detail accessible. */
internal fun homePinOrder(raw: String?, available: List<String>): List<String> {
    val valid = raw.orEmpty().split('|').filter { it in available }.distinct()
    return valid.ifEmpty { listOf("Высота", "Набор", "Скорость").filter { it in available }.ifEmpty { available } }
}

@Composable
internal fun homePanelPreferences(): SharedPreferences {
    val context = LocalContext.current
    return remember(context) { context.getSharedPreferences("home-panel", 0) }
}

@Composable
internal fun homePins(
    titles: List<String>, editing: Boolean, onClose: (saved: Boolean) -> Unit,
): List<String> {
    val prefs = homePanelPreferences()
    var selected by remember(titles, prefs) {
        mutableStateOf(homePinOrder(prefs.all["tiles"] as? String, titles))
    }
    if (editing) {
        var draft by rememberSaveable { mutableStateOf(ArrayList(selected)) }
        AlertDialog(
            onDismissRequest = { onClose(false) },
            title = { Text("Моя панель", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Выбери показатели по порядку. Остальные останутся в деталях.",
                        style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
                    Spacer(Modifier.height(6.dp))
                    for (title in titles) {
                        val index = draft.indexOf(title)
                        val pinned = index >= 0
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(pinned, role = Role.Checkbox) {
                                    draft = ArrayList(if (it) draft + title else draft - title)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(if (pinned) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = null, modifier = Modifier.size(21.dp),
                                tint = if (pinned) Palette.Sunrise else Palette.TextFaint)
                            Text(title, Modifier.weight(1f), color = if (pinned) Palette.Text else Palette.TextDim,
                                style = MaterialTheme.typography.titleMedium)
                            if (pinned) Text("${index + 1}", color = Palette.Sunrise, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { onClose(false) }) { Text("Отмена") } },
            confirmButton = {
                TextButton(enabled = draft.isNotEmpty(), onClick = {
                    selected = draft.toList()
                    prefs.edit().putString("tiles", selected.joinToString("|")).apply()
                    onClose(true)
                }) { Text("Готово") }
            },
        )
    }
    return selected
}

@Composable
internal fun HomeHeaderButtons(onPins: () -> Unit, onFocus: (() -> Unit)?) {
    IconButton(onClick = onPins, modifier = Modifier.testTag("home-pins")) {
        Icon(Icons.Default.Star, "Моя панель", Modifier.size(20.dp), tint = Palette.Sunrise)
    }
    if (onFocus != null) {
        IconButton(onClick = onFocus, modifier = Modifier.testTag("home-focus")) {
            Icon(Icons.Default.CenterFocusStrong, "Ритм шага", Modifier.size(21.dp), tint = Palette.Geo)
        }
    }
}

@Composable
internal fun HomeFocusExit(onExit: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).readingPanelSurface()
            .testTag("home-focus-close").frameAction(Palette.Geo, "Вернуться к показателям", onClick = onExit),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.FullscreenExit, null, Modifier.size(21.dp), tint = Palette.Geo)
        Text("Все показатели", color = Palette.Geo, style = MaterialTheme.typography.titleMedium)
    }
}

internal fun nextCadenceTarget(target: Int) = when (target) {
    80 -> 100
    100 -> 120
    120 -> 140
    else -> 80
}

/** Latest measured cadence in each 30 s bin, using the same pause and continuity
 * rules as the Steps tile. Long gaps stay empty, a real stop is drawn at zero. */
internal fun homeCadenceTrace(
    track: List<TrackPoint>, start: Long?, now: Long, current: Int?,
): List<Int?> {
    val result = MutableList<Int?>(20) { null }
    result[result.lastIndex] = current
    if (start == null) return result
    var lastBin = 0
    for (i in track.indices.reversed()) {
        val point = track[i]
        if (point.tsUtcMs > now) continue
        val elapsed = now - point.tsUtcMs
        if (point.tsUtcMs < start || elapsed >= 600_000L) break
        val bin = (elapsed / 30_000L).toInt()
        if (bin <= lastBin) continue
        lastBin = bin
        result[result.lastIndex - bin] = cadencePerMinute(track.subList(0, i + 1), start, point.tsUtcMs, point.steps)
    }
    return result
}

/** Compare a measured cadence with a local reference. No setting is sent to the device. */
@Composable
internal fun HomeFocus(
    distanceKm: Double?, elapsed: String, temperature: Double, history: List<Int?>, glance: Modifier,
    onExit: (() -> Unit)? = null, motion: @Composable () -> Unit,
) {
    val prefs = homePanelPreferences()
    var target by remember(prefs) {
        mutableIntStateOf((prefs.all["cadence"] as? Int)?.takeIf { it in 80..140 step 20 } ?: 100)
    }
    val cadence = history.lastOrNull()
    Column(Modifier.fillMaxWidth().testTag("home-walk"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).then(glance)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("ПРОЙДЕНО", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    Text(elapsed, Modifier.weight(1.4f, fill = false), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                }
                HikeDisplayValue(distanceKm?.let { Fmt.num(it, 2) } ?: "—", "00,00", false, if (distanceKm != null) "км" else "")
            }
            if (onExit != null) {
                IconButton(onClick = onExit, modifier = Modifier.testTag("home-focus-close")) {
                    Icon(Icons.Default.FullscreenExit, "Все показатели", Modifier.size(24.dp), tint = Palette.Geo)
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).testTag("home-cadence")
                .frameAction(Palette.Altitude, "Изменить ориентир шагов в минуту") {
                    target = nextCadenceTarget(target)
                    prefs.edit().putInt("cadence", target).apply()
                }.padding(vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("${cadence ?: "—"} шаг/мин", Modifier.weight(1.25f), color = Palette.Altitude,
                    style = MaterialTheme.typography.titleMedium)
                Text("Цель $target", Modifier.weight(1f, fill = false), color = Palette.Sunrise,
                    style = MaterialTheme.typography.labelLarge)
                Icon(Icons.Default.SwapHoriz, null, tint = Palette.TextDim, modifier = Modifier.size(17.dp))
            }
            Canvas(Modifier.fillMaxWidth().height(62.dp)) {
                if (history.isEmpty()) return@Canvas
                val stride = size.width / history.size
                val maximum = maxOf(160f, (history.maxOf { it ?: 0 }) * 1.1f)
                val width = stride * .69f
                val corner = CornerRadius(1.7.dp.toPx())
                for ((i, rate) in history.withIndex()) {
                    val left = (i + .5f) * stride - width / 2
                    if (rate == null) {
                        drawCircle(Palette.TextFaint, 1.dp.toPx(), Offset(left + width / 2, size.height - 1.dp.toPx()))
                    } else {
                        val h = maxOf(2.dp.toPx(), size.height * rate / maximum)
                        val color = when {
                            i == history.lastIndex -> Palette.Text
                            rate >= target -> Palette.Altitude
                            else -> Palette.Geo
                        }
                        drawRoundRect(color, Offset(left, size.height - h), Size(width, h), corner,
                            alpha = if (i == history.lastIndex) 1f else .77f)
                    }
                }
                val y = size.height * (1f - target / maximum)
                drawLine(Palette.Bg.copy(alpha = .8f), Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
                drawLine(Palette.Sunrise, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                drawCircle(Palette.Sunrise, 2.dp.toPx(), Offset(1.dp.toPx(), y))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("−10 мин", color = Palette.TextDim, style = MaterialTheme.typography.labelSmall)
                Text("Сейчас", color = Palette.TextDim, style = MaterialTheme.typography.labelSmall)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sensor: @Composable () -> Unit = {
                val temp = temperature.takeIf { it.isFinite() }?.let { Fmt.signed(it).removePrefix("+") + "°" } ?: "—"
                Text(temp, color = if (temperature < 2) Palette.Cold else Palette.Temp,
                    style = MaterialTheme.typography.headlineMedium)
            }
            if (maxWidth / LocalDensity.current.fontScale < 220.dp) {
                Column { motion(); sensor() }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { motion() }
                    sensor()
                }
            }
        }
    }
}
