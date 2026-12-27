package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.MarkMsg
import com.vabugeode.app.store.HikeRow
import com.vabugeode.app.store.MarkRow
import com.vabugeode.app.store.PointRow
import com.vabugeode.app.store.StoreDb
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.time.LocalDate
import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h568dp-xhdpi")
class ArchiveContentUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(500)
        val view = compose.activity.window.decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun queriesSavedNotesAndMarksAndTracksReplacedMark() {
        val app = RuntimeEnvironment.getApplication()
        val db = StoreDb.get(app)
        val dao = db.dao()
        val device = "archive-test"
        val first = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        val second = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        first.restart(15, LocalDate.of(2026, 8, 24), live = false)
        second.restart(85, LocalDate.of(2026, 8, 25), live = false)
        val start = second.hikeStartUtcSec
        fun replaceMark(text: String) = runBlocking(Dispatchers.IO) {
            val label = MarkMsg(1, start + 40, 6, null, null, text)
            dao.putMarks(listOf(MarkRow(device, start, 1, Codec.encode(label))))
        }
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
            for ((trip, name) in listOf(first to "Берег", second to "Дальний перевал")) {
                val id = trip.hikeStartUtcSec
                dao.putPoints(trip.recorded().first.map { PointRow(device, id, it.timeUtc, Codec.encode(it)) })
                dao.putHike(HikeRow(device, id, name))
            }
        }
        replaceMark("Родник у скалы")
        val note = HikeNote(app, device, first.hikeStartUtcSec)
        note.save("Родник за мостом")
        val vm = AppViewModel(app)
        try {
            compose.setContent {
                VabuTheme {
                    Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                        HikesScreen(vm, PaddingValues(), null, {}, emptySet(), rememberLazyListState(), false)
                    }
                }
            }
            fun awaitText(text: String) = compose.waitUntil(10_000) {
                compose.mainClock.advanceTimeBy(200)
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            awaitText("Дальний перевал")
            compose.onNodeWithContentDescription("Поиск походов").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("родник")
            awaitText("В метке")
            compose.onNodeWithText("В заметке").assertExists()
            compose.onNodeWithText("Родник за мостом").assertDoesNotExist()
            capture("archive-search-ui")
            compose.onNodeWithText("С метками").assertHeightIsAtLeast(48.dp).performClick()
            awaitText("Найдено походов · 1")
            compose.onNodeWithText("Дальний перевал").assertIsDisplayed()
            compose.onNodeWithText("Берег").assertDoesNotExist()
            replaceMark("Водопад")
            awaitText("Походы не найдены")
            compose.onNode(hasSetTextAction()).performTextReplacement("водопад")
            awaitText("В метке")
            compose.onNodeWithText("Дальний перевал").assertIsDisplayed()
        } finally {
            vm.viewModelScope.cancel()
            note.remove()
            runBlocking(Dispatchers.IO) { db.clearAllTables() }
        }
    }
}
