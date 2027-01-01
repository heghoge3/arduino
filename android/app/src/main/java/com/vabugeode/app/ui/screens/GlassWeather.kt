package com.vabugeode.app.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.*
import kotlin.random.Random

internal class WipeTrail {
    private class Trace(val path: Path, var at: Long, var last: Offset, var count: Int = 0)
    private val traces = ArrayDeque<Trace>()
    private var frame by mutableLongStateOf(0L)
    val visible: Boolean get() = frame > 0L

    private fun start(at: Offset) {
        if (traces.size >= 8) traces.removeFirst()
        frame = SystemClock.elapsedRealtime().coerceAtLeast(1)
        traces.addLast(Trace(Path().apply { moveTo(at.x, at.y) }, frame, at))
    }
    private fun move(at: Offset) {
        val t = traces.lastOrNull() ?: return start(at)
        if ((at-t.last).getDistance() < 2f) return
        if (++t.count > 240) return start(at)
        val middle = (at + t.last) * .5f
        t.path.quadraticTo(t.last.x, t.last.y, middle.x, middle.y)
        t.last = at
        frame = SystemClock.elapsedRealtime()
        t.at = frame
    }
    fun tick() {
        val now = SystemClock.elapsedRealtime()
        while (traces.isNotEmpty() && now - traces.first().at >= 18_000) traces.removeFirst()
        frame = if (traces.isEmpty()) 0 else now
    }

    // Only claim a sideways drag. The page retains vertical scrolling and taps.
    fun input() = Modifier.pointerInput(this) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false)
            var wiping = false
            while (true) {
                val point = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                if (point.isConsumed || !point.pressed) break
                val delta = point.position - first.position
                if (!wiping) {
                    if (delta.getDistance() < viewConfiguration.touchSlop) continue
                    if (abs(delta.y) > abs(delta.x)) break
                    start(first.position)
                    wiping = true
                }
                move(point.position)
                point.consume()
            }
        }
    }

    fun clear(scope: DrawScope) = with(scope) {
        val now = frame
        traces.forEach { trace ->
            val t = ((now - trace.at - 3200) / 14800f).coerceIn(0f,1f)
            val a = 1f - t*t*(3-2*t)
            val width = 48.dp.toPx() * (.46f + .54f*a)
            // Six concentric strokes soften the wet rim. The centre closes last.
            for (i in 0..5) {
                drawPath(trace.path, Color.Black, alpha = a*(.11f+i*.12f),
                    style = Stroke(width*(1.15f-.12f*i), cap=StrokeCap.Round, join=StrokeJoin.Round),
                    blendMode = BlendMode.DstOut)
            }
        }
    }
}

@Composable
internal fun rememberWipe(enabled: Boolean, motion: Boolean): WipeTrail? {
    if (!enabled) return null
    val trail = remember { WipeTrail() }
    val wiping by remember { derivedStateOf { trail.visible } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, wiping, motion) {
        if (!wiping) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            trail.tick() // A trace may already have expired during a pause.
            while (trail.visible) {
                delay(if (motion) 80 else 1000)
                trail.tick()
            }
        }
    }
    return trail
}

// Cache the atmosphere and particle seeds at the display's physical size.
internal class GlassWeather(private val w: Float, private val h: Float, private val d: Float) {
    private val random = Random(621)
    private val flecks by lazy { List(128) { Offset(random.nextFloat(), random.nextFloat()) } }
    private fun mist(color: Color) = Brush.radialGradient(
        listOf(color, color.copy(alpha=0f)), center = Offset.Zero, radius = w*.5f)
    private val shade = mist(Color(0xff020918))
    private val vapor = mist(Color(0xffbdd3db))
    private val electric = mist(Color(0xffabaaff))
    private val snowBank = Brush.verticalGradient(listOf(Color.Transparent, Color(0xffe6f4ff)), h-20*d, h)
    private val veil = Brush.verticalGradient(listOf(Color(0xffc7ebff), Color.Transparent, Color.Transparent,
        Color(0xffa8daf9)), 0f, h)
    private val layer = Paint()
    private val bounds = Rect(0f,0f,w,h)
    private fun DrawScope.puff(brush: Brush, at: Offset, alpha: Float, height: Float) {
        translate(at.x,at.y) {
            scale(1f, height, Offset.Zero) { drawCircle(brush,w*.5f,Offset.Zero,alpha.coerceIn(0f,1f)) }
        }
    }

    // Soft nested silhouettes share a drifting crest, so the gold core follows
    // the red outer tongue. A slow travelling wave breaks up the lower edge.
    private val fire = Path()
    private val embers by lazy {
        listOf(
            Brush.verticalGradient(listOf(Color.Transparent,Color(0xffe83510)), h-47*d, h),
            Brush.verticalGradient(listOf(Color.Transparent,Color(0xffff731a)), h-32*d, h),
            Brush.verticalGradient(listOf(Color.Transparent,Color(0xffffd253)), h-20*d, h),
        )
    }

    private fun DrawScope.heatHaze(time: Float, strength: Float) {
        val n = (w / (20*d)).roundToInt().coerceIn(8,28)
        val pitch = w/n
        val base = h + d*2
        drawRect(embers[0],alpha=.085f*strength)
        for (i in 0 until n) {
            val phase = time*(.83f+.29f*sin(2.97f*i)) + i*4.12f
            val wave = sin(phase*.79f+time*.41f)
            val root = pitch*(i+.5f+.18f*sin(phase*.72f))
            val height = min(.31f*h, d*(31f+8f*sin(i*7.52f)+7f*wave+4f*sin(phase*1.73f)))
            val bend = pitch*(.26f*sin(phase*1.4f)+.23f*cos(i*1.9f+time*.6f))
            val lean = pitch*(.42f*cos(phase)+.17f*sin(time+.4f*i))
            val width = pitch*(.82f+.15f*sin(phase+.91f))
            for (layer in 0..5) {
                val k = 1f-layer*.115f
                val top = base-height*k*(.6f+.4f*strength)
                val shoulder = base-(base-top)*.34f
                val throat = base-(base-top)*.63f
                val tip = root + lean*k
                val mid = root + bend*k
                val r = width*k
                fire.reset()
                fire.moveTo(root-r,base)
                fire.cubicTo(root-r*.88f,shoulder,mid-r*.22f,shoulder,mid-r*.18f,throat)
                fire.cubicTo(mid-r*.16f,throat-(base-top)*.13f,tip-r*.05f,top+d*5,tip,top)
                fire.cubicTo(tip+r*.15f,top+d*4,mid+r*.24f,throat-d*2,mid+r*.25f,throat)
                fire.cubicTo(mid+r*.34f,shoulder,root+r*.96f,base-d*10,root+r,base)
                fire.close()
                drawPath(fire,embers[layer/2],alpha=(.055f+.012f*wave)*strength)
            }
        }
    }

    fun sky(scope: DrawScope, seconds: Float, clouds: Float, wind: Float, storm: Float, hot: Float) = with(scope) {
        if (clouds > 0f) {
            repeat(6) { i ->
                val x = ((i*.373f + seconds*(.008f + .032f*wind)*(1+i%3*.12f))%2f-.5f)*w
                val y = (.14f + .3f*(i%3))*h
                puff(shade, Offset(x,y),clouds*.65f, .52f)
                puff(vapor,Offset(x,y-.15f*h),clouds*.15f,.25f)
            }
        }
        if (storm > 0f) {
            drawRect(Color(0xff17153e),alpha=storm*.32f)
            val phase = (seconds + 3f) % 17f
            val flash = if (phase < 3f) sin(phase*PI.toFloat()/3).pow(2) else 0f
            puff(electric,Offset(w*.68f,0f),(.22f+.34f*flash)*storm,.62f)
        }
        if (hot > 0f) heatHaze(seconds, hot)
        if (wind > .35f) repeat(14) { i ->
            val p = flecks[i]
            val x = ((seconds*(.3f+wind*.6f)+p.x)*1.4f%1.4f-.2f)*w
            val y = p.y*h+sin(seconds*2+i)*d*4
            drawLine(Color(0xffc5eaff), Offset(x,y),Offset(x+wind*32*d,y-1.6f*d),
                d*.65f, alpha=(wind-.35f)*.34f, cap=StrokeCap.Round)
        }
    }

    // Each crystal is a single cached path. The smaller background snow needs
    // fewer branches and a heavier relative stroke to survive downsampling.
    private val crystals by lazy {
        List(4) { kind ->
            Path().apply {
                for (i in 0..5) {
                    val a = i * PI.toFloat() / 3
                    val axis = Offset(cos(a),sin(a))
                    val normal = Offset(-axis.y,axis.x)
                    fun line(from: Offset, to: Offset) {
                        moveTo(from.x,from.y)
                        lineTo(to.x,to.y)
                    }
                    line(Offset.Zero,axis)
                    if (kind == 0) continue
                    for (sign in listOf(-1f,1f)) {
                        val side = normal*sign
                        when (kind) {
                            1 -> line(axis*.5f,axis*.78f + side*.26f)
                            2 -> {
                                line(axis*.39f,axis*.6f + side*.25f)
                                line(axis*.67f,axis*.87f + side*.16f)
                            }
                            else -> {
                                line(axis*.52f,axis*.76f + side*.18f)
                                line(axis*.35f,axis*.175f + side*.303f)
                                line(axis*.88f,axis*.97f + side*.09f)
                            }
                        }
                    }
                }
            }
        }
    }
    private val iceStrokes = listOf(.39f,.21f,.145f,.12f).map { Stroke(it,cap=StrokeCap.Round) }

    private fun DrawScope.crystal(at: Offset, radius: Float, turn: Float, variant: Int, alpha: Float) {
        if (alpha < .01f || radius <= 0f) return
        translate(at.x,at.y) {
            rotate(turn,Offset.Zero) {
                scale(radius,radius,Offset.Zero) {
                    drawPath(crystals[variant],Color(0xffe6f8ff),alpha=alpha,style=iceStrokes[variant])
                }
            }
        }
    }

    fun snowfall(scope: DrawScope, seconds: Float, amount: Float, wind: Float, cold: Float) = with(scope) {
        if (amount <= 0f) return@with
        flecks.forEachIndexed { i,p ->
            val alpha = (amount*108-i).coerceIn(0f,1f)
            if (alpha <= 0f) return@forEachIndexed
            val level = i%9
            val near = level/8f
            val phase = seconds*(.064f+.13f*near)
            val sway = sin(phase*8+i)
            val x = ((p.x + phase*wind*1.52f + .024f*sway + 1)%1f)*w
            val y = ((p.y+phase)%1f)*h
            val radius = (1.05f + near*near*4.85f)*d
            val variant = when (level) {
                in 0..3 -> 0
                in 4..6 -> 1
                else -> 2 + i%2
            }
            val angle = 360f*p.x + (if (i%2 == 0) 1 else -1)*phase*135f + 12*sway
            crystal(Offset(x,y),radius,angle,variant,alpha*(.27f+.5f*near))
            if (i%8 == 3) {
                val melt = (p.y+seconds*.072f)%1f
                val at = Offset(w*p.x, if (i%16==3) h-12*d else 12*d)
                crystal(at,(6.8f-3f*melt)*d,360f*p.y,2+(i/8)%2,alpha*.67f*sin(PI.toFloat()*melt))
            }
        }
        if (cold > 0f) drawRect(snowBank,alpha=amount*cold*.64f)
    }

    fun surface(scope: DrawScope, seconds: Float, fog: Float, humidity: Float, wind: Float,
                frost: Float, trail: WipeTrail?, crystals: () -> Unit) = with(scope) {
        if (fog + humidity + frost <= 0f) return@with
        val wipe = trail?.visible == true
        if (wipe) drawContext.canvas.saveLayer(bounds,layer)
        if (fog > 0f) {
            drawRect(Color(0xffc1d9e7),alpha=.075f*fog)
            repeat(5) { i ->
                val x = ((i*.41f+seconds*(.011f+.032f*wind))%2f-.5f)*w
                puff(vapor,Offset(x,h*(.18f+i*.19f)),fog*.235f,.42f)
            }
        }
        val dew = max(fog,humidity)
        if (dew > 0f) {
            drawRect(veil,alpha=.16f*dew)
            flecks.forEachIndexed { i,p ->
                val y = (if(i%2==0) .16f*p.y else 1f-.16f*p.y)*h
                drawCircle(Color(0xffdbf6ff),d*(.36f+p.y*.63f),Offset(w*p.x,y),alpha=dew*.37f)
            }
        }
        if (frost > 0f) crystals()
        if (wipe) {
            trail?.clear(this)
            drawContext.canvas.restore()
        }
    }
}
