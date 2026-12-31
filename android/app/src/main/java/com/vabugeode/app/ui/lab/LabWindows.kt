package com.vabugeode.app.ui.lab

import com.vabugeode.app.data.*
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.components.CHART_GAP_MS
import kotlin.math.abs

/** Indices refer to actual samples. The interval beginning after a skip is invalid,
 * but the first sample after it is allowed to start another window. */
internal data class Window(val first: Int, val last: Int)
internal data class Mean(val value: Double, val ms: Long)
internal data class RestComparison(val moving: Mean?, val stopped: Mean?, val stops: List<Window>)
private class Weighted {
    private var sum = 0.0
    private var elapsed = 0L
    fun add(a: Double, b: Double, dt: Long) {
        elapsed += dt
        sum += (a + b) * .5 * dt
    }
    fun mean() = if (elapsed == 0L) null else Mean(sum / elapsed, elapsed)
}

internal class LabTrace(
    val points: List<TrackPoint>,
    altitude: Boolean = false,
    value: (TrackPoint) -> Double,
) {
    val size = points.size
    val y = DoubleArray(size) { i -> if (points[i].restartSeparator) Double.NaN else value(points[i]) }
    val link = BooleanArray(size) { i ->
        if (i == 0) false else {
            val a = points[i-1]
            val b = points[i]
            y[i].isFinite() && y[i-1].isFinite() &&
                !b.measurementGap && b.tsUtcMs - a.tsUtcMs in 1..CHART_GAP_MS &&
                (!altitude || a.sameAltitudeSource(b))
        }
    }
    fun t(i: Int) = points[i].tsUtcMs
    fun elapsed(w: Window) = t(w.last) - t(w.first)
    fun delta(w: Window) = y[w.last] - y[w.first]
    fun continuous(w: Window) = w.last > w.first && (w.first + 1..w.last).all { link[it] }

    /** At most two candidates straddle ten minutes. Do not rank a short fragment
     * as a full window even at the beginning of a recording. */
    fun events(): List<Window> {
        var rise: Window? = null
        var fall: Window? = null
        var start = 0
        for (i in 1 until size) {
            if (!link[i]) { start = i; continue }
            val target = t(i) - 600_000L
            while (start + 1 < i && t(start + 1) <= target) start++
            val nearest = if (start + 1 < i && abs(t(start+1)-target) < abs(t(start)-target)) start + 1 else start
            if (abs(t(nearest)-target) > 30_000L) continue
            val change = y[i] - y[nearest]
            if (change > 0 && (rise == null || change > delta(rise))) rise = Window(nearest, i)
            if (change < 0 && (fall == null || change < delta(fall))) fall = Window(nearest, i)
        }
        return listOfNotNull(rise, fall).sortedByDescending { abs(delta(it)) }
    }

    /** Snap a selection to the nearest observed timestamps. */
    fun nearest(ms: Long): Int {
        val n = points.binarySearchBy(ms) { it.tsUtcMs }
        if (n >= 0) return n
        val after = -1-n
        if (after == 0) return 0
        if (after == size) return size-1
        return if (ms-t(after-1) <= t(after)-ms) after-1 else after
    }
    fun mean(w: Window): Mean? {
        val total = Weighted()
        for (i in w.first+1..w.last) {
            if (!link[i]) continue
            total.add(y[i-1], y[i], t(i)-t(i-1))
        }
        return total.mean()
    }
    fun rest(): RestComparison {
        if (size < 2) return RestComparison(null, null, emptyList())
        val motion = MotionCursor(points, .75)
        val counter = StepEvidence(points, t(size-1))
        val stops = arrayListOf<Window>()
        val moving = Weighted()
        val stopped = Weighted()
        var start = -1
        fun finish(last: Int) {
            if (start >= 0 && t(last)-t(start) >= 120_000L) {
                stops += Window(start, last)
                for (i in start+1..last) stopped.add(y[i-1], y[i], t(i)-t(i-1))
            }
            start = -1
        }
        for (i in 1 until size) {
            val meters = motion.recorded(i, counter)
            if (link[i] && meters == 0.0) {
                if (start == -1) start = i - 1
            } else {
                finish(i-1)
                if (link[i] && meters > 0) moving.add(y[i-1], y[i], t(i)-t(i-1))
            }
        }
        finish(size-1)
        return RestComparison(moving.mean(), stopped.mean(), stops.sortedByDescending(::elapsed))
    }
}

internal data class Exposure(val below: Long, val atOrAbove: Long)

/** Linear crossing estimate on valid pairs only, with equality assigned to the upper side. */
internal fun LabTrace.exposure(level: Double): Exposure {
    var total = 0L
    var below = 0.0
    for (i in 1 until size) {
        if (!link[i]) continue
        val dt = t(i) - t(i-1)
        val a = minOf(y[i-1], y[i])
        val b = maxOf(y[i-1], y[i])
        total += dt
        below += dt * when {
            a >= level -> 0.0
            b <= level -> 1.0
            else -> (level - a) / (b - a)
        }
    }
    val low = kotlin.math.round(below).toLong().coerceIn(0L,total)
    return Exposure(low,total-low)
}
