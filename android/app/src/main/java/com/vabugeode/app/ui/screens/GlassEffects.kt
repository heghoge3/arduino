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
                    .then(glass(preview.scene, effects, preview = true)), contentAlignment = Alignment.Center,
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
    var frozen by rememberSaveable { mutableStateOf(false) }
    val ice = if (live) iceLevel(temperature, frozen) else 0f
    SideEffect { if (live && temperature.isFinite()) frozen = ice > 0f }
    return glass(scene, effects, cold = ice)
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

// Update the drawing layer only. Hold a melting edge through brief telemetry gaps.
@Composable
private fun layerOpacity(
    target: Float, motion: Boolean, instant: Boolean, rise: Long, fall: Long, hold: Long = 0,
): State<Float> {
    val value = remember { mutableFloatStateOf(if (instant) target else 0f) }
    LaunchedEffect(target, motion, instant) {
        if (instant) {
            value.floatValue = target
            return@LaunchedEffect
        }
        if (!motion || value.floatValue == target) return@LaunchedEffect
        if (target == 0f && hold > 0) delay(hold)
        var previous = SystemClock.elapsedRealtime()
        while (value.floatValue != target) {
            delay(50)
            val now = SystemClock.elapsedRealtime()
            val old = value.floatValue
            value.floatValue = approachGlass(old, target, now - previous, if (target > old) rise else fall)
            previous = now
        }
    }
    return value
}

@Composable
private fun glass(source: GlassScene, effects: Set<Effect>, cold: Float = 0f, preview: Boolean = false): Modifier {
    val light = if (Effect.LIGHT in effects) source.light else GlassLight.DAY
    val iceTarget = when {
        Effect.FROST !in effects -> 0f
        preview && source.surface == GlassSurface.FROST -> 1f
        else -> cold
    }
    val raining = Effect.RAIN in effects && source.surface == GlassSurface.RAIN && iceTarget == 0f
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
    val instant = preview || saving || Effect.STATIC in effects || !ValueAnimator.areAnimatorsEnabled()
    val ice = layerOpacity(iceTarget, motion, instant, 48_000, 76_000, 12_000)
    val rain = layerOpacity(if (raining) 1f else 0f, motion, instant, 4200, 6200, 2000)
    val night = layerOpacity(if (light == GlassLight.NIGHT) 1f else 0f, motion, instant, 5200, 5200)
    val dawn = layerOpacity(if (light == GlassLight.DAWN) source.strength else 0f, motion, instant, 3800, 3800)
    val dusk = layerOpacity(if (light == GlassLight.SUNSET) source.strength else 0f, motion, instant, 3800, 3800)
    val clock = remember { mutableFloatStateOf(0f) }
    val wet by remember { derivedStateOf { rain.value > 0f } }
    LaunchedEffect(wet, motion) {
        if (!motion || !wet) return@LaunchedEffect
        val start = SystemClock.elapsedRealtime() - (clock.floatValue * 1000).toLong()
        while (true) {
            delay(50)
            clock.floatValue = (SystemClock.elapsedRealtime() - start) / 1000f
        }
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
            fun glow(tint: Color, warm: Boolean) = Brush.radialGradient(
                0f to tint.copy(alpha = if (warm) .46f else .24f),
                .34f to tint.copy(alpha = if (warm) .2f else .1f),
                1f to tint.copy(alpha = 0f),
                center = Offset.Zero, radius = w * .67f,
            )
            val daylight = glow(Palette.Geo, false)
            val sunrise = glow(Palette.Sunrise, true)
            val sunset = glow(Palette.Sunset, true)
            val moonlight = glow(Color(0xff889aff), true)
            val tint = Palette.Geo
            val streak = Brush.radialGradient(
                listOf(Color.White.copy(alpha = .46f), tint.copy(alpha = .17f), tint.copy(alpha = 0f)),
                center = Offset.Zero, radius = w * .21f,
            )
            val stars = lazy {
                val r = Random(737)
                List(82) { Offset(r.nextFloat() * w, r.nextFloat() * h) }
            }
            val frost = lazy { frostPaths(w, h, d) }
            val beads = lazy { rainDrops(w, h, d) }
            onDrawBehind {
                val offset = tilt.value
                clipPath(rim) {
                    val dark = night.value
                    if (dark > 0f) {
                        drawRect(Color(0xff030724), alpha = .62f * dark)
                        stars.value.forEachIndexed { index, point ->
                            val strong = index % 8 == 0
                            val at = point + offset * (index % 4 * d)
                            if (strong) drawCircle(Palette.Geo, 2.3f * d, at, alpha = .075f * dark)
                            drawCircle(Palette.Geo, d * if (strong) 1.06f else .62f, at,
                                alpha = dark * if (strong) .82f else .4f)
                        }
                    }
                    if (Effect.LIGHT in effects) {
                        fun shine(brush: Brush, side: Float, alpha: Float) {
                            if (alpha <= 0f) return
                            translate(w * side - offset.x * w * .24f, offset.y * 4*d) {
                                scale(1f, .34f, Offset.Zero) { drawCircle(brush, w * .67f, Offset.Zero, alpha) }
                            }
                        }
                        shine(daylight, .23f, 1f - dark - dawn.value - dusk.value)
                        shine(moonlight, .23f, dark)
                        shine(sunrise, .23f, dawn.value)
                        shine(sunset, .84f, dusk.value)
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
                    val growth = ice.value
                    if (growth > 0f) {
                        drawPath(rim, Palette.Cold, alpha = .04f * growth, style = Stroke(15*d))
                        drawPath(rim, Color(0xffccedff), alpha = .09f * growth, style = Stroke(6*d))
                        frost.value.forEachIndexed { i, path ->
                            val opacity = ((growth - i * .12f) / .52f).coerceIn(0f, 1f)
                            if (opacity > 0f) {
                                translate(.48f*d, .55f*d) {
                                    drawPath(path, Color(0xff326296), alpha = opacity * .24f, style = Stroke(.76f*d))
                                }
                                drawPath(path, Color(0xffcff3ff), alpha = opacity * (.44f - i*.037f),
                                    style = Stroke((.47f - i*.038f)*d))
                            }
                        }
                    }
                    if (rain.value > 0f) for (bead in beads.value) drawBead(bead, clock.floatValue, offset, rain.value)
                }
            }
        }
}

// Stagger the outer needles and fine side crystals. Geometry stays fixed while ice grows.
private fun frostPaths(w: Float, h: Float, d: Float): List<Path> {
    val r = Random(134)
    val paths = List(6) { Path() }
    fun fern(root: Offset, angle: Float, length: Float, layer: Int, depth: Int) {
        val delta = Offset(cos(angle), sin(angle)) * length
        paths[layer].apply {
            moveTo(root.x, root.y)
            lineTo(root.x + delta.x, root.y + delta.y)
        }
        if (depth == 0 || layer == paths.lastIndex) return
        val n = if (depth == 2) 8 else 4
        repeat(n) { i ->
            val t = (i + r.nextFloat()) / n
            val sign = if (i % 2 == 0) 1 else -1
            fern(root + delta*t, angle + sign*(.56f + .46f*r.nextFloat()),
                length*(.48f - .29f*t)*(.6f + .6f*r.nextFloat()), layer+1, depth-1)
        }
    }
    for (side in 0..3) {
        val length = if (side % 2 == 0) w else h
        repeat((length / (5*d)).toInt()) {
            val t = r.nextFloat()
            val edge = abs(2*t-1)
            val pad = (4 + 3*edge*edge)*d
            val point = when (side) {
                0 -> Offset(t*w, pad)
                1 -> Offset(w-pad, t*h)
                2 -> Offset(t*w, h-pad)
                else -> Offset(pad, t*h)
            }
            val extent = 2f + r.nextFloat()*(7f + 16f*edge.pow(3))
            val tilt = .72f*sin(t*19f + side) + (r.nextFloat()-.5f)*.9f
            fern(point, (side+1)*PI.toFloat()/2 + tilt, extent*d, r.nextInt(4), if (extent > 6) 2 else 1)
        }
    }
    return paths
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

private fun DrawScope.drawBead(bead: Bead, seconds: Float, tilt: Offset, opacity: Float) {
    val radius = bead.radius
    val sliding = bead.period > 0
    // A droplet hangs, then accelerates under gravity, leaving a thinning meniscus.
    val progress = if (sliding) ((seconds / bead.period + bead.phase) % 1f - .28f).coerceAtLeast(0f) / .72f else 0f
    val point = bead.start + Offset(
        if (sliding) (sin(progress * 9f) - tilt.x) * radius else 0f,
        progress * progress * size.height,
    )
    if (progress > .04f) {
        drawLine(Palette.Geo.copy(alpha = .16f * opacity), point - Offset(0f, radius*progress*9), point, radius*.7f)
    }
    drawCircle(Color(0x9e040b17), radius, point, alpha = opacity)
    drawCircle(Color(0x686198bd), radius, point, alpha = opacity, style = Stroke(radius * .2f))
    drawCircle(Color(0x994b95ba), radius * .62f, point + Offset(.14f, .29f)*radius, alpha = opacity)
    drawCircle(Color(0xdeebfaff), radius * .27f, point - Offset(.28f + tilt.x*.17f, .34f)*radius, alpha = opacity)
}
