package com.vabugeode.app.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.*
import kotlin.random.Random

/** A unit-radius meniscus shared by the moving drops and the beads along the seal. */
internal class GlassRain(private val w: Float, private val h: Float, private val d: Float) {
    private data class Drop(val start: Offset, val radius: Float, val phase: Float,
                            val period: Float, val angle: Float, val aspect: Float)

    private val drops = Random(727).run {
        List(84) { i ->
            val moving = i < 12
            val along = nextFloat()
            val depth = (8f + nextFloat()*13f)*d
            // Keep the entire pane wet without outlining the four edges.
            val start = if (moving) {
                Offset(if (i < 6) (if (i%2 == 0) depth else w-depth) else along*w, 5*d)
            } else {
                Offset(along*w, nextFloat()*h)
            }
            val radius = when {
                moving -> 3.2f + nextFloat()*1.8f
                i%5 == 0 -> 3f + nextFloat()*1.65f
                else -> 1.05f + nextFloat().pow(2)*2.1f
            }
            Drop(start, radius*d, nextFloat(), if (moving) 5f + nextFloat()*9f else 0f,
                nextFloat()*48-24, .86f + nextFloat()*.32f)
        }
    }

    private val body = Path().apply {
        moveTo(-.06f,-1f)
        cubicTo(.56f,-1.04f, .98f,-.5f, 1f,.03f)
        cubicTo(1.02f,.65f, .57f,1f, -.06f,.98f)
        cubicTo(-.7f,.97f, -1.06f,.61f, -.99f,-.08f)
        cubicTo(-.94f,-.61f, -.57f,-.96f, -.06f,-1f)
        close()
    }
    private val lens = Brush.radialGradient(
        0f to Color(0x489dd9ff), .46f to Color(0x362b4c6a),
        .81f to Color(0xad020b19), 1f to Color(0x70345974),
        center = Offset(.08f,.23f), radius = 1.18f,
    )
    private val rim = Brush.verticalGradient(
        listOf(Color(0xbde5f5ff),Color(0x373f638d),Color(0x99325c7c)), -1f, 1f)
    private val focus = Path().apply {
        moveTo(-.72f,.32f)
        cubicTo(-.44f,.67f, .28f,.68f, .83f,.08f)
        cubicTo(.71f,.94f, -.4f,1.15f, -.72f,.32f)
        close()
    }
    private val glint = Path().apply {
        moveTo(-.72f,-.27f)
        cubicTo(-.65f,-.66f, -.23f,-.9f, .13f,-.72f)
        cubicTo(-.26f,-.7f, -.37f,-.39f, -.58f,-.23f)
        quadraticTo(-.76f,-.14f, -.72f,-.27f)
    }
    private val outline = Stroke(.085f)
    // A sliding drop narrows at its pinned upper edge and pools at the bottom.
    private val sliding = Path().apply {
        moveTo(-.12f, -1.34f)
        cubicTo(.19f, -1.39f, .29f, -.94f, .53f, -.62f)
        cubicTo(1.47f, .46f, .83f, 1.03f, -.04f, 1f)
        cubicTo(-.93f, .99f, -1.33f, .38f, -.76f, -.43f)
        cubicTo(-.45f, -.87f, -.39f, -1.29f, -.12f, -1.34f)
        close()
    }
    private data class Bead(val at: Float, val size: Float, val lateral: Float)
    private val residue = Random(621).run {
        List(drops.count { it.period > 0f }) {
            List(17) { Bead(nextFloat(), .09f + nextFloat().pow(2)*.25f, nextFloat() - .5f) }
        }
    }

    private fun DrawScope.bead(p: Offset, r: Float, stretch: Float, angle: Float,
                               opacity: Float, tilt: Offset, tint: Color, running: Boolean) {
        if (r < .55f || opacity < .012f) return
        val shape = if (running) sliding else body
        translate(p.x, p.y) {
            rotate(angle, Offset.Zero) {
                scale(r, r*stretch, Offset.Zero) {
                    translate(.10f,.27f) { drawCircle(shadow,1.38f,Offset.Zero,opacity) }
                    drawPath(shape,lens,alpha=opacity)
                    drawPath(shape,rim,alpha=.72f*opacity,style=outline)
                    drawPath(focus,tint,alpha=.47f*opacity)
                    translate(-.13f*tilt.x, -.09f*tilt.y) {
                        drawPath(glint,Color.White,alpha=.9f*opacity)
                        if (r > 2*d) drawCircle(Color.White,.105f,Offset(.34f,-.57f),alpha=.73f*opacity)
                    }
                }
            }
        }
    }

    private val shadow = Brush.radialGradient(listOf(Color(0x9c00030b),Color.Transparent),
        center = Offset.Zero, radius = 1.38f)

    fun draw(scope: DrawScope, seconds: Float, tilt: Offset, intensity: Float, wind: Float, tint: Color) = with(scope) {
        drops.forEachIndexed { index, drop ->
            val opacity = (intensity*1.72f - (index%10)*.135f).coerceIn(0f,1f)
            if (opacity <= 0f) return@forEachIndexed
            val moving = drop.period > 0
            val phase = if (moving) (seconds/drop.period + drop.phase)%1f else 1f
            val travel = ((phase-.23f)/.77f).coerceIn(0f,1f)
            val build = if (moving) min(1f,phase*5) else 1f
            val r = drop.radius*(.65f + .44f*intensity)*build
            if (r < .4f) return@forEachIndexed
            val t = if (moving) travel*travel else 0f
            val slant = wind*.34f - tilt.x*.055f
            fun position(u: Float) = drop.start + Offset(
                sin(u*12 + index)*r + slant*u*h, u*(h + r*3)
            )
            if (!moving) {
                val p = drop.start
                val edge = max(abs(2*p.x/w - 1), abs(2*p.y/h - 1)).pow(4)
                bead(p, r*(.55f + .55f*edge), drop.aspect, drop.angle,
                    opacity*(.32f + .68f*edge), tilt, tint, false)
                return@forEachIndexed
            }
            // Spots stay where the drop passed. Fade them before the trajectory loops.
            for (spot in residue[index]) {
                val age = t - spot.at
                if (age <= 0f || age >= .34f) continue
                val fade = min(1f, (1f-t)*12f) * (1f - age/.34f)
                val point = position(spot.at) + Offset(spot.lateral*r, 0f)
                bead(point, r*spot.size, 1f, drop.angle, opacity*fade*.76f, tilt, tint, false)
            }
            val slope = (12*r*cos(t*12 + index) + slant*h)/(h + r*3)
            bead(position(t), r, 1f + .32f*travel, -atan(slope)*57.296f,
                opacity, tilt, tint, travel > 0f)
        }
    }
}
