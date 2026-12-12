package com.vabugeode.app.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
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
            val start = when {
                moving -> Offset(if (i < 6) (if (i%2 == 0) depth else w-depth) else along*w, 5*d)
                i%4 == 0 -> Offset(depth, along*h)
                i%4 == 1 -> Offset(w-depth, along*h)
                i%4 == 2 -> Offset(along*w, depth)
                else -> Offset(along*w, h-depth)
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
    private val trail = Path()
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
            val dx = if (moving) (sin(t*12 + index)*r + slant*t*h) else 0f
            val p = drop.start + Offset(dx,t*(h + r*3))
            val stretch = if (moving) 1f + .7f*travel else drop.aspect
            if (moving && t > .01f) {
                val length = min(t*h, r*(3+travel*9))
                val x = p.x - length*slant
                val y = p.y - length
                trail.reset()
                trail.moveTo(x,y)
                trail.quadraticTo(x + sin(t*11)*r, y+length*.55f, p.x,p.y)
                drawPath(trail,tint,alpha=.105f*opacity,style=Stroke(r*.74f,cap=StrokeCap.Round))
                drawPath(trail,tint,alpha=.18f*opacity,style=Stroke(r*.16f,cap=StrokeCap.Round))
            }
            translate(p.x,p.y) {
                rotate(if (moving) -slant*55f else drop.angle, Offset.Zero) {
                    scale(r, r*stretch, Offset.Zero) {
                        translate(.10f,.27f) { drawCircle(shadow,1.38f,Offset.Zero,opacity) }
                        drawPath(body,lens,alpha=opacity)
                        drawPath(body,rim,alpha=opacity,style=outline)
                        drawPath(focus,tint,alpha=.54f*opacity)
                        translate(-.13f*tilt.x, -.09f*tilt.y) {
                            drawPath(glint,Color.White,alpha=.93f*opacity)
                            drawCircle(Color.White,.105f,Offset(.34f,-.57f),alpha=.81f*opacity)
                        }
                    }
                }
            }
        }
    }
}
