package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.*
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong

internal enum class MomentKind(val icon: ImageVector, val color: Color) {
    PACE(Icons.Filled.Timer, Palette.Good),
    WALK(Icons.AutoMirrored.Filled.DirectionsWalk, Palette.Geo),
    REST(Icons.Filled.LocalCafe, Palette.Warn),
    PEAK(Icons.Filled.Terrain, Palette.Altitude),
    COLD(Icons.Filled.AcUnit, Palette.Geo),
    ASCENT(Icons.Filled.Hiking, Palette.Altitude),
    SUNRISE(Icons.Filled.WbTwilight, Palette.Warn),
    SUNSET(Icons.Filled.WbTwilight, Palette.Temp),
}

internal data class HikeMoment(val time: Long, val label: String, val value: String, val kind: MomentKind)

internal fun HikeReview.timeAtDistance(distance: Double): Long? {
    var covered = 0.0
    for (sample in activitySamples()) {
        if (sample.meters <= 0) continue
        if (covered + sample.meters >= distance) {
            val part = ((distance - covered) / sample.meters).coerceIn(0.0, 1.0)
            return sample.startMs + ((sample.endMs - sample.startMs) * part).roundToLong()
        }
        covered += sample.meters
    }
    return null
}

internal fun hikeMoments(review: HikeReview, data: HikeMeasurementData, sun: SunSchedule?): List<HikeMoment> = buildList {
    val samples = review.activitySamples()
    var last = Long.MIN_VALUE
    var run = 0.0
    var longest = 0.0
    var finish = 0L

    for (s in samples) {
        if (s.startMs != last) {
            run = 0.0
        }
        run = if (s.meters > 0) run + s.meters else 0.0
        if (run > longest) { longest = run; finish = s.endMs }
        last = s.endMs
    }
    review.fastestKilometer?.let { (i, pace) ->
        review.timeAtDistance((i + 1) * 1000.0)?.let {
            add(HikeMoment(it, "Лучший км · №${i + 1}", "${Fmt.pace(pace)} мин/км", MomentKind.PACE))
        }
    }
    if (longest >= 100) add(HikeMoment(finish, "Без остановок", "${Fmt.num(longest / 1000, 2)} км", MomentKind.WALK))
    review.stops.maxByOrNull { it.endMs - it.startMs }?.let {
        add(HikeMoment(it.startMs, "Самый долгий привал", Fmt.duration(it.endMs - it.startMs).removeSuffix(" 00 мин"), MomentKind.REST))
    }
    review.altitude.samples.maxByOrNull { it.second }?.takeIf { it.second >= 3 }?.let {
        add(HikeMoment(it.first, "Высшая точка", "${Fmt.signed(it.second, 0)} м", MomentKind.PEAK))
    }
    data.measurements.firstOrNull { it.kind == HikeMeasurementKind.TEMPERATURE }?.points?.minByOrNull { it.second }?.let {
        add(HikeMoment(it.first, "Холоднее всего", "${Fmt.num(it.second)} °C", MomentKind.COLD))
    }
    review.altitude.longestClimb?.let { add(HikeMoment(it.endMs, "Самый долгий подъём", "+${Fmt.num(it.gain, 0)} м", MomentKind.ASCENT)) }
    sun?.events?.filter { it.timeMs in review.startMs..review.endMs }?.forEach {
        when (it.kind) {
            SunSchedule.Kind.SUNSET -> add(HikeMoment(it.timeMs, "Закат", "≈ ${Fmt.time(it.timeMs)}", MomentKind.SUNSET))
            SunSchedule.Kind.SUNRISE -> add(HikeMoment(it.timeMs, "Восход", "≈ ${Fmt.time(it.timeMs)}", MomentKind.SUNRISE))
            else -> Unit
        }
    }
}

@Composable
internal fun MomentsPanel(moments: List<HikeMoment>, hasMap: Boolean, seek: (Long) -> Unit) {
    if (moments.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val shown = remember(moments, expanded) {
        moments.take(if (expanded) moments.size else 4).sortedBy { it.time }
    }
    val zone = ZoneId.systemDefault()
    fun day(m: HikeMoment) = Instant.ofEpochMilli(m.time).atZone(zone).toLocalDate()
    val severalDays = day(shown.first()) != day(shown.last())
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text("Моменты похода", Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
        shown.forEachIndexed { index, m ->
            val accent = m.kind.color
            val sun = m.kind == MomentKind.SUNSET || m.kind == MomentKind.SUNRISE
            val caption = when {
                sun -> Fmt.dayMonth(m.time)
                severalDays -> "${Fmt.dayMonth(m.time)} · ${Fmt.time(m.time)}"
                else -> Fmt.time(m.time)
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp)
                    .then(if (hasMap) Modifier.clickable(role = Role.Button, onClickLabel = "Показать на карте") { seek(m.time) } else Modifier)
                    .drawBehind {
                        val x = 17.dp.toPx()
                        val gap = 17.dp.toPx()
                        if (index > 0) drawLine(Palette.Outline, Offset(x, 0f), Offset(x, center.y - gap), 1.dp.toPx())
                        if (index < shown.lastIndex) drawLine(Palette.Outline, Offset(x, center.y + gap), Offset(x, size.height), 1.dp.toPx())
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(34.dp).background(accent.copy(alpha = .09f), CircleShape)
                    .border(1.dp, accent.copy(alpha = .38f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(m.kind.icon, null, Modifier.size(19.dp), tint = accent)
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(m.label, color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
                    Text(caption, color = Palette.TextDim, style = MaterialTheme.typography.labelSmall)
                }
                Text(m.value, Modifier.widthIn(max = 112.dp), color = accent, textAlign = TextAlign.End,
                    style = MaterialTheme.typography.titleSmall)
                if (hasMap) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.TextDim)
            }
        }
        if (moments.size > 4) {
            HorizontalDivider(color = Palette.Outline)
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                Text(if (expanded) "Свернуть" else "Все моменты (${moments.size})", color = Palette.Geo)
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = Palette.Geo)
            }
        }
    }
}

internal fun comparison(h: HikeSummary, history: List<HikeSummary>): List<String> = buildList {
    fun HikeSummary.valid() = !demo && phase == HikeStateMsg.ENDED && points > 0 && km.isFinite() && km >= 0
    if (!h.valid()) return@buildList
    val prior = history.filter { it.valid() && it.startMs < h.startMs && (it.completedAtMs ?: it.endMs) <= h.startMs }
    if (prior.isEmpty()) return@buildList
    val best = prior.maxOf { it.km }
    if (h.km > best) add("Рекорд расстояния · раньше ${Fmt.num(best)} км")
    else add("По расстоянию · ${1 + prior.count { it.km > h.km }} из ${prior.size + 1}")
    if (prior.size >= 2) {
        val delta = h.km - prior.map { it.km }.average()
        if (kotlin.math.abs(delta) >= .1) add("${Fmt.signed(delta, 1)} км к среднему расстоянию")
    }
    fun season(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).plusMonths(1).let {
        it.year to (it.monthValue - 1) / 3
    }
    val cold = prior.filter { season(it.startMs) == season(h.startMs) }.map { it.tempMin }.filter { it.isFinite() }.minOrNull()
    if (cold != null && h.tempMin.isFinite() && h.tempMin < cold) add("Минимум сезона · ${Fmt.num(h.tempMin)} °C")
}

@Composable
internal fun ComparePanel(vm: AppViewModel, hike: HikeSummary) {
    val history by vm.hikes.collectAsStateWithLifecycle()
    val selected by vm.achievementHikes.collectAsStateWithLifecycle()
    val rows = remember(history, selected, hike) {
        val included = selected.map { it.device to it.hike }.toSet()
        comparison(hike, history.orEmpty().filter { it.device to it.hike in included })
    }
    if (rows.isEmpty()) return
    Column(Modifier.fillMaxWidth().readingPanelSurface(accent = Palette.Warn).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Сравнение с прошлыми походами", style = MaterialTheme.typography.titleSmall, color = Palette.Warn)
        rows.forEach { Text(it, color = Palette.Text, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
internal fun HikeBadges(vm: AppViewModel, hike: HikeSummary) {
    val history by vm.hikes.collectAsStateWithLifecycle()
    val progress by vm.achievements.progress.collectAsStateWithLifecycle()
    val selected by vm.achievementHikes.collectAsStateWithLifecycle()
    val badges by produceState(emptyList<String>(), history, selected, progress, hike) {
        val included = selected.map { it.device to it.hike }.toSet()
        val prior = history.orEmpty().filter {
            it.phase == HikeStateMsg.ENDED && !it.demo && it.startMs < hike.startMs &&
                (it.completedAtMs ?: it.endMs) <= hike.startMs
        }.map { it.device to it.hike }.toSet().intersect(included)
        value = withContext(Dispatchers.Default) { vm.achievements.crossedBy(hike.device to hike.hike, prior) }
    }
    if (badges.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().readingPanelSurface(accent = Palette.Warn).padding(12.dp)) {
            Text("Достижения по итогам похода", color = Palette.Warn, style = MaterialTheme.typography.titleSmall)
            badges.forEach { Text(it, Modifier.padding(top = 6.dp), color = Palette.Text) }
        }
    }
}
