package com.vabugeode.app.ui.screens

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.os.SystemClock
import android.view.Surface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.data.Weather
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.TermButton
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlin.math.*
import kotlin.random.Random

private enum class Effect(val title: String, val default: Boolean = true) {
    LIGHT("Свет по солнцу"), TILT("Блик при наклоне"), RAIN("Капли по прогнозу"),
    FROST("Иней при минусе"), STATIC("Без движения", false),
}

@Composable
private fun rememberEffects(): Set<Effect> {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("home-glass", Context.MODE_PRIVATE) }
    fun read() = Effect.entries.filterTo(mutableSetOf()) { prefs.getBoolean(it.name, it.default) }
    var effects by remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> effects = read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return effects
}

private enum class Preview(val title: String, val scene: GlassScene) {
    SUNSET("Закат", GlassScene(GlassLight.SUNSET)),
    RAIN("Дождь", GlassScene(surface = GlassSurface.RAIN)),
    FROST("Иней", GlassScene(surface = GlassSurface.FROST)),
    NIGHT("Ночь", GlassScene(GlassLight.NIGHT)),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GlassSettings() {
    val context = LocalContext.current
    val effects = rememberEffects()
    var expanded by rememberSaveable { mutableStateOf(false) }
    Panel {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Живое стекло", Modifier.weight(1f), color = Palette.Text)
            Text(if (expanded) "Свернуть" else "Настроить", style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
        }
        if (expanded) {
            var preview by rememberSaveable { mutableStateOf(Preview.SUNSET) }
            Box(
                Modifier.fillMaxWidth().height(104.dp).recessedDisplay()
                    .then(glass(preview.scene, effects)), contentAlignment = Alignment.Center,
            ) {
                Text("Образец · ${preview.title}", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Preview.entries.forEach { option ->
                    TermButton(option.title, Palette.Geo, selected = preview == option) { preview = option }
                }
            }
            Effect.entries.forEach { effect ->
                val enabled = effect in effects
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(enabled, role = Role.Switch) {
                        context.getSharedPreferences("home-glass", Context.MODE_PRIVATE)
                            .edit().putBoolean(effect.name, it).apply()
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(effect.title, Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
                    Switch(enabled, onCheckedChange = null)
                }
            }
            Text(
                "На главной свет зависит от восхода и заката, иней — от температуры прибора. Капли показывают прогноз на день, а не дождь в эту минуту.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
            )
        }
    }
}

@Composable
internal fun homeGlass(
    sun: SunSchedule?, deviceTime: Long, temperature: Double, live: Boolean, forecast: Weather.Forecast?,
): Modifier {
    val effects = rememberEffects()
    val scene = glassScene(sun, deviceTime, temperature, live, forecast, System.currentTimeMillis())
    return glass(scene, effects)
}

@Composable
private fun rememberTilt(enabled: Boolean): State<Offset> {
    val tilt = remember(enabled) { mutableStateOf(Offset.Zero) }
    if (!enabled) return tilt
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(context, view) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            private var filtered = Offset.Zero
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0] / SensorManager.GRAVITY_EARTH
                val y = event.values[1] / SensorManager.GRAVITY_EARTH
                if (!x.isFinite() || !y.isFinite()) return
                val rotated = when (view.display?.rotation) {
                    Surface.ROTATION_90 -> Offset(-y, x)
                    Surface.ROTATION_180 -> Offset(-x, -y)
                    Surface.ROTATION_270 -> Offset(y, -x)
                    else -> Offset(x, y)
                }
                filtered += (rotated - filtered) * .22f
                val next = Offset(filtered.x.coerceIn(-1f, 1f), filtered.y.coerceIn(-1f, 1f))
                if ((next - tilt.value).getDistance() > .009f) tilt.value = next
            }
        }
        if (sensor != null) sensors?.registerListener(listener, sensor, 50_000)
        onDispose { sensors?.unregisterListener(listener) }
    }
    return tilt
}

@Composable
private fun glass(source: GlassScene, effects: Set<Effect>): Modifier {
    val light = if (Effect.LIGHT in effects) source.light else GlassLight.DAY
    val surface = when (source.surface) {
        GlassSurface.RAIN -> if (Effect.RAIN in effects) source.surface else GlassSurface.CLEAR
        GlassSurface.FROST -> if (Effect.FROST in effects) source.surface else GlassSurface.CLEAR
        GlassSurface.CLEAR -> GlassSurface.CLEAR
    }
    if (effects.none { it != Effect.STATIC }) return Modifier
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var visible by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val power = context.getSystemService(PowerManager::class.java)
    var saving by remember(context) { mutableStateOf(power?.isPowerSaveMode == true) }
    val active = visible && lifecycle == Lifecycle.State.RESUMED && Effect.STATIC !in effects
    if (active) {
        DisposableEffect(context) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    saving = power?.isPowerSaveMode == true
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            saving = power?.isPowerSaveMode == true
            onDispose { context.unregisterReceiver(receiver) }
        }
    }
    val motion = active && !saving && ValueAnimator.areAnimatorsEnabled()
    val tilt = rememberTilt(motion && Effect.TILT in effects)
    val clock = remember(surface) { mutableFloatStateOf(0f) }
    LaunchedEffect(surface, motion) {
        if (!motion || surface == GlassSurface.CLEAR) return@LaunchedEffect
        val start = SystemClock.elapsedRealtime() - (clock.floatValue * 1000).toLong()
        while (surface == GlassSurface.RAIN || clock.floatValue < 3f) {
            delay(50)
            clock.floatValue = (SystemClock.elapsedRealtime() - start) / 1000f
        }
    }
    val warm = light == GlassLight.DAWN || light == GlassLight.SUNSET
    val night = light == GlassLight.NIGHT
    val brightness = if (warm) source.strength else 1f
    val tint = when (light) {
        GlassLight.SUNSET -> Palette.Sunset
        GlassLight.DAWN -> Palette.Sunrise
        GlassLight.NIGHT -> Color(0xff939eff)
        else -> Palette.Geo
    }
    return Modifier.onGloballyPositioned { visible = !it.boundsInWindow().isEmpty }
        .drawWithCache {
            val w = size.width
            val h = size.height
            val d = density
            val rim = Path().apply {
                moveTo(19*d, 7*d)
                quadraticTo(w/2, d, w - 19*d, 7*d)
                quadraticTo(w - 7*d, 7*d, w - 7*d, 19*d)
                quadraticTo(w - d, h/2, w - 7*d, h - 19*d)
                quadraticTo(w - 7*d, h - 7*d, w - 19*d, h - 7*d)
                quadraticTo(w/2, h - d, 19*d, h - 7*d)
                quadraticTo(7*d, h - 7*d, 7*d, h - 19*d)
                quadraticTo(d, h/2, 7*d, 19*d)
                quadraticTo(7*d, 7*d, 19*d, 7*d)
                close()
            }
            val glow = Brush.radialGradient(
                0f to tint.copy(alpha = if (warm) .46f else .24f),
                .34f to tint.copy(alpha = if (warm) .2f else .1f),
                1f to tint.copy(alpha = 0f),
                center = Offset.Zero, radius = w * .67f,
            )
            val streak = Brush.radialGradient(
                listOf(Color.White.copy(alpha = .46f), tint.copy(alpha = .17f), tint.copy(alpha = 0f)),
                center = Offset.Zero, radius = w * .21f,
            )
            val stars = if (night) {
                val r = Random(737)
                List(58) { Offset(r.nextFloat() * w, r.nextFloat() * h) }
            } else emptyList()
            val frost = if (surface == GlassSurface.FROST) frostPath(w, h, d) else null
            val beads = if (surface == GlassSurface.RAIN) rainDrops(w, h, d) else emptyList()
            onDrawBehind {
                val offset = tilt.value
                clipPath(rim) {
                    if (night) {
                        drawRect(Color(0x75030820))
                        stars.forEachIndexed { index, point ->
                            val strong = index % 8 == 0
                            drawCircle(Palette.Geo, d * if (strong) .98f else .57f, point + offset * (index % 4 * d),
                                alpha = if (strong) .65f else .32f)
                        }
                    }
                    if (warm || night || Effect.LIGHT in effects) {
                        val side = if (light == GlassLight.SUNSET) .84f else .23f
                        translate(w * side - offset.x * w * .24f, offset.y * 4*d) {
                            scale(1f, .34f, Offset.Zero) { drawCircle(glow, w * .67f, Offset.Zero, brightness) }
                        }
                    }
                    if (Effect.TILT in effects) {
                        val x = (.38f - offset.x * .35f) * w
                        translate(x, (4 + 3*offset.y)*d) {
                            scale(1f, .08f, Offset.Zero) { drawCircle(streak, w * .21f, Offset.Zero) }
                        }
                        translate(w - x, h - 5*d) {
                            scale(.8f, .06f, Offset.Zero) { drawCircle(streak, w * .21f, Offset.Zero, .52f) }
                        }
                    }
                    if (frost != null) {
                        val growth = if (motion) .32f + .68f * (clock.floatValue / 3).coerceIn(0f,1f) else 1f
                        drawPath(frost, Palette.Cold, alpha = .18f * growth, style = Stroke(2.4f*d))
                        drawPath(frost, Color(0xffbdecff), alpha = .84f * growth, style = Stroke(.67f*d))
                    }
                    for (bead in beads) drawBead(bead, clock.floatValue, offset)
                }
            }
        }
}

/** Thin fern branches growing from the physical perimeter only. */
private fun frostPath(w: Float, h: Float, density: Float): Path {
    val r = Random(134)
    val path = Path()
    fun branch(root: Offset, angle: Float, length: Float, depth: Int) {
        val delta = Offset(cos(angle), sin(angle)) * length
        path.moveTo(root.x, root.y)
        path.lineTo(root.x + delta.x, root.y + delta.y)
        if (depth == 0) return
        for (i in 1..3) {
            val node = root + delta * (i * .23f)
            for (sign in listOf(-1, 1)) {
                branch(node, angle + sign * .94f, length * (.45f - i * .058f) * (.7f + r.nextFloat() * .3f), depth - 1)
            }
        }
    }
    for (side in 0..3) {
        val length = if (side % 2 == 0) w else h
        val count = (length / (7*density)).toInt()
        repeat(count) {
            val t = (it + r.nextFloat()) / count
            val point = when (side) {
                0 -> Offset(t*w, 4*density)
                1 -> Offset(w - 4*density, t*h)
                2 -> Offset(t*w, h - 4*density)
                else -> Offset(4*density, t*h)
            }
            val extent = 4f + 9f * r.nextFloat() + 10f * abs(2*t - 1).pow(4)
            branch(point, (side + 1) * (PI.toFloat()/2) + (r.nextFloat() - .5f) * 1.24f,
                extent * density, if (it % 3 == 0) 2 else 1)
        }
    }
    return path
}

private data class Bead(val start: Offset, val radius: Float, val phase: Float, val period: Float)

private fun rainDrops(w: Float, h: Float, d: Float): List<Bead> {
    val random = Random(727)
    return List(64) { index ->
        val side = index % 2
        val lane = if (side == 0) 1 else -1
        val x = side * w + lane * (6 + random.nextFloat() * 12) * d
        val movable = index < 6
        val center = when {
            movable -> Offset(x, 6*d)
            index < 32 -> Offset(x, random.nextFloat()*h)
            else -> Offset(random.nextFloat()*w, side * h + lane * (5 + random.nextFloat()*9)*d)
        }
        Bead(center, d * (if (movable) 2.5f + random.nextFloat() else .72f + random.nextFloat() * 1.65f),
            random.nextFloat(), if (movable) 7f + random.nextFloat() * 11f else 0f)
    }
}

private fun DrawScope.drawBead(bead: Bead, seconds: Float, tilt: Offset) {
    val radius = bead.radius
    val sliding = bead.period > 0
    // A droplet hangs, then accelerates under gravity, leaving a thinning meniscus.
    val progress = if (sliding) ((seconds / bead.period + bead.phase) % 1f - .28f).coerceAtLeast(0f) / .72f else 0f
    val point = bead.start + Offset(
        if (sliding) (sin(progress * 9f) - tilt.x) * radius else 0f,
        progress * progress * size.height,
    )
    if (progress > .04f) {
        drawLine(Palette.Geo.copy(alpha = .16f), point - Offset(0f, radius*progress*9), point, radius*.7f)
    }
    drawCircle(Color(0x9e040b17), radius, point)
    drawCircle(Color(0x686198bd), radius, point, style = Stroke(radius * .2f))
    drawCircle(Color(0x994b95ba), radius * .62f, point + Offset(.14f, .29f)*radius)
    drawCircle(Color(0xdeebfaff), radius * .27f, point - Offset(.28f + tilt.x*.17f, .34f)*radius)
}
