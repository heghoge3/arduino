package com.vabugeode.app.ui

import android.media.AudioFormat
import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vabugeode.app.ui.screens.*
import com.vabugeode.app.ui.theme.VabuTheme
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h740dp-xhdpi", shadows = [ImprintTrackShadow::class])
class ImprintSoundUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val audio get() = requireNotNull(app.getSystemService(AudioManager::class.java))
    private val control get() = shadowOf(audio)
    private val open = mutableStateOf(true)
    private val playerLabel = "Послушать поход"
    private val stopLabel = "Остановить звук"
    private val print = ImprintMelodyTest().sample(0)
    private val received = CopyOnWriteArrayList<Pair<ByteArray, AudioFormat>>()
    private val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, data, format ->
        received.add(data to format)
    }
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private fun advance() {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(200)
        ShadowLooper.idleMainLooper()
    }

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(20_000) {
            advance()
            condition()
        }
        advance()
    }

    @Before fun init() {
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        ShadowAudioTrack.addAudioDataListener(listener)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 4, 0)
        control.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        RuntimeEnvironment.setFontScale(if (app.resources.configuration.screenHeightDp <= 640) 1.5f else 1.4f)
        app.getSharedPreferences("pocket-eyes", 0).edit().putBoolean("motion", true).commit()
        val art = ImprintArt(print)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                VabuTheme { if (open.value) ImprintSheet(art) { open.value = false } }
            }
        }
        advance()
        compose.mainClock.advanceTimeBy(3300)
        advance()
        compose.onNodeWithText(playerLabel).assertIsDisplayed()
        assertTrue(received.isEmpty())
        assertNull(control.lastAudioFocusRequest)
    }

    @After fun finish() {
        owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        ShadowAudioTrack.removeAudioDataListener(listener)
    }

    private fun play() {
        val n = received.size
        compose.onNodeWithText(playerLabel).performClick()
        waitFor { received.size > n }
        compose.onNodeWithText(stopLabel).assertIsDisplayed()
        val (data, format) = received.last()
        assertEquals(AudioFormat.ENCODING_PCM_16BIT, format.encoding)
        assertEquals(ImprintMelody.SAMPLE_RATE, format.sampleRate)
        assertEquals(1, format.channelCount)
        val pcm = ShortArray(data.size / 2)
        ByteBuffer.wrap(data).order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm)
        assertArrayEquals(ImprintMelody.render(print), pcm)
    }

    private fun released() {
        val request = control.lastAudioFocusRequest.audioFocusRequest
        waitFor { request === control.lastAbandonedAudioFocusRequest }
        assertEquals(4, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aMutedPhoneShowsTheWholeExplanationWithLargeText() {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        compose.onNodeWithTag("imprint-dial").performTouchInput { click(Offset(width * .36f, height * .78f)) }
        advance()
        compose.onNodeWithText(playerLabel).performClick()
        val message = "Добавьте громкость мультимедиа"
        waitFor { compose.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(1100)
        advance()
        val node = compose.onNodeWithText(message).assertIsDisplayed().fetchSemanticsNode()
        assertTrue("Message clipped", node.boundsInWindow.height >= node.size.height - 1f)
        compose.onNodeWithText(playerLabel).assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть отпечаток").assertIsDisplayed()
        assertTrue(received.isEmpty())
        assertNull(control.lastAudioFocusRequest)
    }

    @Test fun stoppingTheSoundDoesNotResetTheDialOrTheWaveSwitch() {
        play()
        compose.onNodeWithContentDescription("Остановить волны").performClick()
        advance()
        compose.onNodeWithTag("imprint-dial").performTouchInput { click(Offset(width * .36f, height * .78f)) }
        advance()
        compose.onNodeWithText("Проведи по кругу").assertDoesNotExist()
        compose.onNodeWithContentDescription("Следующий отрезок").performClick()
        advance()
        compose.onNodeWithText(stopLabel).performClick()
        released()
        compose.onNodeWithText(playerLabel).assertIsDisplayed()
        compose.onNodeWithContentDescription("Включить волны").assertIsDisplayed()
        compose.onNodeWithText("Проведи по кругу").assertDoesNotExist()
        compose.onNodeWithTag("imprint-dial").performTouchInput { click(center) }
        advance()
        compose.onNodeWithText("Проведи по кругу").assertIsDisplayed()
        assertEquals(1, received.size)
    }

    @Test fun backgroundCloseAndDisposalStopWithoutAutomaticPlayback() {
        play()
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        released()
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        advance()
        assertEquals(1, received.size)
        play()
        compose.onNodeWithContentDescription("Закрыть отпечаток").performClick()
        released()
        assertFalse(open.value)
        open.value = true
        advance()
        compose.mainClock.advanceTimeBy(1500)
        advance()
        assertEquals(2, received.size)
        play()
        open.value = false
        released()
        assertEquals(3, received.size)
    }
}
