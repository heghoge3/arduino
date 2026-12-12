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
    LaunchedEffect(wiping, motion) {
        while (trail.visible) {
            delay(if (motion) 80 else 1000)
            trail.tick()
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
    private val heat = mist(Color(0xffff6e27))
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
        if (hot > 0f) {
            puff(heat,Offset(w*.4f,h), hot*.4f,.42f)
            repeat(15) { i ->
                val x = w * ((i+.5f)/15f)
                val shift = sin(seconds*1.6f+i)*d*4
                drawLine(Color(0xffffbd72),Offset(x,h),Offset(x+shift,h-d*(10+5*cos(seconds+i))),
                    1.5f*d, alpha=.12f*hot)
            }
        }
        if (wind > .35f) repeat(14) { i ->
            val p = flecks[i]
            val x = ((seconds*(.3f+wind*.6f)+p.x)*1.4f%1.4f-.2f)*w
            val y = p.y*h+sin(seconds*2+i)*d*4
            drawLine(Color(0xffc5eaff), Offset(x,y),Offset(x+wind*32*d,y-1.6f*d),
                d*.65f, alpha=(wind-.35f)*.34f, cap=StrokeCap.Round)
        }
    }

    fun snowfall(scope: DrawScope, seconds: Float, amount: Float, wind: Float, cold: Float) = with(scope) {
        if (amount <= 0f) return@with
        val white = Color(0xffdef5ff)
        flecks.forEachIndexed { i,p ->
            val alpha = (amount*128-i).coerceIn(0f,1f)
            if (alpha <= 0f) return@forEachIndexed
            val near = i%4/3f
            val phase = seconds*(.08f+.16f*near)
            val x = ((p.x + phase*wind*1.7f + .022f*sin(phase*7+i)+1)%1f)*w
            val y = ((p.y+phase)%1f)*h
            val r = (.52f+near*1.3f)*d
            val at = Offset(x,y)
            if (near > .9f) drawCircle(white,2*r,at,alpha=.12f*alpha)
            drawCircle(white,r,at,alpha=alpha*(.25f+near*.43f))
            if (i%6 == 0) {
                val melt = (p.y+seconds*.09f)%1f
                drawCircle(white,r*(1.5f-melt),Offset(w*p.x, (if (i%12==0) h-12*d else 12*d)),
                    alpha=alpha*.48f*sin(PI.toFloat()*melt))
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
