package com.vabugeode.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.lab.*
import com.vabugeode.app.data.Source
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Launch the actual demo activity, including its manifest, database, state holders and guide. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h850dp-xhdpi")
class LabJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun advance(ms: Long = 780) {
        ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        advance()
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "lab-run-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
    private fun tag(name: String) = compose.onNodeWithTag(name)
    private fun next() {
        compose.onNodeWithContentDescription("Следующая идея").performClick()
        advance()
    }
    private fun tryFeature(f: LabFeature) {
        if (compose.onAllNodesWithTag("lab-enter").fetchSemanticsNodes().isNotEmpty()) {
            tag("lab-enter").performClick()
            advance()
        }
        // Scroll directly to the group using its stable item index.
        val headerCount = LabFeature.entries.take(f.ordinal + 1).map { it.area }.distinct().size
        tag("catalog-list").performScrollToIndex(1 + headerCount + f.ordinal)
        advance()
        tag("try-" + f.name).performClick()
        advance()
    }

    private fun waitForTag(name: String) {
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper(75, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(32)
            compose.onAllNodesWithTag(name).fetchSemanticsNodes().isNotEmpty()
        }
        advance()
    }

    @Test fun walkthrough() {
        compose.mainClock.autoAdvance = false
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        check(BuildConfig.APPLICATION_ID.endsWith(".lab"))
        check(vm.link.source.value == Source.EMULATOR)
        compose.waitUntil(30_000) {
            ShadowLooper.idleMainLooper(75, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(16)
            vm.repo.statusFresh.value && vm.repo.track.value.size > 2 && !vm.repo.stats.value.syncing
        }
        tag("lab-catalog").assertIsDisplayed()
        capture("catalog")
        tag("try-CHART_STORY").performClick()
        capture("story")
        tag("story-CHART_STORY").assertIsDisplayed()
        compose.onNodeWithText("Оставить").performClick()
        advance()
        tag("pin-range").assertIsDisplayed().performClick()
        capture("compare")
        compose.onNodeWithText("Выбрать А заново").assertIsDisplayed()
        compose.onNodeWithText("Убрать").performClick()
        capture("rest")
        tag("story-CHART_REST").assertIsDisplayed()
        next()
        waitForTag("lab-terrain-trace")
        tag("lab-scrub").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .24f, height * .5f)) }
        advance()
        tag("lab-terrain-trace").assertIsDisplayed()
        capture("position")
        next()
        tag("threshold-slider").assertIsDisplayed()
        capture("threshold")
        next()
        capture("overlay")
        next()
        next()
        next()
        compose.waitUntil(30_000) {
            ShadowLooper.idleMainLooper(75, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(16)
            vm.hikes.value.orEmpty().count { it.phase == com.vabugeode.app.protocol.HikeStateMsg.ENDED } >= labHikes.size &&
                compose.onAllNodesWithTag("memory-seed").fetchSemanticsNodes().isNotEmpty()
        }
        advance(1900)
        capture("seed")
        tag("memory-seed").assertIsDisplayed()
        next()
        capture("album")
        next()
        capture("calendar")
        next()
        capture("pair")
        next()
        capture("season")
        next()
        waitForTag("memory-speed")
        capture("review")
        next()
        waitForTag("memory-chapters")
        next()
        waitForTag("memory-speed")
        next()
        capture("postcard")
        compose.onNodeWithText("Открытка").assertIsDisplayed()
        next()
        tag("lab-home-dial").assertExists()
        repeat(4) { next() }
        compose.onNodeWithText("Отмена").performClick()
        advance()
        next()
        tag("lab-home-cadence").assertExists()
        next()
        waitForTag("lab-terrain-trace")
        next()
        next()
        next()
        tag("lab-terrain-ruler").assertIsDisplayed()

        check(LabFeature.CHART_STORY in LabState(compose.activity.getSharedPreferences("interface-lab",0)).kept)
        check(LabFeature.CHART_COMPARE in LabState(compose.activity.getSharedPreferences("interface-lab",0)).dropped)
        compose.onNodeWithContentDescription("К списку идей").performClick()
        advance()
        compose.onNodeWithText("Мой выбор").performClick()
        capture("votes")
        compose.onNodeWithText("Копировать").performClick()
        val clipboard = compose.activity.getSystemService(android.content.ClipboardManager::class.java)
        val report = clipboard.primaryClip!!.getItemAt(0).text.toString()
        check("Оставить · 1" in report && "Убрать · 1" in report && "CHART_STORY" in report)
        check(labHikes.none { it.title in report })
        compose.onNodeWithText("Только мои").performClick()
        advance()
        tryFeature(LabFeature.DEVICE_CHECK)
        capture("ready")
        next()
        capture("signal")
        next()
        capture("power")
        next()
        capture("camp")
        tag("camp-clock").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть часы").performClick()
        advance()
        next()
        compose.onNodeWithText("Гроза").performClick()
        capture("storm")
        repeat(3) { next() }
        tag("lab-guide").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть просмотр").performClick()
        advance()
        tag("lab-guide").assertDoesNotExist()
    }
}
