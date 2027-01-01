package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.HikeImprint
import kotlin.math.*

private const val TURN = 2 * PI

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
    val light: Double?,
    val shadow: Int, val mid: Int, val edge: Int,
)

/** Angles start at twelve o'clock. The outline follows relative height, stretched along
 * the route. Acceleration changes the inner folds, stops open up the spacing. */
private fun HikeImprint.spokes(size: Int): List<Spoke> {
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
    return List(size) { i ->
        val fraction = i.toDouble() / size
        val a = TURN * fraction
        val sample = sectors[i * weight / size]
        val u = fraction * weight - .5
        val width = max(1.7, weight / 13.0)
        val height = curve(contour, u, width)
        val slope = curve(contour, u + width * .45, width) - curve(contour, u - width * .45, width)
        val rhythm = curve(movement, u, width)
        val pulse = curve(movement, u, max(1.4, width * .45)) - rhythm
        val stretch = cos(2 * (a - tilt)) * elongation
        val outside = (.687 + .106 * stretch + .285 * height + .112 * (rhythm - .52) +
            .042 * sin(3 * a - tilt * 2 + 3 * slope) + .053 * pulse).coerceIn(.445, .884)
        val inside = .267 + .026 * stretch + .015 * sin(3 * a - tilt * 2 + rhythm)
        val folds = (.26 * rhythm + .74 * abs(slope) + .43 * pulse).coerceIn(-.22, .58)
        val temperature = sample.temperature?.let { it + .55 * (it - (mean ?: it)) }
        Spoke(inside, outside, folds, rhythm, sample.light, pigment(temperature, sample.light, 0),
            pigment(temperature, sample.light, 1), pigment(temperature, sample.light, 2))
    }
}

/** The boundaries of a ring, in fractions of the dial radius. Three boundaries
 * let the highlight follow the moving contour without ever leaving the band. */
internal class ImprintRing(size: Int, colors: Int, private val index: Int, private val count: Int) {
    val inner = FloatArray(size)
    val shine = FloatArray(size)
    val outer = FloatArray(size)
    val fill = IntArray(colors + 1)
    val light = IntArray(colors + 1)

    fun sweep(progress: Float) = ((progress - .25f - .345f * index / (count - 1)) / .325f).coerceIn(0f, 1f)
}

/** Compute the wave coefficients once off the UI thread. Each visible drawing
 * has its own mutable radii even if two rows share the same cached contours. */
internal class ImprintWaves(ring: ImprintRing) {
    val inner = coefficients(ring.inner)
    val shine = coefficients(ring.shine)
    val outer = coefficients(ring.outer)

    private fun coefficients(base: FloatArray): FloatArray {
        val weights = FloatArray(base.size * 4)
        for (i in base.indices) {
            val r = base[i]
            if (r !in .29f.. .88f) continue
            val a = TURN * i / base.size
            val w = sin(PI * (r - .29) / .59)
            weights[4 * i] = (.022 * w * sin(3 * a + 9 * r)).toFloat()
            weights[4 * i + 1] = (-.022 * w * cos(3 * a + 9 * r)).toFloat()
            weights[4 * i + 2] = (.009 * w * sin(5 * a - 14 * r)).toFloat()
            weights[4 * i + 3] = (.009 * w * cos(5 * a - 14 * r)).toFloat()
        }
        return weights
    }
}

/** A continuous outline, independent of bitmap size and screen density. Sector
 * boundaries are exact samples so an absent interval never gets joined up. */
internal class ImprintArt(val imprint: HikeImprint, val small: Boolean = false) {
    private val sectors = imprint.sectors
    val perSector = ceil((if (small) 216.0 else 360.0) / sectors.size).toInt()
    val size = sectors.size * perSector
    private val colorCount = sectors.size * ceil(72.0 / sectors.size).toInt()
    val rings = List(imprint.rings) { ImprintRing(size, colorCount, it, imprint.rings) }
    val trail = normalizedTrail(imprint)
    val trailSteps = trail.sumOf { it.size / 2 - 1 }
    val rest = FloatArray(sectors.size) { i ->
        val s = sectors[i]
        (s.restingMs.toFloat() / s.duration).takeIf { it > .05f } ?: 0f
    }

    init {
        // Sample each radial function just once, then invert by interpolation.
        // This keeps the original contour equation and colour distribution.
        val spokes = imprint.spokes(size)
        val samples = DoubleArray(max(32, 5 * imprint.rings) + 1)
        for ((i, s) in spokes.withIndex()) {
            val angle = TURN * i / size
            for (j in samples.indices) {
                val t = j.toDouble() / samples.lastIndex
                val ripple = sin(t * PI) * (.044 * sin(3 * angle + t * 4 + s.cadence * 2) +
                    .019 * sin(7 * angle - t * 4) + .012 * cos(13 * angle + t * 6) + .13 * s.folds)
                samples[j] = (t + ripple) * (rings.size - 1) + .29
            }
            var cursor = 1
            fun radius(level: Double): Float {
                while (cursor < samples.lastIndex && samples[cursor] < level) cursor++
                val lo = samples[cursor - 1]
                val f = ((level - lo) / (samples[cursor] - lo)).coerceIn(0.0, 1.0)
                val t = (cursor - 1 + f) / samples.lastIndex
                return (s.inside + t * (s.outside - s.inside)).toFloat()
            }
            for ((k, ring) in rings.withIndex()) {
                val thickness = .47 + .13 * sin(4 * angle + (k + .5) * 1.24) + .12 * s.cadence
                val start = when (k) {
                    0 -> .29
                    rings.lastIndex -> k - .065
                    else -> k.toDouble()
                }
                val end = when (k) {
                    rings.lastIndex -> k + .29
                    0 -> max(.51, thickness)
                    else -> k + thickness
                }
                ring.inner[i] = radius(start)
                ring.shine[i] = radius(start + (end - start) * .30)
                ring.outer[i] = radius(end)
            }
        }
        // Round tiny corners between samples in geometry space. Use the same weights
        // on all three edges to keep the highlights inside even the thinnest rings.
        val tmp = FloatArray(size)
        for (ring in rings) for (edge in listOf(ring.inner, ring.shine, ring.outer)) {
            for (i in edge.indices) {
                val near = edge[(i + size - 1) % size] + edge[(i + 1) % size]
                val far = edge[(i + size - 2) % size] + edge[(i + 2) % size]
                tmp[i] = (edge[i] * 6 + near * 4 + far) / 16
            }
            tmp.copyInto(edge)
        }
        // SweepGradient interpolates the light along each contour, including at the seam.
        for ((k, ring) in rings.withIndex()) {
            val t = k.toDouble() / rings.lastIndex
            for (i in 0 until colorCount) {
                val s = spokes[i * size / colorCount]
                val angle = TURN * i / colorCount
                val light = s.light?.let { ((it + 6) / 16).coerceIn(0.0, 1.0) } ?: .7
                val glow = .44 + .4 * cos(5 * t - angle * 2) + .11 * sin(8 * angle + t * 4)
                val color = mix(s.shadow, s.mid, .21 + .6 * glow + .21 * light)
                ring.fill[i] = if (k == rings.lastIndex) mix(s.mid, s.edge, .72)
                    else mix(color, s.edge, .12 + .2 * light)
                ring.light[i] = if (k == rings.lastIndex) s.edge else mix(color, s.edge, .38 + .47 * glow)
            }
            ring.fill[colorCount] = ring.fill[0]
            ring.light[colorCount] = ring.light[0]
        }
    }

    // The ring geometry above must be smoothed before computing the waves.
    val waves = rings.map(::ImprintWaves)

    // Normalise all components together. Maintain subpixel positions and every break.
    private fun normalizedTrail(print: HikeImprint): List<FloatArray> {
        val points = print.path.flatten()
        if (points.isEmpty()) return emptyList()
        val left = points.minOf { it.x }
        val top = points.minOf { it.y }
        val right = points.maxOf { it.x }
        val bottom = points.maxOf { it.y }
        val scale = .387f / hypot(right - left, bottom - top).coerceAtLeast(1e-12f)
        return print.path.filter { it.size >= 2 }.map { segment ->
            FloatArray(segment.size * 2).also { xy ->
                segment.forEachIndexed { i, point ->
                    xy[2 * i] = (point.x - (right + left) / 2) * scale
                    xy[2 * i + 1] = (point.y - (bottom + top) / 2) * scale
                }
            }
        }
    }
}
