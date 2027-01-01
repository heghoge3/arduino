package com.vabugeode.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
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
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.PanelDisclosure
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

internal enum class MomentKind(val color: Color) {
    START(Palette.Good),
    FINISH(Palette.Text),
    FAR(Palette.Geo),
    RETURN(Palette.Good),
    PACE(Palette.Good),
    FIVE(Palette.Good),
    WALK(Palette.Geo),
    REST(Palette.Warn),
    CAMP(Palette.Warn),
    PEAK(Palette.Altitude),
    LOW(Palette.Altitude),
    COLD(Palette.Geo),
    WARM(Palette.Temp),
    HUMIDITY(Palette.Humidity),
    PRESSURE(Palette.Pressure),
    ASCENT(Palette.Altitude),
    DESCENT(Palette.Altitude),
    SUNRISE(Palette.Warn),
    SUNSET(Palette.Temp),
}

internal data class HikeMoment(
    val time: Long, val label: String, val value: String, val kind: MomentKind, val hasPosition: Boolean = true,
    val since: Long? = null,
)

private val MomentKind.boundary get() = this == MomentKind.START || this == MomentKind.FINISH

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

private data class Extremes(val low: Pair<Long, Double>?, val high: Pair<Long, Double>?)

// A record needs a neighbouring sample in the same continuous recording.
// If an isolated point beats it, do not promote the runner-up to a record.
private fun extremes(
    points: List<Pair<Long, Double>>, breaks: Set<Long>, digits: Int,
    valid: ClosedFloatingPointRange<Double>? = null,
): Extremes? {
    var low: Pair<Long, Double>? = null
    var high: Pair<Long, Double>? = null
    var min = Double.POSITIVE_INFINITY
    var max = Double.NEGATIVE_INFINITY
    fun include(point: Pair<Long, Double>) {
        if (point.second < (low?.second ?: Double.POSITIVE_INFINITY)) low = point
        if (point.second > (high?.second ?: Double.NEGATIVE_INFINITY)) high = point
    }
    var previous: Pair<Long, Double>? = null
    for (point in points) {
        val (time, value) = point
        if (!value.isFinite() || valid != null && value !in valid) {
            previous = null
            continue
        }
        min = minOf(min, value)
        max = maxOf(max, value)
        if (previous != null && time !in breaks && time - previous.first in 1..MAX_SAMPLE_GAP_MS) {
            include(previous)
            include(point)
        }
        previous = point
    }
    val a = low ?: return null
    val b = high ?: return null
    if (Fmt.num(a.second, digits) == Fmt.num(b.second, digits)) return null
    return Extremes(a.takeIf { it.second == min }, b.takeIf { it.second == max })
}

private val shortDayTime = DateTimeFormatter.ofPattern("dd.MM HH:mm", Locale.ROOT)
private val clockWithOffset = DateTimeFormatter.ofPattern("HH:mm xxx", Locale.ROOT)

internal fun stretchCaption(start: Long, end: Long, severalDays: Boolean, zone: ZoneId): String {
    val begin = Instant.ofEpochMilli(start).atZone(zone)
    val finish = Instant.ofEpochMilli(end).atZone(zone)
    if (begin.toLocalDate() != finish.toLocalDate())
        return "${begin.format(shortDayTime)}\n${finish.format(shortDayTime)}"
    // The local clock can run backwards during the autumn change of time.
    if (begin.offset != finish.offset)
        return "${begin.format(clockWithOffset)}\n${finish.format(clockWithOffset)}"
    val span = "${Fmt.time(start, zone)}–${Fmt.time(end, zone)}"
    return if (severalDays) "${Fmt.dayMonth(end, zone)} · $span" else span
}

// A replay line is visible only after its first point. Do not send a tap
// to the last known position before a gap or to a synthetic line.
private fun HikeReplay?.locatedAt(time: Long, gpsOnly: Boolean = false) =
    this?.lines?.any { line ->
        (line.source == PositionSource.GPS || !gpsOnly && line.source == PositionSource.PDR) &&
            line.points.size >= 2 && time > line.points.first().tsMs && time <= line.points.last().tsMs
    } == true

internal fun FastFive.moment(route: HikeReplay?): HikeMoment {
    val located = route.locatedAt(endMs, gpsOnly = true)
    val seconds = (elapsedMs + 500) / 1000
    val time = if (seconds >= 3600) Fmt.duration(seconds * 1000)
        else "${seconds / 60} мин ${(seconds % 60).toString().padStart(2, '0')} с"
    return HikeMoment(endMs, "Лучшие 5 км", time, MomentKind.FIVE, located, startMs)
}

internal fun hikeMoments(
    review: HikeReview, data: HikeMeasurementData, sun: SunSchedule?, track: List<TrackPoint> = emptyList(),
    route: HikeReplay? = null,
): List<HikeMoment> = buildList {
    add(HikeMoment(review.startMs, "Старт", "", MomentKind.START))
    hikeLandmarks(track, review.startMs, review.endMs)?.let { route ->
        route.farthestMs?.let {
            val distance = if (route.metersFromStart < 1000) "${Fmt.num(route.metersFromStart, 0)} м"
                else "${Fmt.num(route.metersFromStart / 1000, 2)} км"
            add(HikeMoment(it, "Дальше всего от старта", distance, MomentKind.FAR))
        }
        route.returnMs?.let { add(HikeMoment(it, "Снова у старта", "≤ 50 м", MomentKind.RETURN)) }
    }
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
            add(HikeMoment(it, "Лучший км · №${i + 1}", "${Fmt.pace(pace)} мин/км", MomentKind.PACE, route.locatedAt(it)))
        }
    }
    review.fastFive()?.let { add(it.moment(route)) }
    if (longest >= 100) add(HikeMoment(finish, "Без остановок", "${Fmt.num(longest / 1000, 2)} км", MomentKind.WALK, route.locatedAt(finish)))
    val longestStop = review.stops.maxByOrNull { it.endMs - it.startMs }
    for (stop in review.stops) {
        val best = stop === longestStop
        add(HikeMoment(
            stop.startMs, if (best) "Самый долгий привал" else "Привал",
            Fmt.duration(stop.endMs - stop.startMs).removeSuffix(" 00 мин"),
            if (best) MomentKind.REST else MomentKind.CAMP, hasPosition = stop.position != null,
        ))
    }
    val heights = extremes(review.altitude.samples, review.altitude.breaks, 0)
    heights?.high?.takeIf { it.second >= 3 }?.let {
        add(HikeMoment(it.first, "Высшая точка", "${Fmt.signed(it.second, 0)} м", MomentKind.PEAK))
    }
    heights?.low?.takeIf { it.second <= -3 }?.let {
        add(HikeMoment(it.first, "Низшая точка", "${Fmt.signed(it.second, 0)} м", MomentKind.LOW))
    }
    val restarts = data.bands.filter { it.restart }.mapTo(mutableSetOf()) { it.endMs }
    fun observations(kind: HikeMeasurementKind, valid: ClosedFloatingPointRange<Double>): Extremes? {
        val measurement = data.measurements.firstOrNull { it.kind == kind } ?: return null
        return extremes(measurement.points, restarts + measurement.breaks, kind.digits, valid)
    }
    // Use the same plausible sensor ranges as chartInsight.
    val temperatures = observations(HikeMeasurementKind.TEMPERATURE, -60.0..85.0)
    temperatures?.low?.let {
        add(HikeMoment(it.first, "Холоднее всего", "${Fmt.num(it.second)} °C", MomentKind.COLD))
    }
    temperatures?.high?.let {
        add(HikeMoment(it.first, "Теплее всего", "${Fmt.num(it.second)} °C", MomentKind.WARM))
    }
    observations(HikeMeasurementKind.HUMIDITY, 1.0..100.0)?.high?.let {
        add(HikeMoment(it.first, "Пик влажности", "${Fmt.num(it.second, 0)} %", MomentKind.HUMIDITY))
    }
    observations(HikeMeasurementKind.PRESSURE, 300.0..1100.0)?.low?.let {
        add(HikeMoment(it.first, "Минимум давления", "${Fmt.num(it.second)} гПа", MomentKind.PRESSURE))
    }
    review.altitude.longestClimb?.let { add(HikeMoment(it.endMs, "Самый долгий подъём", "+${Fmt.num(it.gain, 0)} м", MomentKind.ASCENT)) }
    review.altitude.longestDescent?.let {
        add(HikeMoment(it.endMs, "Самый долгий спуск", "${Fmt.signed(-it.drop, 0)} м", MomentKind.DESCENT))
    }
    sun?.events?.filter { it.timeMs in review.startMs..review.endMs }?.forEach {
        when (it.kind) {
            SunSchedule.Kind.SUNSET -> add(HikeMoment(it.timeMs, "Закат", "≈ ${Fmt.time(it.timeMs)}", MomentKind.SUNSET))
            SunSchedule.Kind.SUNRISE -> add(HikeMoment(it.timeMs, "Восход", "≈ ${Fmt.time(it.timeMs)}", MomentKind.SUNRISE))
            else -> Unit
        }
    }
    add(HikeMoment(review.endMs, "Финиш", "", MomentKind.FINISH))
}

private enum class MomentTopic { ROUTE, MOVEMENT, REST, TERRAIN, WEATHER, SUN }

private val MomentKind.topic get() = when (this) {
    MomentKind.START, MomentKind.FINISH, MomentKind.FAR, MomentKind.RETURN -> MomentTopic.ROUTE
    MomentKind.PACE, MomentKind.FIVE, MomentKind.WALK -> MomentTopic.MOVEMENT
    MomentKind.REST, MomentKind.CAMP -> MomentTopic.REST
    MomentKind.PEAK, MomentKind.LOW, MomentKind.ASCENT, MomentKind.DESCENT -> MomentTopic.TERRAIN
    MomentKind.COLD, MomentKind.WARM, MomentKind.HUMIDITY, MomentKind.PRESSURE -> MomentTopic.WEATHER
    MomentKind.SUNRISE, MomentKind.SUNSET -> MomentTopic.SUN
}

private const val MOMENT_LIMIT = 4

private val momentOrder = compareBy<HikeMoment> { it.time }.thenBy {
    when (it.kind) {
        MomentKind.START -> -1
        MomentKind.FINISH -> 1
        else -> 0
    }
}

internal fun visibleHikeMoments(all: List<HikeMoment>, expanded: Boolean): List<HikeMoment> {
    if (expanded) return all.sortedWith(momentOrder)
    val (bounds, events) = all.partition { it.kind.boundary }
    if (events.size <= MOMENT_LIMIT) return all.sortedWith(momentOrder)
    val moments = events.filterNot { it.kind == MomentKind.PRESSURE }
    // Keep both ends of the trip outside the four highlights.
    val selected = listOf(MomentKind.REST, MomentKind.FAR, MomentKind.RETURN, MomentKind.CAMP)
        .mapNotNullTo(mutableListOf()) { kind -> moments.firstOrNull { it.kind == kind } }
    if (selected.isEmpty()) selected += moments.first()
    // Spread the preview across the walk. For example, a summit, the end of
    // an ascent and the lowest pressure can all be the very same instant.
    while (selected.size < MOMENT_LIMIT) {
        val taken = selected.map { it.time / 60_000 }
        // Give a topic with a single remaining time a chance before one with
        // several alternatives claims that same minute.
        val options = moments.filter { it.time / 60_000 !in taken }.groupBy { it.kind.topic }
            .mapValues { (_, rows) -> rows.distinctBy { it.time / 60_000 }.size }
        val priority = compareBy<HikeMoment> { m -> selected.none { it.kind == m.kind } }
            .thenBy { m -> m.time / 60_000 !in taken }
            .thenBy { m -> selected.none { it.kind.topic == m.kind.topic } }
            .thenByDescending { options[it.kind.topic] ?: 0 }
            .thenBy { m -> selected.minOf { abs(it.time - m.time) } }
        val next = moments.asSequence().filterNot { it in selected }.maxWithOrNull(priority) ?: break
        selected += next
    }
    return (bounds + selected).sortedWith(momentOrder)
}

@Composable
internal fun MomentsPanel(moments: List<HikeMoment>, hasMap: Boolean, seek: (Long) -> Unit) {
    if (moments.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val shown = remember(moments, expanded) {
        visibleHikeMoments(moments, expanded)
    }
    val zone = ZoneId.systemDefault()
    fun day(m: HikeMoment) = Instant.ofEpochMilli(m.time).atZone(zone).toLocalDate()
    val severalDays = day(shown.first()) != day(shown.last())
    val stacked = LocalConfiguration.current.screenWidthDp < 350 || LocalDensity.current.fontScale > 1.25f
    val expandable = remember(moments) { moments.count { !it.kind.boundary } > MOMENT_LIMIT }
    Column(Modifier.fillMaxWidth().testTag("hike-moments").readingPanelSurface().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text("Моменты похода", Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
        shown.forEachIndexed { index, m ->
            val accent = m.kind.color
            val boundary = m.kind.boundary
            val interactive = hasMap && m.hasPosition
            val sun = m.kind == MomentKind.SUNSET || m.kind == MomentKind.SUNRISE
            val caption = when {
                m.since != null -> stretchCaption(m.since, m.time, severalDays, zone)
                sun -> Fmt.dayMonth(m.time)
                severalDays -> "${Fmt.dayMonth(m.time)} · ${Fmt.time(m.time)}"
                else -> Fmt.time(m.time)
            }
            val mapLabel = if (m.kind == MomentKind.FIVE) "Финиш лучших 5 км на карте" else "Показать на карте"
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (boundary) 48.dp else 60.dp)
                    .then(if (interactive) Modifier.quietClick(mapLabel) { seek(m.time) } else Modifier)
                    .drawBehind {
                        val x = 17.dp.toPx()
                        val gap = 17.dp.toPx()
                        if (index > 0) drawLine(Palette.Outline, Offset(x, 0f), Offset(x, center.y - gap), 1.dp.toPx())
                        if (index < shown.lastIndex) drawLine(Palette.Outline, Offset(x, center.y + gap), Offset(x, size.height), 1.dp.toPx())
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val frame = if (boundary) Modifier else Modifier.background(accent.copy(alpha = .09f), CircleShape)
                    .border(1.dp, accent.copy(alpha = .38f), CircleShape)
                Box(Modifier.size(34.dp).then(frame), contentAlignment = Alignment.Center) {
                    MomentIcon(m.kind, Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(m.label, color = if (boundary) accent else Palette.Text, style = MaterialTheme.typography.bodyMedium)
                    if (stacked && !boundary) Text(m.value, color = accent, style = MaterialTheme.typography.titleSmall)
                    if (!boundary || stacked) {
                        Text(if (m.kind == MomentKind.FAR) "$caption · по прямой" else caption,
                            color = Palette.TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (!stacked) {
                    if (boundary) Text(caption, color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
                    else Text(m.value, Modifier.widthIn(max = 112.dp), color = accent, textAlign = TextAlign.End,
                        style = MaterialTheme.typography.titleSmall)
                }
                if (interactive) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.TextDim)
            }
        }
        if (expandable) {
            HorizontalDivider(color = Palette.Outline)
            PanelDisclosure(
                label = if (expanded) "Свернуть" else "Все моменты (${moments.size})",
                expanded = expanded,
                onToggle = { expanded = !expanded },
                modifier = Modifier.testTag("hike-moments-toggle"),
            )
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
