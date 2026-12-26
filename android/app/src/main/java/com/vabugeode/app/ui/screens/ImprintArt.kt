package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeImprint
import kotlin.math.*

private const val TURN = 2 * PI
private const val SPOKES = 360
private const val INK = 0xff081422.toInt()
private const val ICE = 0xffddfaff.toInt()
private const val AMBER = 0xffffbd62.toInt()

private fun mix(a: Int, b: Int, t: Double): Int {
    val f = (256 * t.coerceIn(0.0, 1.0)).roundToInt()
    fun channel(shift: Int): Int {
        val x = (a ushr shift) and 255
        return (x + ((((b ushr shift) and 255) - x) * f shr 8)) shl shift
    }
    return (0xff shl 24) or channel(16) or channel(8) or channel(0)
}

// Pigments run from shadow to the sunlit edges of the contours.
private val frost = intArrayOf(0xff594cc5.toInt(), 0xff669cff.toInt(), 0xffaff7ff.toInt())
private val cool = intArrayOf(0xff1857ba.toInt(), 0xff36cef0.toInt(), 0xffa0ffeb.toInt())
private val mild = intArrayOf(0xff087a98.toInt(), 0xff40e1ae.toInt(), 0xffd5f991.toInt())
private val warm = intArrayOf(0xffcc494a.toInt(), 0xffff9251.toInt(), 0xffffdf86.toInt())
private val hot = intArrayOf(0xffb52c72.toInt(), 0xffff5b52.toInt(), 0xffffbc6f.toInt())
private val night = intArrayOf(0xff442a8a.toInt(), 0xff777afa.toInt(), 0xffbbd6ff.toInt())
private val neutral = intArrayOf(0xff456284.toInt(), 0xff8cb7d6.toInt(), 0xffd1ebfa.toInt())

private fun pigment(temperature: Double?, light: Double?, index: Int): Int {
    if (temperature == null) return neutral[index]
    val day = when {
        temperature < 0 -> mix(frost[index], cool[index], (temperature + 14) / 14)
        temperature < 12 -> mix(cool[index], mild[index], temperature / 12)
        temperature < 23 -> mix(mild[index], warm[index], (temperature - 12) / 11)
        else -> mix(warm[index], hot[index], (temperature - 23) / 11)
    }
    if (light == null) return day
    val dusk = (1 - abs(light - 1) / 9).coerceIn(0.0, 1.0)
    return mix(mix(day, warm[index], .46 * dusk), night[index], .58 * ((4 - light) / 12).coerceIn(0.0, 1.0))
}

private class Spoke(
    val inside: Double, val outside: Double, val folds: Double, val cadence: Double,
    val light: Double?, val rest: Double, val gap: Boolean, val partial: Boolean,
    val shadow: Int, val mid: Int, val edge: Int,
)

/** Angles start at twelve o'clock. The outline follows relative height, stretched along
 * the route. Acceleration changes the inner folds, stops open up the spacing. */
private fun HikeImprint.spokes(): List<Spoke> {
    val heights = sectors.mapNotNull { it.elevation }
    val low = heights.minOrNull() ?: 0.0
    val high = heights.maxOrNull() ?: 0.0
    val range = max(18.0, high - low)
    val temperatures = sectors.mapNotNull { it.temperature }
    val mean = temperatures.average().takeIf(Double::isFinite)
    val weight = sectors.size
    val tilt = axis + PI / 2
    val contour = DoubleArray(weight) {
        ((sectors[it].elevation ?: ((high + low) / 2)) - (high + low) / 2) / range
    }
    val movement = DoubleArray(weight) {
        val sample = sectors[it]
        val active = sample.movingMs.toDouble() / sample.duration
        active * (.34 + .66 * (sample.rhythm / 126).coerceIn(0.0, 1.35))
    }
    // A little spatial smoothing keeps irregular sampling from turning the mark into a bar chart.
    fun curve(series: DoubleArray, index: Double, width: Double): Double {
        var sum = 0.0
        var total = 0.0
        val reach = ceil(width).toInt()
        for (k in floor(index).toInt() - reach..floor(index).toInt() + reach) {
            val w = max(0.0, 1 - abs(index - k) / width)
            sum += series[Math.floorMod(k, weight)] * w * w
            total += w * w
        }
        return sum / total
    }
    return List(SPOKES) { i ->
        val fraction = i.toDouble() / SPOKES
        val a = TURN * fraction
        val sample = sectors[(fraction * weight).toInt()]
        val u = fraction * weight - .5
        val width = max(1.7, weight / 13.0)
        val height = curve(contour, u, width)
        val slope = curve(contour, u + width * .45, width) - curve(contour, u - width * .45, width)
        val rhythm = curve(movement, u, width)
        val pulse = curve(movement, u, max(1.4, width * .45)) - rhythm
        val stretch = cos(2 * (a - tilt)) * elongation
        val rest = sample.restingMs.toDouble() / sample.duration
        val outside = (.687 + .106 * stretch + .285 * height + .112 * (rhythm - .52) +
            .042 * sin(3 * a - tilt * 2 + 3 * slope) + .053 * pulse).coerceIn(.445, .884)
        val inside = .267 + .026 * stretch + .015 * sin(3 * a - tilt * 2 + rhythm)
        val folds = (.26 * rhythm + .74 * abs(slope) + .43 * pulse).coerceIn(-.22, .58)
        val temperature = sample.temperature?.let { it + .55 * (it - (mean ?: it)) }
        Spoke(inside, outside, folds, rhythm, sample.light, rest, sample.observedMs == 0L,
            sample.observedMs < sample.duration, pigment(temperature, sample.light, 0),
            pigment(temperature, sample.light, 1), pigment(temperature, sample.light, 2))
    }
}

/** Fixed pixel grid. Each pixel also has an exposure time for the single, finite reveal. */
internal class ImprintArt(val imprint: HikeImprint, val small: Boolean = false) {
    val side = if (small) 149 else 197
    val pixels = IntArray(side * side)
    private val exposure = ByteArray(pixels.size)
    private val center = side / 2
    private val trail = IntArray(64) { -1 }

    init {
        val spokes = imprint.spokes()
        for (y in -center..center) for (x in -center..center) {
            val r = sqrt((x * x + y * y).toDouble()) / center
            if (r > 1) continue
            val theta = (atan2(x.toDouble(), -y.toDouble()) + TURN) % TURN
            val index = (theta * SPOKES / TURN).toInt().coerceAtMost(SPOKES - 1)
            val s = spokes[index]
            val t = (r - s.inside) / (s.outside - s.inside)
            val layer = if (t in 0.0..1.0) contourLayer(s, t, theta) else 0.0
            val ink = when {
                r > .91 -> when {
                    !small && y < 0 && abs(x) + abs(y + center - 3) <= 3 -> ICE
                    s.gap -> 0
                    s.rest > .05 && r < .98 && r > .948 - .034 * s.rest -> AMBER
                    else -> 0
                }
                r < s.inside -> if (r > s.inside - .02) mix(INK, s.edge, .44) else INK
                s.gap -> 0
                t > 1.0 -> if (!s.partial && s.rest > .05 && r - s.outside in .018.. .042) AMBER else 0
                else -> shade(s, t, theta, layer, x, y)
            }
            if (ink != 0) {
                // Each pen follows its own distorted contour. The next one sets off
                // while the preceding ring is still being drawn clockwise.
                val turn = theta / TURN
                val time = when {
                    t > 1 || r > .91 -> .65 + .28 * turn
                    r < s.inside -> .24 + .325 * turn
                    else -> {
                        val band = floor(layer + .065).coerceIn(0.0, imprint.rings - 1.0)
                        .25 + .345 * band / (imprint.rings - 1) + .325 * turn + .018 * (layer - band)
                    }
                }
                put(x, y, ink, time)
            }
        }
        drawTrail()
    }

    private fun contourLayer(s: Spoke, t: Double, angle: Double): Double {
        // The modulation vanishes at both boundaries. All spokes keep the same ring count.
        val ripple = sin(t * PI) * (.044 * sin(3 * angle + t * 4 + s.cadence * 2) +
            .019 * sin(7 * angle - t * 4) + .012 * cos(13 * angle + t * 6) + .13 * s.folds)
        return (t + ripple) * (imprint.rings - 1) + .29
    }

    private fun shade(s: Spoke, t: Double, angle: Double, layer: Double, x: Int, y: Int): Int {
        val wave = layer - floor(layer)
        val thickness = .47 + .13 * sin(4 * angle + layer * 1.24) + .12 * s.cadence
        val light = s.light?.let { ((it + 6) / 16).coerceIn(0.0, 1.0) } ?: .7
        val glow = .44 + .4 * cos(5 * t - angle * 2) + .11 * sin(8 * angle + t * 4)
        val color = mix(s.shadow, s.mid, .21 + .6 * glow + .21 * light)
        return when {
            layer > imprint.rings - 1.065 -> if (s.partial && (x + y) % 3 == 0) INK else mix(s.mid, s.edge, .72)
            wave > thickness -> if (!small && wave < thickness + .11) mix(INK, color, .30) else mix(INK, s.shadow, .10)
            wave < .17 || layer < .45 -> mix(color, s.edge, .38 + .47 * glow)
            else -> mix(color, s.edge, .12 + .2 * light)
        }
    }

    private fun put(x: Int, y: Int, color: Int, time: Double) {
        val i = (center + y) * side + center + x
        if (time < .24 && pixels[i] == ICE) return // Preserve crossings already drawn.
        pixels[i] = color
        exposure[i] = (time * 250).toInt().toByte()
    }

    private fun drawTrail() {
        val points = imprint.path.flatten()
        if (points.isEmpty()) {
            // No invented path when positioning was unavailable.
            val k = if (small) 1 else 2
            for (x in -6 * k..6 * k) for (y in -6 * k..6 * k) {
                val d = abs(x) + abs(y)
                if (d < k * 2 || d in 5 * k..6 * k) put(x, y, ICE, .12)
            }
            return
        }
        val left = points.minOf { it.x }
        val top = points.minOf { it.y }
        val right = points.maxOf { it.x }
        val bottom = points.maxOf { it.y }
        val scale = center * .387 / max(hypot((right - left).toDouble(), (bottom - top).toDouble()), 1e-12)
        val stroke = 1
        var n = 0
        for (path in imprint.path) {
            var px = 0
            var py = 0
            for ((i, point) in path.withIndex()) {
                val x = ((point.x - (right + left) / 2) * scale).roundToInt()
                val y = ((point.y - (bottom + top) / 2) * scale).roundToInt()
                if (i > 0) {
                    val count = max(1, max(abs(x - px), abs(y - py)))
                    for (step in 0..count) {
                        val xx = px + (x - px) * step / count
                        val yy = py + (y - py) * step / count
                        val progress = (n - 1 + step.toDouble() / count) / (points.size - 1)
                        trail[(progress * trail.lastIndex).toInt()] = (center + yy) * side + center + xx
                        for (a in -stroke..stroke) for (b in -stroke..stroke) {
                            if (abs(a) + abs(b) <= stroke) put(xx + a, yy + b, ICE, .228 * progress)
                        }
                    }
                }
                n++
                px = x
                py = y
            }
        }
    }

    fun trailTip(progress: Float): Int {
        if (progress !in 0f.. .235f || imprint.path.isEmpty()) return -1
        var k = (progress / .228f * trail.lastIndex).toInt().coerceAtMost(trail.lastIndex)
        while (k > 0 && trail[k] < 0) k--
        return trail[k]
    }

    fun expose(progress: Float, out: IntArray) {
        val head = progress * 250
        for (i in pixels.indices) {
            val age = head - (exposure[i].toInt() and 255)
            val color = pixels[i]
            out[i] = when {
                color == 0 || age <= 0 -> 0
                // Keep the spaces between the lines dark as each pen passes.
                (color and 255) < 60 && ((color ushr 16) and 255) < 60 -> color
                age < 2 -> ICE
                age < 15 -> mix(ICE, color, (age - 2.0) / 13.0)
                else -> pixels[i]
            }
        }
    }
}
