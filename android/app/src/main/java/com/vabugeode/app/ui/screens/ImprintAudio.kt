package com.vabugeode.app.ui.screens

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.data.HikeImprint
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.*

internal enum class ImprintAudioIssue(val label: String) {
    MUTED("Добавьте громкость мультимедиа"),
    BUSY("Звук сейчас недоступен"),
    FAILED("Не удалось воспроизвести мелодию"),
}

/** A single user-initiated musical phrase. No automatic replay after interruptions. */
internal class ImprintPlayback(
    private val scope: CoroutineScope,
    private val play: suspend () -> ImprintAudioIssue?,
) {
    private var task by mutableStateOf<Job?>(null)
    val playing get() = task != null
    var issue by mutableStateOf<ImprintAudioIssue?>(null)
        private set

    fun stop() { task?.cancel() }

    fun toggle() {
        if (playing) return stop()
        if (!scope.isActive) return
        issue = null
        val run = scope.launch(start = CoroutineStart.LAZY) {
            try {
                issue = play()
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                issue = ImprintAudioIssue.FAILED
            }
        }
        task = run
        // A second tap can cancel a queued job before its body has ever run.
        run.invokeOnCompletion { if (task === run) task = null }
        run.start()
    }
}

@Composable
internal fun rememberImprintPlayback(print: HikeImprint): ImprintPlayback {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val playback = remember(context, print, owner) {
        ImprintPlayback(scope) {
            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) null
            else playImprint(context, print)
        }
    }
    DisposableEffect(owner, playback) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) playback.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            playback.stop()
        }
    }
    return playback
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ImprintSoundButton(playback: ImprintPlayback) {
    val playing = playback.playing
    CompactHikeButton(
        text = if (playing) "Остановить звук" else "Послушать поход",
        icon = if (playing) Icons.Filled.Stop else Icons.Filled.MusicNote,
        color = if (playing) Palette.Good else Palette.Geo,
        enabled = true, narrow = true,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        onClick = playback::toggle,
    )
    playback.issue?.let { issue ->
        val message = remember { BringIntoViewRequester() }
        Text(issue.label, style = MaterialTheme.typography.bodyMedium, color = Palette.Warn,
            modifier = Modifier.bringIntoViewRequester(message).semantics { liveRegion = LiveRegionMode.Polite })
        LaunchedEffect(issue) {
            withFrameNanos { }
            message.bringIntoView()
        }
    }
}

private fun AudioManager.blocker(): ImprintAudioIssue? = when {
    mode != AudioManager.MODE_NORMAL -> ImprintAudioIssue.BUSY
    isStreamMute(AudioManager.STREAM_MUSIC) || getStreamVolume(AudioManager.STREAM_MUSIC) <= 0 ->
        ImprintAudioIssue.MUTED
    else -> null
}

internal suspend fun playImprint(
    context: Context,
    print: HikeImprint,
    output: suspend (AudioAttributes, ShortArray) -> Unit = ::playImprintTrack,
): ImprintAudioIssue? = withContext(Dispatchers.IO) {
    val audio = context.getSystemService(AudioManager::class.java) ?: return@withContext ImprintAudioIssue.FAILED
    audio.blocker()?.let { return@withContext it }
    val session = coroutineContext.job
    val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            if (change < 0) session.cancel()
        }, Handler(Looper.getMainLooper()))
        .build()
    val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) session.cancel()
        }
    }
    ContextCompat.registerReceiver(context, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
        ContextCompat.RECEIVER_NOT_EXPORTED)
    try {
        val samples = withContext(Dispatchers.Default) { ImprintMelody.render(print) { ensureActive() } }
        if (samples.isEmpty()) return@withContext ImprintAudioIssue.FAILED
        audio.blocker()?.let { return@withContext it }
        ensureActive()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            return@withContext ImprintAudioIssue.BUSY
        }
        try {
            ensureActive()
            output(attributes, samples)
            null
        } finally {
            audio.abandonAudioFocusRequest(focus)
        }
    } finally {
        context.unregisterReceiver(unplugged)
    }
}

private suspend fun playImprintTrack(attributes: AudioAttributes, samples: ShortArray) {
    val rate = ImprintMelody.SAMPLE_RATE
    val track = AudioTrack.Builder().setAudioAttributes(attributes)
        .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(samples.size * Short.SIZE_BYTES)
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
    try {
        check(track.write(samples, 0, samples.size) == samples.size)
        currentCoroutineContext().ensureActive()
        track.play()
        delay(samples.size * 1000L / rate + 120)
    } finally {
        track.release()
    }
}
