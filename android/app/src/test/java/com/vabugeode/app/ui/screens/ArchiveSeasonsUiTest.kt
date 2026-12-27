package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h784dp-xhdpi")
class ArchiveSeasonsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun trip(name: String, date: String, km: Double, hours: Int, marks: Int): HikeSummary {
        val start = Instant.parse("${date}T10:00:00Z").toEpochMilli()
        val end = start + hours * 3_600_000L
        return HikeSummary("unit", start / 1000, name, start, end, km, 1.0, 5.0, marks, 0, 100,
            phase = HikeStateMsg.ENDED, completedAtMs = end)
    }

    private val trips = listOf(
        trip("Ледяной грот", "2025-01-07", 2.4, 1, 1),
        trip("У ручья", "2025-04-04", 21.3, 5, 6),
        trip("К морю", "2025-06-11", 14.8, 4, 3),
        trip("К горным озёрам", "2025-08-03", 17.2, 5, 7),
        trip("Лесная тропа", "2025-09-11", 17.8, 4, 8),
        trip("Сосновый бор", "2025-12-10", 7.6, 2, 3),
    )

    private fun open(rows: List<HikeSummary>, choose: (HikeSummary) -> Unit = {}) {
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Box { ArchiveTotalsButton(rows, { it.name.orEmpty() }, choose) }
                }
            }
        }
        compose.onNodeWithContentDescription("Итоги походов").performClick()
        compose.onNodeWithText("Месяцы").assertIsSelected()
        compose.onNodeWithText("Сезоны").assertHeightIsAtLeast(48.dp).performClick()
    }

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(600)
        val view = checkNotNull(ShadowDialog.getLatestDialog().window).decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun annualComparisonKeepsItsSourceAndOpensTheExactTrip() {
        val previous = trip("К реке", "2024-12-18", 4.7, 2, 2)
        val demo = trip("Пробная запись", "2025-07-14", 88.8, 7, 1).copy(device = VIRTUAL_ID)
        var opened: HikeSummary? = null
        open(trips + previous + demo) { opened = it }
        compose.onNodeWithText("14,7 км").assertIsDisplayed()
        compose.onNodeWithText("2025").performClick()
        compose.onNodeWithText("Год старта · 2025", substring = true).assertIsDisplayed()
        compose.onNodeWithText("10,0 км").assertIsDisplayed()
        compose.onNodeWithText("14,7 км").assertDoesNotExist()
        compose.onNodeWithText("Осень").assertIsDisplayed()
        capture("archive-seasons")
        compose.onNodeWithText("Демо").performClick()
        compose.onNodeWithText("88,8 км").assertIsDisplayed()
        compose.onNodeWithText("Зима").assertHasNoClickAction()
        compose.onNodeWithText("Мои походы").performClick()
        compose.onNodeWithText("2025").performClick()
        compose.onNodeWithText("Время").performClick()
        compose.onNodeWithText("9 ч 00 мин").assertIsDisplayed()
        compose.onNodeWithText("Походы").performClick()
        compose.onNodeWithText("Походы").assertIsSelected()
        compose.onNodeWithText("Метки").performClick()
        compose.onNodeWithText("Метки").assertIsSelected()
        compose.onNodeWithText("Месяцы").performClick()
        compose.onNodeWithText("декабрь 2025").assertIsDisplayed()
        compose.onNodeWithText("Сезоны").performClick()
        compose.onNodeWithText("Зима").performClick()
        compose.onNodeWithText("В среднем за поход · 5,0 км").assertIsDisplayed()
        compose.onNodeWithText("Сосновый бор").performScrollTo().assertIsDisplayed()
        capture("archive-seasons-detail")
        compose.onNodeWithText("Сосновый бор").performClick()
        assertEquals(trips.last(), opened)
    }

    @Test
    @Config(qualifiers = "w320dp-h704dp-xhdpi")
    fun narrowSeasons() {
        open(trips)
        compose.onNodeWithText("Осень").assertIsDisplayed()
        capture("archive-seasons-320")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun largeTextAndMissingDistances() {
        val scale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(1.7f)
        try {
            open(trips.map { if (it == trips.first()) it.copy(points = 1) else it })
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText("7,6 км*"))
            compose.onNodeWithText("7,6 км*").assertIsDisplayed()
            capture("archive-seasons-large")
            compose.onNodeWithText("Метки").performScrollTo().performClick()
            list.performScrollToNode(hasText("Зима"))
            compose.onNodeWithText("Зима").assertIsDisplayed().performClick()
            list.performScrollToNode(hasText("Сосновый бор"))
            compose.onNodeWithText("Сосновый бор").assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setFontScale(scale)
        }
    }
}
