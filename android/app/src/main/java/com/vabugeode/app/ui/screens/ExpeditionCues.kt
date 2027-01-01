package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.switchValue
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.TermButton
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

private data class CueOptions(val sound: Boolean, val touch: Boolean)

private fun SharedPreferences.options() = CueOptions(switchValue("sound", false), switchValue("touch", false))

@Composable
private fun cuePrefs(): SharedPreferences {
    val context = LocalContext.current
    return remember(context) { context.getSharedPreferences("hike-cues", Context.MODE_PRIVATE) }
}

@Composable
private fun SharedPreferences.observeCues(): CueOptions {
    var options by remember(this) { mutableStateOf(options()) }
    DisposableEffect(this) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ -> options = prefs.options() }
        registerOnSharedPreferenceChangeListener(listener)
        onDispose { unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return options
}

@Composable
internal fun tabTouchEnabled(): Boolean {
    val prefs = cuePrefs()
    var enabled by remember(prefs) { mutableStateOf(prefs.switchValue("tab-touch", true)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { current, _ ->
            enabled = current.switchValue("tab-touch", true)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return enabled
}

@Composable
internal fun CueSettings() {
    val prefs = cuePrefs()
    val options = prefs.observeCues()
    val view = LocalView.current
    val owner = LocalLifecycleOwner.current
    var preview by remember { mutableIntStateOf(0) }
    LaunchedEffect(preview, options) {
        if (preview != 0 && owner.lifecycle.currentState == Lifecycle.State.RESUMED) {
            playCue(view, options, HikeCue.START)
        }
    }
    Panel(title = "Отклик телефона") {
        CueSwitch("Вибрация при смене вкладки", tabTouchEnabled()) {
            preview = 0
            prefs.edit().putBoolean("tab-touch", it).apply()
        }
        CueSwitch("Звуки записи", options.sound) { preview = 0; prefs.edit().putBoolean("sound", it).apply() }
        CueSwitch("Тактильный отклик", options.touch) { preview = 0; prefs.edit().putBoolean("touch", it).apply() }
        if (options.sound || options.touch) {
            Text(
                "Старт, пауза, продолжение и финиш. Только в открытом приложении и со звуком на телефоне.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            TermButton("Проверить отклик", Palette.Geo) { preview++ }
        }
    }
}

@Composable
private fun CueSwitch(label: String, on: Boolean, update: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).quietToggle(on, update),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = Palette.Text, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = on, onCheckedChange = null)
    }
}

internal enum class HikeCue(val notes: List<Int>) {
    START(listOf(523, 784)), PAUSE(listOf(494, 370)), RESUME(listOf(659, 784)), FINISH(listOf(784, 659, 523))
}

internal data class CueSnapshot(val phase: Int, val hike: Long, val recording: Boolean)

internal fun cueFor(old: CueSnapshot?, next: CueSnapshot?): HikeCue? {
    if (old == null || next == null) return null
    return when {
        next.phase == HikeStateMsg.ENDED && old.hike == next.hike &&
            (old.phase == HikeStateMsg.ACTIVE || old.phase == HikeStateMsg.RECOVERY) -> HikeCue.FINISH
        next.phase != HikeStateMsg.ACTIVE -> null
        old.phase == HikeStateMsg.IDLE || old.phase == HikeStateMsg.ENDED -> HikeCue.START
        old.hike != next.hike -> null
        old.phase == HikeStateMsg.RECOVERY -> HikeCue.RESUME
        old.phase != HikeStateMsg.ACTIVE || old.recording == next.recording -> null
        next.recording -> HikeCue.RESUME
        else -> HikeCue.PAUSE
    }
}

@Composable
internal fun ExpeditionCues(vm: AppViewModel) {
    val options = cuePrefs().observeCues()
    if (!options.sound && !options.touch) return
    val view = LocalView.current
    val owner = LocalLifecycleOwner.current
    val repo = vm.repo
    LaunchedEffect(repo, owner, view, options) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Establish a fresh baseline on every foreground session and after each reconnect.
            var last: CueSnapshot? = null
            combine(repo.link, repo.statusFresh, repo.lifecycleFresh, repo.lifecycle, repo.status) {
                    link, fresh, confirmed, life, status ->
                if (link != LinkState.CONNECTED || !fresh || !confirmed || life == null ||
                    status == null || status.sdOk == false) null
                else CueSnapshot(life.phase, life.hike, status.recording)
            }.distinctUntilChanged().collectLatest { next ->
                // Status and lifecycle packets may arrive separately during a single command.
                if (last != null && next != null) delay(280)
                val cue = cueFor(last, next)
                last = next
                if (cue != null) playCue(view, options, cue)
            }
        }
    }
}

private suspend fun playCue(view: View, options: CueOptions, cue: HikeCue) {
    try {
        val context = view.context
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return
        if (!view.hasWindowFocus() || audio.ringerMode != AudioManager.RINGER_MODE_NORMAL ||
            notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return
        if (options.touch) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (!options.sound || audio.getStreamVolume(AudioManager.STREAM_SYSTEM) == 0) return
        withContext(Dispatchers.IO) {
            val rate = 24_000
            val framesPerNote = rate * 85 / 1000
            val samples = ShortArray(cue.notes.size * framesPerNote) { i ->
                val t = (i % framesPerNote).toDouble() / framesPerNote
                val phase = 2 * PI * cue.notes[i / framesPerNote] * i / rate
                // Smooth attack and decay to zero on every note, no clicks.
                (3200 * sin(PI * t) * (sin(phase) + 0.15 * sin(2 * phase))).toInt().toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            try {
                if (track.write(samples, 0, samples.size) == samples.size) {
                    track.play()
                    delay(samples.size * 1000L / rate + 80)
                }
            } finally {
                track.release()
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        // Device audio services can be unavailable. A failed cue must never affect recording.
    }
}
