package com.vabugeode.app.ui.screens

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SweepGradient
import androidx.compose.ui.geometry.Offset
import kotlin.math.*

private const val TURN = 2 * PI
private const val ICE = 0xffddfaff.toInt()
private const val AMBER = 0xffffbd62.toInt()

/** Motion is evaluated on the contour, not on a resampled image of the whole dial.
 * The trig terms depending on the point are constant for the lifetime of the drawing. */
private class Outline(private val base: FloatArray, animate: Boolean) {
    private val weights = if (animate) FloatArray(base.size * 4) else null
    val radii = if (animate) base.copyOf() else base

    init {
        if (weights != null) for (i in base.indices) {
            val r = base[i]
            if (r !in .29f.. .88f) continue
            val a = TURN * i / base.size
            val w = sin(PI * (r - .29) / .59)
            weights[4 * i] = (.022 * w * sin(3 * a + 9 * r)).toFloat()
            weights[4 * i + 1] = (-.022 * w * cos(3 * a + 9 * r)).toFloat()
            weights[4 * i + 2] = (.009 * w * sin(5 * a - 14 * r)).toFloat()
            weights[4 * i + 3] = (.009 * w * cos(5 * a - 14 * r)).toFloat()
        }
    }

    fun move(c3: Float, s3: Float, c4: Float, s4: Float) {
        val w = weights ?: return
        for (i in base.indices) {
            val j = 4 * i
            radii[i] = base[i] + w[j] * c3 + w[j + 1] * s3 + w[j + 2] * c4 + w[j + 3] * s4
        }
    }
}

private class Band(ring: ImprintRing, animate: Boolean) {
    val inner = Outline(ring.inner, animate)
    val shine = Outline(ring.shine, animate)
    val outer = Outline(ring.outer, animate)
    val body = SweepGradient(0f, 0f, ring.fill, null)
    val highlight = SweepGradient(0f, 0f, ring.light, null)
}

/** The canvas receives paths at the final view scale. No bitmap or texture filtering
 * between the contour, the route and the display, including during the reveal. */
internal class ImprintDrawing(private val art: ImprintArt, animate: Boolean) {
    private var lastPhase: Float? = null
    private val n = art.size
    private val x = FloatArray(n) { cos(TURN * it / n).toFloat() }
    private val y = FloatArray(n) { sin(TURN * it / n).toFloat() }
    private val bands = art.rings.map { Band(it, animate) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val sectorData = art.imprint.sectors
    private val rest = art.rest
    private val per = art.perSector
    private val full = runs { sectorData[it / per].observedMs > 0 }
    private val rim = runs {
        val s = sectorData[it / per]
        s.observedMs > 0 && (s.observedMs == s.duration || it % 3 != 1)
    }
    private val stops = runs {
        val s = sectorData[it / per]
        rest[it / per] > 0 && s.observedMs == s.duration
    }

    // Only the trail is drawn while the light moves towards its final position.
    fun draw(canvas: Canvas, center: Offset, radius: Float, progress: Float, phase: Float?): Offset? {
        if (progress <= 0f || radius <= 0f) return null
        canvas.save()
        canvas.translate(center.x, center.y)
        canvas.scale(radius, radius)
        if (progress > .24f) {
            canvas.save()
            canvas.rotate(-90f)
            if (phase != lastPhase) {
                lastPhase = phase
                val c3 = if (phase == null) 0f else cos(phase * 3)
                val s3 = if (phase == null) 0f else sin(phase * 3)
                val c4 = if (phase == null) 0f else cos(phase * 4)
                val s4 = if (phase == null) 0f else sin(phase * 4)
                for (band in bands) {
                    band.inner.move(c3, s3, c4, s4)
                    band.shine.move(c3, s3, c4, s4)
                    band.outer.move(c3, s3, c4, s4)
                }
            }
            paint.style = Paint.Style.FILL
            paint.color = 0xff081422.toInt()
            paint.alpha = (255 * ((progress - .24f) * 8).coerceIn(0f, 1f)).roundToInt()
            canvas.drawCircle(0f, 0f, .22f, paint)
            paint.alpha = 255
            for ((k, band) in bands.withIndex()) {
                val sweep = art.rings[k].sweep(progress)
                if (sweep <= 0f) break
                val ranges = if (k == bands.lastIndex) rim else full
                val end = sweep * n
                ribbon(band.inner.radii, band.outer.radii, ranges, 0f, end)
                paint.shader = band.body
                canvas.drawPath(path, paint)
                ribbon(band.inner.radii, band.shine.radii, ranges, 0f, end)
                paint.shader = band.highlight
                canvas.drawPath(path, paint)
                paint.shader = null
                if (sweep < 1f) {
                    paint.color = ICE
                    ribbon(band.inner.radii, band.outer.radii, ranges, max(0f, end - .026f * n), end)
                    canvas.drawPath(path, paint)
                }
            }
            if (progress > .65f) marks(canvas, ((progress - .65f) / .28f).coerceAtMost(1f))
            canvas.restore()
        }
        val point = trail(canvas, progress, radius)
        canvas.restore()
        return point
    }

    private fun runs(inside: (Int) -> Boolean): List<IntRange> = buildList {
        var i = 0
        while (i < n) {
            if (!inside(i)) { i++; continue }
            val from = i
            while (i < n && inside(i)) i++
            add(from..i)
        }
    }

    // Fractional endpoints keep the pens moving smoothly between angular samples.
    private fun point(edge: FloatArray, at: Float, move: Boolean = false) {
        val whole = at.toInt()
        val a = whole % n
        val b = (a + 1) % n
        val f = at - whole
        val xx = x[a] * edge[a] * (1 - f) + x[b] * edge[b] * f
        val yy = y[a] * edge[a] * (1 - f) + y[b] * edge[b] * f
        if (move) path.moveTo(xx, yy) else path.lineTo(xx, yy)
    }

    private fun ribbon(inner: FloatArray, outer: FloatArray, ranges: List<IntRange>, from: Float, to: Float) {
        path.rewind()
        for (range in ranges) {
            val a = max(from, range.first.toFloat())
            val b = min(to, range.last.toFloat())
            if (b <= a) continue
            point(outer, a, move = true)
            val lo = a.toInt() + 1
            val hi = ceil(b).toInt() - 1
            for (i in lo..hi) path.lineTo(x[i] * outer[i], y[i] * outer[i])
            point(outer, b)
            point(inner, b)
            for (i in hi downTo lo) path.lineTo(x[i] * inner[i], y[i] * inner[i])
            point(inner, a)
            path.close()
        }
    }

    private fun marks(canvas: Canvas, sweep: Float) {
        paint.color = AMBER
        // Fill each pause as a single shape, including changes in thickness.
        // Individually antialiased sector strokes leave dark seams at every join.
        paint.style = Paint.Style.FILL
        val degrees = 360f / rest.size
        val end = sweep * rest.size
        path.rewind()
        var i = 0
        while (i < rest.size && i < end) {
            if (rest[i] <= 0f) { i++; continue }
            val first = i
            while (i < rest.size && i < end && rest[i] > 0f) i++
            val last = min(i.toFloat(), end)
            arc(.98f, first * degrees, (last - first) * degrees, true)
            var cursor = last
            var j = i
            while (j > first) {
                val value = rest[--j]
                while (j > first && rest[j - 1] == value) j--
                val r = .98f - (.032f + .034f * value)
                arc(r, cursor * degrees, (j - cursor) * degrees, false)
                cursor = j.toFloat()
            }
            path.close()
        }
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        val edge = bands.last().outer.radii
        paint.strokeWidth = .022f
        paint.strokeJoin = Paint.Join.ROUND
        path.rewind()
        for (range in stops) {
            val last = min(range.last, (sweep * n).toInt())
            for (at in range.first..last) {
                val j = at % n
                val r = edge[j] + .03f
                if (at == range.first) path.moveTo(x[j] * r, y[j] * r)
                else path.lineTo(x[j] * r, y[j] * r)
            }
        }
        canvas.drawPath(path, paint)
        if (!art.small) diamond(canvas, .969f, .031f)
    }

    // Path.arcTo reduces a 360-degree sweep to zero for a full day at rest.
    private fun arc(r: Float, start: Float, sweep: Float, move: Boolean) {
        if (abs(sweep) > 180f) {
            path.arcTo(-r, -r, r, r, start, sweep / 2, move)
            path.arcTo(-r, -r, r, r, start + sweep / 2, sweep / 2, false)
        } else path.arcTo(-r, -r, r, r, start, sweep, move)
    }

    private fun diamond(canvas: Canvas, cx: Float, r: Float) {
        path.rewind()
        path.moveTo(cx - r, 0f)
        path.lineTo(cx, -r)
        path.lineTo(cx + r, 0f)
        path.lineTo(cx, r)
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = ICE
        canvas.drawPath(path, paint)
    }

    private fun trail(canvas: Canvas, progress: Float, radius: Float): Offset? {
        if (art.trail.isEmpty()) {
            if (progress >= .12f) {
                diamond(canvas, 0f, .123f)
                paint.color = 0xff081422.toInt()
                canvas.drawCircle(0f, 0f, .068f, paint)
                diamond(canvas, 0f, .032f)
            }
            return null
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(.027f, 1.4f / radius)
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = ICE
        var left = (progress / .228f).coerceAtMost(1f) * art.trailSteps
        var tip: Offset? = null
        path.rewind()
        for (segment in art.trail) {
            if (left <= 0f) break
            path.moveTo(segment[0], segment[1])
            for (i in 2 until segment.size step 2) {
                val f = min(left, 1f)
                val px = segment[i - 2] + f * (segment[i] - segment[i - 2])
                val py = segment[i - 1] + f * (segment[i + 1] - segment[i - 1])
                path.lineTo(px, py)
                left -= f
                if (left <= 0f) {
                    if (progress < .235f) tip = Offset(px * radius, py * radius)
                    break
                }
            }
        }
        canvas.drawPath(path, paint)
        return tip
    }
}
