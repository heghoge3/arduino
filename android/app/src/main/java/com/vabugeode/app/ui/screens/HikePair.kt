package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.Fmt
import java.math.BigDecimal
import java.math.RoundingMode

internal fun HikeSummary.pairKey() = "$device|$hike"
private val HikeSummary.finish get() = completedAtMs ?: endMs

/** Older local and demo histories can lack a lifecycle record. Never compare a live one. */
internal fun earlierHikes(
    now: HikeSummary, history: List<HikeSummary>,
    liveDevice: String, liveHike: Long?, expanded: Boolean = true,
): List<HikeSummary> {
    fun HikeSummary.finished() = points > 0 && startMs > 0 && finish > startMs &&
        (phase == HikeStateMsg.ENDED || phase == null && (device != liveDevice || hike != liveHike))
    if (!now.finished()) return emptyList()
    val candidates = history.asSequence().filter {
        it.demo == now.demo && it.finish <= now.startMs && it.finished() &&
            (it.device != now.device || it.hike != now.hike)
    }
    // A folded card needs to know only whether the pair exists.
    if (!expanded) return candidates.take(1).toList()
    return candidates.sortedWith(compareByDescending<HikeSummary> { it.startMs }.thenBy { it.device }.thenBy { it.hike })
        .toList()
}

internal enum class PairMetric(val label: String) {
    DISTANCE("Расстояние"), ELAPSED("Длительность"), LOW("Холоднее всего"), HIGH("Теплее всего"),
}

internal data class PairReading(val metric: PairMetric, val before: String, val now: String, val delta: String)

internal fun pairReadings(then: HikeSummary, now: HikeSummary) = buildList {
    // Subtract the displayed readings. Equal rounded readings must never claim a change.
    fun compare(metric: PairMetric, a: Double, b: Double, digits: Int, unit: String) {
        if (!a.isFinite() || !b.isFinite()) return
        fun shown(v: Double) = BigDecimal.valueOf(v).setScale(digits, RoundingMode.HALF_UP)
        fun text(v: BigDecimal, signed: Boolean) = when {
            v.signum() == 0 -> "0"
            else -> (if (signed && v.signum() > 0) "+" else "") +
                v.toPlainString().replace('.', ',').replace('-', '−')
        } + " " + unit
        val first = shown(a)
        val second = shown(b)
        val temperature = metric != PairMetric.DISTANCE
        add(PairReading(metric, text(first, temperature), text(second, temperature), text(second - first, true)))
    }
    // A trackless recording with no distance estimate is not a measured zero.
    if (then.km > 0 && now.km > 0) {
        when {
            maxOf(then.km, now.km) < 1 -> compare(PairMetric.DISTANCE, then.km * 1000, now.km * 1000, 0, "м")
            minOf(then.km, now.km) < 0.1 -> compare(PairMetric.DISTANCE, then.km, now.km, 3, "км")
            else -> compare(PairMetric.DISTANCE, then.km, now.km, 1, "км")
        }
    }
    fun HikeSummary.elapsed() = if (startMs > 0 && finish > startMs) finish - startMs else 0L
    val first = then.elapsed()
    val second = now.elapsed()
    if (first >= 1000 && second >= 1000) {
        fun displayed(ms: Long) = if (ms < 60_000) ms / 1000 * 1000 else ms / 60_000 * 60_000
        val delta = displayed(second) - displayed(first)
        val sign = when {
            delta > 0 -> "+"
            delta < 0 -> "−"
            else -> ""
        }
        val span = kotlin.math.abs(delta)
        val change = if (span >= 60_000 && span % 60_000 != 0L) {
            Fmt.duration(span) + " " + span % 60_000 / 1000 + " с"
        } else Fmt.activityDuration(span)
        add(PairReading(PairMetric.ELAPSED, Fmt.activityDuration(first), Fmt.activityDuration(second), sign + change))
    }
    compare(PairMetric.LOW, then.tempMin, now.tempMin, 1, "°C")
    if (then.tempMin != then.tempMax || now.tempMin != now.tempMax) {
        compare(PairMetric.HIGH, then.tempMax, now.tempMax, 1, "°C")
    }
}
