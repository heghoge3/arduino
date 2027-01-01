package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeImprint
import kotlin.math.*

/** A short offline phrase. Only the already computed imprint is used. */
internal object ImprintMelody {
    const val SAMPLE_RATE = 24_000
    private const val BEATS = 8

    private class Beat {
        var seen = 0.0
        var still = 0.0
        var steps = 0.0
        var walking = 0.0
        var altitude = 0.0
        var altitudeWeight = 0.0
        var light = 0.0
        var lightWeight = 0.0
        var temp = 0.0
        var tempWeight = 0.0
        val elevation get() = if (altitudeWeight > 0) altitude / altitudeWeight else null
        val cadence get() = if (walking > 0) (steps * 60_000 / walking).coerceIn(0.0, 180.0) else 0.0
    }

    // Sectors have equal time spans. Split their contribution at beat boundaries so
    // short recordings, incomplete measurements and stops keep their positions.
    private fun beats(print: HikeImprint): Array<Beat> {
        val beats = Array(BEATS) { Beat() }
        // Trim silent margins only. An internal gap remains a gap in the melody.
        val first = print.sectors.indexOfFirst { it.observedMs > 0 && it.duration > 0 }
        if (first < 0) return beats
        val last = print.sectors.indexOfLast { it.observedMs > 0 && it.duration > 0 }
        val count = last - first + 1
        for (i in 0 until count) {
            val s = print.sectors[first + i]
            if (s.observedMs <= 0 || s.duration <= 0) continue
            for ((j, b) in beats.withIndex()) {
                val overlap = min((i + 1) * BEATS, (j + 1) * count) - max(i * BEATS, j * count)
                if (overlap <= 0) continue
                val share = overlap.toDouble() / BEATS
                val weight = min(s.observedMs, s.duration) * share
                b.seen += weight
                b.still += s.restingMs.coerceIn(0, s.observedMs) * share
                b.walking += s.movingMs.coerceIn(0, s.observedMs) * share
                if (s.steps.isFinite()) b.steps += s.steps.coerceIn(0.0, 1e9) * share
                s.elevation?.takeIf(Double::isFinite)?.let {
                    b.altitude += it.coerceIn(-10000.0, 10000.0) * weight
                    b.altitudeWeight += weight
                }
                s.light?.takeIf(Double::isFinite)?.let {
                    b.light += it.coerceIn(-90.0, 90.0) * weight
                    b.lightWeight += weight
                }
                s.temperature?.takeIf(Double::isFinite)?.let {
                    b.temp += it.coerceIn(-60.0, 70.0) * weight
                    b.tempWeight += weight
                }
            }
        }
        return beats
    }

    fun render(print: HikeImprint, checkActive: () -> Unit = {}): ShortArray {
        val parts = beats(print)
        if (parts.none { it.seen > 0 }) return shortArrayOf()
        val movement = parts.sumOf { it.walking }
        val tempo = if (movement > 0) (parts.sumOf { it.steps } * 60_000 / movement).coerceIn(0.0, 180.0) else 0.0
        val beat = 60.0 / (86 + tempo * .315)
        val signal = FloatArray(((7.5 * beat + 1.57) * SAMPLE_RATE).roundToInt())
        val dark = parts.sumOf { it.light } < 0
        val scale = if (dark) intArrayOf(0, 3, 5, 7, 10) else intArrayOf(0, 2, 4, 7, 9)
        val root = intArrayOf(48, 50, 53, 52, 55)[print.rings % 5] - if (dark) 3 else 0
        val heights = parts.mapNotNull { it.elevation }
        val bottom = heights.minOrNull() ?: 0.0
        val top = heights.maxOrNull() ?: 0.0
        val middle = (top + bottom) / 2
        val span = max(25.0, top - bottom)
        val motif = when {
            dark -> intArrayOf(2, 0, 1, 0, 1, 0, -1, 0)
            tempo > 120 -> intArrayOf(0, 2, 3, 0, 0, 1, -1, 0)
            else -> intArrayOf(0, 1, 2, 1, 0, 2, 1, 0)
        }
        var previous = 0
        fun note(at: Double, degree: Int, gain: Double, colour: Double, bass: Boolean = false) {
            checkActive()
            val midi = root + Math.floorDiv(degree, 5) * 12 + scale[Math.floorMod(degree, 5)]
            val hz = 440 * 2.0.pow((midi - 69) / 12.0)
            pluck(signal, (at * SAMPLE_RATE).roundToInt(), hz, gain, colour, bass)
        }
        for ((i, b) in parts.withIndex()) {
            if (b.seen <= 0) continue
            val stop = (b.still / b.seen).coerceIn(0.0, 1.0)
            val warmth = if (b.tempWeight > 0) ((b.temp / b.tempWeight + 12) / 45).coerceIn(0.0, 1.0) else .5
            // A change in the Sun's elevation still colours the strings during polar day.
            val tone = if (b.lightWeight > 0) .75 * warmth + .25 * (.5 + b.light / b.lightWeight / 180) else warmth
            val swing = if (i % 2 == 1) .10 - b.cadence * .00056 else 0.0
            val at = .018 + (i + swing) * beat
            val rise = b.elevation?.let { ((it - middle) / span * 4.0).roundToInt() } ?: 0
            val intensity = .73 + b.cadence / 550
            val contour = (5 + motif[i] + rise).coerceIn(4, 9)
            val degree = if (previous == contour && stop < .45) {
                if (contour >= 7) contour - 1 else contour + 1
            } else contour
            previous = degree
            val last = i == parts.lastIndex
            if (i % 2 == 0 || last) {
                val low = if (last || i == 0) 0 else if (rise < 0) -1 else if (rise > 0) 2 else 0
                note(at, low, .49, tone, bass = true)
                note(at + .052, low + 3, .24, tone, bass = true)
            }
            // Leave room for the resolving note. Long rests thin out the upper line.
            if (last || i % 2 == 0 || stop < .65) {
                note(at + .024, if (last) 5 else degree, intensity * (1 - .45 * stop), tone)
            }
            if (!last && stop < .45 && b.cadence >= 75) {
                if ((i + print.rings) % 3 == 1 || b.cadence > 123 && i % 2 == 1) {
                    note(at + beat * .55, if (degree > 6) degree - 2 else degree + 1, .52 * intensity, tone)
                }
                if (b.cadence > 122 && i == 3) note(at + beat * .78, 4, .38, tone)
            }
        }
        checkActive()
        return finish(signal)
    }

    // A soft mallet, a sympathetic string and short-lived upper partials. The small
    // detuning makes sustained tones breathe without a per-sample trigonometric call.
    private fun pluck(out: FloatArray, start: Int, hz: Double, gain: Double, colour: Double, bass: Boolean) {
        val decay = if (bass) 2.27 else 3.12
        val attack = if (bass) .013 else .005
        fun partial(ratio: Double, amplitude: Double, damping: Double, strike: Double) {
            val angle = 2 * PI * ratio * hz / SAMPLE_RATE
            val coefficient = 2 * cos(angle)
            var previous = 0.0
            var wave = sin(angle)
            val fall = exp(-damping / SAMPLE_RATE)
            val rise = exp(-1 / (strike * SAMPLE_RATE))
            var envelope = gain * amplitude
            var transient = 1.0
            val end = min(out.size, start + (8 * SAMPLE_RATE / damping).toInt())
            for (i in start until end) {
                out[i] += (wave * envelope * (1 - transient)).toFloat()
                val next = coefficient * wave - previous
                previous = wave
                wave = next
                envelope *= fall
                transient *= rise
            }
        }
        partial(1.0, .48, decay, attack)
        partial(1.003, .21, decay * .88, attack * 2.1)
        partial(2.0009, .27 - colour * .13, decay * 1.78, attack * .82)
        partial(3.003, .13 - colour * .06, decay * 2.25, attack)
        partial(4.012, .055, decay * 3.7, attack * .58)
        partial(5.036, .038, decay * 5.2, attack * .56)
        string(out, start, hz, gain * (if (bass) .57 else .78), colour)
    }

    private fun string(out: FloatArray, start: Int, hz: Double, gain: Double, tone: Double) {
        val period = SAMPLE_RATE / hz
        val length = period.toInt()
        val fraction = period - length
        val pick = .105 + .18 * tone
        val line = DoubleArray(length) {
            val x = it.toDouble() / length
            if (x < pick) 2 * x / pick - 1 else 2 * (1 - x) / (1 - pick) - 1
        }
        var previous = 0.0
        var fade = 1.0
        val strike = exp(-1 / (.003 * SAMPLE_RATE))
        val damping = exp(-3.9 / hz)
        var index = 0
        val end = min(out.size, start + SAMPLE_RATE * 2)
        for (i in start until end) {
            val current = line[index]
            out[i] += (current * gain * (1 - fade)).toFloat()
            line[index] = (current + fraction * (previous - current)) * damping
            previous = current
            fade *= strike
            if (++index == length) index = 0
        }
    }

    private fun finish(signal: FloatArray): ShortArray {
        var peak = .001
        var room = 0.0
        for (i in signal.indices) {
            // Irregular, gently filtered early reflections. No loop or external effects.
            val left = if (i >= 1789) signal[i - 1789].toDouble() else 0.0
            val right = if (i >= 2939) signal[i - 2939].toDouble() else 0.0
            val far = if (i >= 4969) signal[i - 4969].toDouble() else 0.0
            room += (.21 * left + .145 * right + .095 * far - room) * .34
            val fade = min(1.0, (signal.lastIndex - i) / (.22 * SAMPLE_RATE))
            signal[i] = ((signal[i] + room) * fade * fade).toFloat()
            peak = max(peak, abs(signal[i].toDouble()))
        }
        val level = 17000 / peak
        return ShortArray(signal.size) { i -> (signal[i] * level).roundToInt().toShort() }
    }
}
