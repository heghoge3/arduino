package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.data.summarize
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h648dp-xhdpi")
class HikeMemoryScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun sample(count: Int, day: Int = 0): HikeSummary {
        val path = track(count, day)
        return summarize(VIRTUAL_ID, path.first().tsUtcMs / 1000L, null, path, emptyList())
    }

    private fun track(count: Int, day: Int = 0): List<TrackPoint> {
        val start = Instant.parse("2025-08-29T04:30:00Z").toEpochMilli() - day * 86_400_000L
        return List(count) { i ->
            val t = i / 22.0 + day
            val h = 30 * sin(t) + 10 * cos(t * 3)
            val temp = 11 + 12 * sin(t / 2)
            TrackPoint(start + i * 15_000L, 56.0 + .00011 * i + .0005 * sin(t * 4),
                37.0 + .006 * cos(t / 2) + .0021 * sin(t * 1.7), 120.0 + h, 11, .8, 4.1,
                false, 0, null, null, temp, temp, 65.0, 1000.0, h, 4.0, 0.0, 88, i * 22,
                60.0, PositionSource.GPS, null, relativeAltitudeM = h)
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bmp)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "hike-memory-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    @Test fun liveTrailAndFinishedPrint() {
        val labels = listOf("Старт", "15 секунд", "3 минуты", "30 минут", "1 ч 45 мин", "Финиш")
        val rows = listOf(1, 2, 13, 121, 421, 421).map { count -> sample(count) }
        val art = rows.map { row -> row.imprint?.let { ImprintArt(it, small = true) } }
        assertNull(art.first())
        assertTrue(art.drop(1).all { it != null && it.trailSteps > 0 })
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Рождение отпечатка", style = MaterialTheme.typography.titleLarge, color = Palette.Text)
                        Text("Демо-поход · один маршрут", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                        for (indices in rows.indices.chunked(2)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (i in indices) {
                                    Column(Modifier.weight(1f).readingPanelSurface().padding(vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally) {
                                        val print = art[i]
                                        val side = Modifier.size(142.dp)
                                        val target = print?.imprint?.let { it -> seedExposure(it.sectors.sumOf { s -> s.observedMs }, it.km) } ?: 0f
                                        if (i == rows.lastIndex) ImprintPicture(print, side, miniaturePhase = { 0f })
                                        else MemorySeedPicture(print, true, true, side, { 2_100L }, { target })
                                        Text(labels[i], style = MaterialTheme.typography.labelMedium, color = Palette.Text)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        capture("stages")
    }

    @Test @Config(qualifiers = "w320dp-h740dp-xhdpi")
    fun smallScreenSelectors() {
        val rows = listOf(0, 3, 10, 35, 57).mapIndexed { i, day ->
            val row = sample(120 + i * 90, day)
            row.copy(name = listOf("Вдоль реки", "За озером", "Сосны", "Песчаный берег", "Рассвет")[i],
                phase = HikeStateMsg.ENDED, completedAtMs = row.endMs)
        }
        val entries = memoryEntries(rows, emptySet(), null, ZoneOffset.UTC, Long.MAX_VALUE)
        val thumbnails = ImprintThumbnails()
        rows.forEach { row -> row.imprint?.let { thumbnails.put(it, ImprintArt(it, small = true)) } }
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    var selected by remember { mutableStateOf(MemoryMode.ALBUM) }
                    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { MemoryTabs(selected) { selected = it } }
                        when (selected) {
                            MemoryMode.ALBUM -> memoryAlbum(entries, thumbnails, {}, 2)
                            MemoryMode.CALENDAR -> item { MemoryCalendar(entries, thumbnails, {}) }
                            MemoryMode.COMPARE -> item { MemoryCompare(entries, thumbnails, {}) }
                            MemoryMode.SEASON -> item { MemorySeason(entries, thumbnails, {}) }
                            MemoryMode.LIST -> Unit
                        }
                    }
                }
            }
        }
        for (mode in listOf("album", "calendar", "compare", "season")) {
            compose.onNodeWithTag("memory-$mode").performClick()
            capture(mode)
            when (mode) {
                "calendar" -> {
                    compose.onNodeWithContentDescription("Предыдущий период").performClick()
                    compose.onNodeWithText("Песчаный берег").assertIsDisplayed()
                }
                "compare" -> {
                    val left = compose.onNodeWithTag("memory-pick-left")
                    left.assertTextContains("Вдоль реки")
                    compose.onNodeWithContentDescription("Поменять местами").performClick()
                    left.assertTextContains("За озером").performClick()
                    compose.onNodeWithText("Сосны").performClick()
                    left.assertTextContains("Сосны")
                }
                "season" -> {
                    compose.onNodeWithText("ИЮЛЬ").performClick()
                    compose.onNodeWithText("По дате старта · месяц").assertIsDisplayed()
                }
            }
        }
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun ribbonChaptersAndSpeedControlTheSamePlayer() {
        val row = sample(161)
        val data = track(161)
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                        Spacer(Modifier.height(680.dp))
                        HikeDetailsReview(row, data to emptyList(), .75, true, {}, {}, {}, {})
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("review-timeline").fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("memory-chapters").performScrollTo()
        compose.onNodeWithTag("review-timeline").assertIsDisplayed()
        compose.onNodeWithTag("memory-speed").assertIsDisplayed()
        compose.onNodeWithTag("memory-chapters").assertIsDisplayed()
        val slider = compose.onNodeWithContentDescription("Время на треке")
        fun cursor() = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        capture("player")
        compose.onNodeWithContentDescription("Предыдущий момент").performClick()
        val previous = cursor()
        assertTrue(previous < .5f)
        compose.onNodeWithTag("memory-speed").performClick()
        compose.onNodeWithText("×600 ", substring = true).performClick()
        compose.onNodeWithText("×600").assertIsDisplayed()
        assertEquals(previous, cursor(), 0.0001f)
    }
}
