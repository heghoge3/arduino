package com.vabugeode.app.ui

import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import com.vabugeode.app.ui.screens.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImprintPlaybackTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val audio get() = requireNotNull(app.getSystemService(AudioManager::class.java))
    private val control get() = shadowOf(audio)
    private val print = ImprintMelodyTest().sample(0)

    @Before fun volume() {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        control.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    private fun assertReleased() {
        assertSame(control.lastAudioFocusRequest.audioFocusRequest, control.lastAbandonedAudioFocusRequest)
        shadowOf(app).assertNoBroadcastListenersOfActionRegistered(app, AudioManager.ACTION_AUDIO_BECOMING_NOISY)
    }

    @org.junit.After fun finishSnapshotNotifications() {
        // These player tests write Compose state without a Compose test rule.
        // Drain the pending global write before Robolectric resets the main looper.
        ShadowLooper.idleMainLooper()
    }

    @Test fun aSecondTapBeforeTheCoroutineStartsCannotLeaveAStuckStopButton() = runBlocking {
        var calls = 0
        val player = ImprintPlayback(this) {
            calls++
            null
        }
        player.toggle()
        player.toggle()
        yield()
        assertFalse(player.playing)
        assertEquals(0, calls)
        player.toggle()
        yield()
        assertEquals(1, calls)
        assertFalse(player.playing)
    }

    @Test fun noAutomaticStartAndRepeatedTapStopsExactlyOnePhrase() = runBlocking {
        var started = 0
        var stopped = 0
        val player = ImprintPlayback(this) {
            started++
            try { awaitCancellation() } finally { stopped++ }
        }
        assertFalse(player.playing)
        assertEquals(0, started)
        repeat(3) { n ->
            player.toggle()
            yield()
            assertTrue(player.playing)
            assertEquals(n + 1, started)
            player.toggle()
            player.stop()
            yield()
            assertFalse(player.playing)
            assertEquals(started, stopped)
            assertNull(player.issue)
        }
    }

    @Test fun focusAndVolumeAreRespectedAndAnInterruptedSessionDoesNotResume() = runBlocking {
        val expected = ImprintMelody.render(print)
        for (change in listOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, 0)) {
            var exits = 0
            val started = CompletableDeferred<Unit>()
            val playback = launch {
                playImprint(app, print) { attrs, pcm ->
                    assertEquals(AudioAttributes.USAGE_MEDIA, attrs.usage)
                    assertEquals(AudioAttributes.CONTENT_TYPE_MUSIC, attrs.contentType)
                    assertArrayEquals(expected, pcm)
                    started.complete(Unit)
                    try { awaitCancellation() } finally { exits++ }
                }
            }
            withTimeout(15_000) { started.await() }
            val request = control.lastAudioFocusRequest
            assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, request.audioFocusRequest.focusGain)
            assertTrue(request.audioFocusRequest.willPauseWhenDucked())
            if (change == 0) {
                app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                ShadowLooper.idleMainLooper()
            } else request.listener.onAudioFocusChange(change)
            withTimeout(5_000) { playback.join() }
            request.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            yield()
            assertEquals(1, exits)
            assertReleased()
            assertEquals(5, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        }
    }

    @Test fun muteCallOrFocusDenialNeverReachTheSpeaker() = runBlocking {
        suspend fun attempt() = playImprint(app, print) { _, _ -> fail("Unexpected output") }
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        assertEquals(ImprintAudioIssue.MUTED, attempt())
        assertNull(control.lastAudioFocusRequest)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 4, 0)
        control.setIsStreamMute(AudioManager.STREAM_MUSIC, true)
        assertEquals(ImprintAudioIssue.MUTED, attempt())
        control.setIsStreamMute(AudioManager.STREAM_MUSIC, false)
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        assertEquals(ImprintAudioIssue.BUSY, attempt())
        audio.mode = AudioManager.MODE_NORMAL
        control.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertEquals(ImprintAudioIssue.BUSY, attempt())
        assertNull(control.lastAbandonedAudioFocusRequest)
        assertEquals(4, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        shadowOf(app).assertNoBroadcastListenersOfActionRegistered(app, AudioManager.ACTION_AUDIO_BECOMING_NOISY)
    }

    @Test fun errorsReturnTheFocusAndRetryIsAnExplicitAction() = runBlocking {
        var attempts = 0
        val player = ImprintPlayback(this) {
            playImprint(app, print) { _, _ ->
                if (++attempts == 1) throw IllegalStateException("Backend unavailable")
            }
        }
        player.toggle()
        withTimeout(15_000) { while (player.playing) delay(5) }
        assertEquals(ImprintAudioIssue.FAILED, player.issue)
        assertReleased()
        player.toggle()
        withTimeout(15_000) { while (player.playing) delay(5) }
        assertEquals(2, attempts)
        assertNull(player.issue)
        assertReleased()
    }
}
