package com.vabugeode.app.ui.screens

import androidx.compose.foundation.clickable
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

internal data class HikeMoment(val time: Long, val label: String, val value: String)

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
    var covered = 0.0
    val broken = mutableSetOf<Int>()
    for (s in samples) {
        if (s.startMs != last) {
            if (covered % 1000.0 > 0) broken += (covered / 1000).toInt()
            run = 0.0
        }
        run = if (s.meters > 0) run + s.meters else 0.0
        if (run > longest) { longest = run; finish = s.endMs }
        covered += s.meters
        last = s.endMs
    }
    (0 until (covered / 1000).toInt()).asSequence().filterNot { it in broken }
        .mapNotNull { i -> review.kilometer(i).seconds?.let { i to it } }
        .minByOrNull { it.second }?.let { (i, pace) ->
            review.timeAtDistance((i + 1) * 1000.0)?.let {
                add(HikeMoment(it, "Лучший км · ${i + 1}-й", "${Fmt.pace(pace)} мин/км"))
            }
        }
    if (longest >= 100) add(HikeMoment(finish, "Без остановок", "${Fmt.num(longest / 1000, 2)} км"))
    review.stops.maxByOrNull { it.endMs - it.startMs }?.let {
        add(HikeMoment(it.startMs, "Самый долгий привал", Fmt.duration(it.endMs - it.startMs)))
    }
    review.altitude.samples.maxByOrNull { it.second }?.takeIf { it.second >= 3 }?.let {
        add(HikeMoment(it.first, "Выше старта", "${Fmt.signed(it.second, 0)} м"))
    }
    data.measurements.firstOrNull { it.kind == HikeMeasurementKind.TEMPERATURE }?.points?.minByOrNull { it.second }?.let {
        add(HikeMoment(it.first, "Холоднее всего", "${Fmt.num(it.second)} °C"))
    }
    review.altitude.longestClimb?.let { add(HikeMoment(it.endMs, "Самый долгий подъём", "+${Fmt.num(it.gain, 0)} м")) }
    sun?.events?.filter { it.timeMs in review.startMs..review.endMs }?.forEach {
        if (it.kind == SunSchedule.Kind.SUNSET || it.kind == SunSchedule.Kind.SUNRISE)
            add(HikeMoment(it.timeMs, if (it.kind == SunSchedule.Kind.SUNSET) "Закат" else "Восход", "≈ ${Fmt.time(it.timeMs)}"))
    }
}

@Composable
internal fun MomentsPanel(moments: List<HikeMoment>, hasMap: Boolean, seek: (Long) -> Unit) {
    if (moments.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text("Моменты похода", Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
        moments.take(if (expanded) moments.size else 4).sortedBy { it.time }.forEach { m ->
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clickable(enabled = hasMap, onClickLabel = "На карте") { seek(m.time) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(Fmt.time(m.time), color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
                Text(m.label, Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
                Text(m.value, color = Palette.Geo, style = MaterialTheme.typography.labelLarge)
                if (hasMap) Text("›", color = Palette.TextDim)
            }
        }
        if (moments.size > 4) TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Свернуть" else "Все моменты (${moments.size})")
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
