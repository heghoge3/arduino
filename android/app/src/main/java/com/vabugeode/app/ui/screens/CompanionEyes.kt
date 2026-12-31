package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.switchValue
import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import com.vabugeode.app.ui.components.quietClick
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import com.vabugeode.app.ui.components.quietToggle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.SideEffect
import com.vabugeode.app.protocol.HikeStateMsg
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import com.vabugeode.app.ui.components.Logo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.data.Source
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.delay

private const val VISIBLE = "visible"
private const val MOTION = "motion"

@Composable
private fun pocketPreferences(): SharedPreferences {
    val context = LocalContext.current
    return remember(context) { context.getSharedPreferences("pocket-eyes", Context.MODE_PRIVATE) }
}

@Composable
private fun SharedPreferences.observe(key: String): Boolean {
    var checked by remember(this, key) { mutableStateOf(switchValue(key, true)) }
    DisposableEffect(this, key) {
        val observer = SharedPreferences.OnSharedPreferenceChangeListener { prefs, name ->
            if (name == key || name == null) checked = prefs.switchValue(key, true)
        }
        registerOnSharedPreferenceChangeListener(observer)
        onDispose { unregisterOnSharedPreferenceChangeListener(observer) }
    }
    return checked
}

@Composable
internal fun PocketSettings(vm: AppViewModel) {
    val prefs = pocketPreferences()
    val shown = prefs.observe(VISIBLE)
    val motion = prefs.observe(MOTION)
    Panel(title = "Спутник") {
        PocketSwitch("Показывать спутника", shown) { prefs.edit().putBoolean(VISIBLE, it).apply() }
        if (shown) {
            PocketSwitch("Моргание и реакции", motion) { prefs.edit().putBoolean(MOTION, it).apply() }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EyeWindow(vm, motion)
                Text(
                    if (motion) "Коснитесь глаз для приветствия. При экономии заряда анимация отключается." else "Мимика без анимации.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim,
                )
            }
        }
    }
}

@Composable
private fun PocketSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .quietToggle(checked, change),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun companionVisible() = pocketPreferences().observe(VISIBLE)

@Composable
internal fun PocketLogo(vm: AppViewModel, size: TextUnit) {
    val state by vm.repo.lifecycle.collectAsStateWithLifecycle()
    val phase = state?.phase
    var previous by remember { mutableStateOf(phase) }
    SideEffect { previous = phase }
    if (companionVisible()) {
        val wake = remember(phase) { previous == HikeStateMsg.IDLE && phase == HikeStateMsg.ACTIVE }
        val motion = pocketPreferences().observe(MOTION)
        Logo(size) { modifier ->
            EyeWindow(vm, motion, modifier.testTag("logo-eyes"), wake = wake || LocalFinishStage.current == FinishStage.TOTALS)
        }
    } else Logo(size)
}

internal enum class FinishStage { JOY, BLINK, IMPRINT, TOTALS, ROUTE, DONE }
internal val LocalImprintProgress = androidx.compose.runtime.staticCompositionLocalOf<() -> Float> { { 1f } }
internal val LocalSkipFinish = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> { {} }
internal val LocalFinishStage = androidx.compose.runtime.compositionLocalOf { FinishStage.DONE }
internal val LocalFinishScope = androidx.compose.runtime.staticCompositionLocalOf<kotlinx.coroutines.CoroutineScope?> { null }
internal val LocalFinished = androidx.compose.runtime.staticCompositionLocalOf<(String, Long) -> Unit> { { _, _ -> } }

@Composable
internal fun finishMotion() = pocketPreferences().observe(MOTION) && !powerSaving() && ValueAnimator.areAnimatorsEnabled()

@Composable
internal fun FinishEyes(modifier: Modifier) {
    val closed = LocalFinishStage.current == FinishStage.BLINK
    Canvas(modifier.testTag("finish-eyes")) {
        val step = minOf(size.width / 17f, size.height / 10f)
        drawEyes(if (closed) Look.CLOSED else Look.SMILE, step, step * 1.28f, center)
    }
}

private enum class Look { OPEN, DOZE, WORRIED, CLOSED, LEFT, RIGHT, SMILE, WINK, STARS, HEART, DIAMOND, SQUINT, STARTLED }

@Composable
private fun EyeWindow(
    vm: AppViewModel, motion: Boolean, embedded: Modifier? = null, wake: Boolean = false,
) {
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val resumed by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val power = LocalContext.current.getSystemService(PowerManager::class.java)
    val connected = link == LinkState.CONNECTED
    val moving = status?.mode == PowerMode.MOVING
    val source by vm.link.source.collectAsStateWithLifecycle()
    val settings by vm.climate.collectAsStateWithLifecycle()
    val simulation = settings.takeIf { source == Source.EMULATOR }
    val forecast by vm.weather.collectAsStateWithLifecycle()
    val sun by vm.sun.collectAsStateWithLifecycle()
    val temp = simulation?.temperature?.toDouble() ?: status?.env?.tempRaw ?: Double.NaN
    val scene = simulation?.scene() ?: glassScene(sun, status?.timeUtcMs ?: 0L, temp, fresh, forecast, System.currentTimeMillis())
    val cold = temp <= -12
    val bright = temp >= 35 || scene.light == GlassLight.DAWN && scene.strength > .65f
    val resting = when {
        !connected -> Look.CLOSED
        !fresh -> Look.DOZE
        status?.lowBattery == true || status?.sdOk == false || status?.gps?.spoof == true -> Look.WORRIED
        scene.air.storm -> Look.STARTLED
        cold -> Look.WORRIED
        bright -> Look.SQUINT
        scene.light == GlassLight.NIGHT && !moving -> Look.DOZE
        else -> Look.OPEN
    }
    val animate = motion && resumed == Lifecycle.State.RESUMED &&
        !powerSaving() && ValueAnimator.areAnimatorsEnabled()
    var frame by remember { mutableStateOf<Look?>(null) }
    var greeting by remember { mutableIntStateOf(0) }
    var lastTouch by remember { mutableStateOf(0L) }
    var taps by remember { mutableIntStateOf(0) }
    var waking by remember(wake) { mutableStateOf(wake) }
    var awaitingReturn by remember { mutableStateOf(!connected) }
    // Reconnect only once, after a new reading. A stale sample alone is not a disconnect.
    val playful = com.vabugeode.app.ui.lab.labOn(com.vabugeode.app.ui.lab.LabFeature.EYES)
    LaunchedEffect(connected, fresh, animate, greeting, cold, resting, playful) {
        if (!connected) awaitingReturn = true
        val reconnected = awaitingReturn && connected && fresh
        if (reconnected) awaitingReturn = false
        frame = null
        if (!animate) return@LaunchedEffect
        suspend fun pose(look: Look, duration: Long) {
            frame = look
            delay(duration)
            frame = null
        }
        if (waking && connected && fresh) {
            waking = false
            pose(Look.CLOSED, 95)
            pose(Look.DOZE, 130)
            pose(Look.OPEN, 250)
            if (resting != Look.WORRIED) pose(Look.SMILE, 480)
        } else if (reconnected) {
            pose(Look.CLOSED, 95)
            if (resting == Look.OPEN) pose(Look.SMILE, 370)
        } else if (greeting != 0 && SystemClock.elapsedRealtime() - lastTouch < 300) {
            pose(Look.CLOSED, 95)
            if (playful && taps == 2) pose(Look.STARS, 145)
            pose(when (taps) {
                1 -> if (playful) Look.WINK else Look.SMILE
                2 -> if (playful) Look.DIAMOND else Look.WINK
                else -> if (playful) Look.HEART else Look.STARS
            }, 900)
        }
        while (connected) {
            delay(Random.nextLong(5_500, 10_000))
            if (power?.isPowerSaveMode == true || !ValueAnimator.areAnimatorsEnabled()) break
            if (cold && fresh && resting == Look.WORRIED) {
                repeat(2) { pose(Look.LEFT, 75); pose(Look.RIGHT, 75) }
                pose(Look.SQUINT, 350)
            } else if (Random.nextInt(3) == 0) pose(if (Random.nextBoolean()) Look.LEFT else Look.RIGHT, 620)
            pose(Look.CLOSED, 110)
        }
    }
    val touch = if (animate) Modifier.semantics { contentDescription = "Спутник" }.quietClick("Поздороваться со спутником") {
        val now = SystemClock.elapsedRealtime()
        taps = if (now - lastTouch < 800) taps % 3 + 1 else 1
        lastTouch = now
        greeting++
    } else Modifier
    Canvas((embedded ?: Modifier.size(38.dp, 24.dp)).then(touch)) {
        val look = if (animate) frame ?: resting else resting
        val step = when {
            embedded != null -> size.width / 14f
            else -> (size.width / 21f).roundToInt().coerceAtLeast(1).toFloat()
        }
        val rowHeight = if (embedded != null) step * 1.28f else step
        val center = Offset(size.width / 2, size.height / 2)
        if (embedded == null) {
            val shape = CornerRadius(8.dp.toPx())
            val inset = 3.dp.toPx()
            val screen = Size(size.width, size.height - inset * 2)
            drawRoundRect(Palette.Outline, Offset(0f, inset), screen, shape)
            drawRoundRect(
                Color(0xFF030912), Offset(1.dp.toPx(), inset + 1.dp.toPx()),
                Size(screen.width - 2.dp.toPx(), screen.height - 2.dp.toPx()), shape,
            )
        }
        drawEyes(look, step, rowHeight, center)
    }
}

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAwakeningEyes(step: Float, opening: Float, light: Color) {
    drawEyes(Look.OPEN, step, step * 1.28f * opening, Offset.Zero, light)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEyes(
    look: Look, step: Float, rowHeight: Float, center: Offset,
    light: Color = if (look == Look.CLOSED || look == Look.DOZE) Color(0xFFCD8045) else Color(0xFFFFA74D),
) {
        val glance = when (look) {
            Look.LEFT -> -step
            Look.RIGHT -> step
            else -> 0f
        }
        for (side in -1..1 step 2) {
            val eye = center + Offset(side * step * 4 + glance, 0f)
            drawCircle(
                Brush.radialGradient(listOf(light.copy(alpha = light.alpha * .22f), Color.Transparent), eye, step * 4),
                step * 4, eye,
            )
            val glyph = when (look) {
                Look.SQUINT -> SQUINT
                Look.STARTLED -> STARTLED
                Look.CLOSED -> BLINK
                Look.DOZE -> SLEEPY
                Look.WORRIED -> if (side < 0) WORRIED_LEFT else WORRIED_RIGHT
                Look.SMILE -> HAPPY
                Look.WINK -> if (side < 0) HAPPY else BLINK
                Look.HEART -> HEART
                Look.DIAMOND -> DIAMOND
                Look.STARS -> STAR
                else -> ALERT
            }
            glyph.forEachIndexed { y, row ->
                for (x in 0..4) if (row and (16 shr x) != 0) {
                    val pixel = eye + Offset((x - 2.5f) * step, (y - 2.5f) * rowHeight)
                    drawRect(light, pixel, Size(step * .9f, rowHeight * .9f))
                }
            }
        }
}

// Five-bit scanlines for each 5 × 5 eye.
private val ALERT = intArrayOf(14, 14, 14, 14, 14)
private val BLINK = intArrayOf(0, 0, 31, 0, 0)
private val SLEEPY = intArrayOf(0, 0, 14, 14, 0)
private val HAPPY = intArrayOf(0, 14, 17, 17, 0)
private val HEART = intArrayOf(10, 31, 31, 14, 4)
private val DIAMOND = intArrayOf(4, 10, 17, 10, 4)
private val STAR = intArrayOf(4, 4, 31, 4, 4)
private val WORRIED_LEFT = intArrayOf(0, 2, 12, 14, 0)
private val WORRIED_RIGHT = intArrayOf(0, 8, 6, 14, 0)

private val SQUINT = intArrayOf(0, 0, 31, 14, 0)
private val STARTLED = intArrayOf(14, 17, 17, 17, 14)
