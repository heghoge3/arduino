package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.*
import com.vabugeode.app.protocol.HikeStateMsg
import kotlin.math.*
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import com.vabugeode.app.ui.screens.*
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ComparePathsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun sample(start: Long, name: String, km: Double) =
        HikeSummary("unit",start,name,start*1000,start*1000+9600000,km,-3.0,12.0,0,0,500,
            phase=HikeStateMsg.ENDED,preview=listOf(listOf(RoutePreviewPoint(0f,0f),RoutePreviewPoint(1f,1f))))
    private val now = sample(1798000000,"К водопаду",16.3)
    private val prior = sample(1797900000,"Озеро Лесное",10.9)
    private val earlier = sample(1797800000,"В старый порт",8.5)
    private val history = mutableStateOf(listOf(prior,earlier))
    private fun loop(delta: Float): TrackPair.Outline = TrackPair.Outline(listOf((0..400).map { n ->
        val t=n*PI/200
        val bend=sin(t*3) * .27 + sin(t*11) * .04 + cos(t*21)*.012
        val scale = if (n in 68..274) delta * sin((n-68)*PI/206) else 0.0
        RoutePreviewPoint(
            ((1150+230*bend+scale*100)*sin(t)+310*sin(t*2)).toFloat(),
            ((520+360*bend+scale*480)*cos(t)-230*sin(t)+scale*300).toFloat(),
        )
    }))
    private val map: TrackPair = TrackPair(loop(-.2f),loop(1f),aligned=false)

    private fun show(font: Float, load: suspend (HikeSummary) -> TrackPair?) {
        RuntimeEnvironment.setFontScale(font)
        compose.setContent {
            VabuTheme {
                Column(Modifier.fillMaxSize().background(Palette.Bg)
                    .verticalScroll(rememberScrollState()).padding(16.dp)) {
                    HikeVersus(now, history.value, "", null) { before -> ComparePaths { load(before) } }
                }
            }
        }
        compose.onNodeWithText("Тогда и сейчас").performClick()
    }
    private fun open() = compose.onNodeWithText("Сравнить треки").performScrollTo().performClick()
    private fun layer(text:String) = compose.onNodeWithText(text).performScrollTo().performClick().assertIsSelected()

    @Test @Config(qualifiers="w393dp-h850dp-xhdpi")
    fun lazySharedMapAndLayerSwitching() {
        var count=0
        show(1f) { count++; map }
        assertEquals(0,count)
        open()
        compose.onNodeWithTag("paths-map").assertIsDisplayed()
        compose.onNodeWithText("По координатам GPS").assertIsDisplayed()
        compose.onNodeWithText("Оба").assertIsSelected()
        shot("compare-both")
        layer("Тогда")
        shot("compare-then")
        layer("Сейчас")
        shot("compare-now")
        layer("Оба")
        assertEquals(1,count)
        open()
        compose.onNodeWithTag("paths-map").assertDoesNotExist()
    }

    @Test @Config(qualifiers="w320dp-h720dp-xhdpi")
    fun recenteredMapAndLargeFont() {
        show(2f) { TrackPair(map.before,map.now,aligned=true) }
        open()
        compose.onNodeWithText("Первые точки совмещены").performScrollTo().assertIsDisplayed()
        shot("compare-wide-font")
        layer("Сейчас")
        shot("compare-buttons")
        layer("Тогда")
    }

    @Test fun changingSelectionCannotReuseSlowPreviousResult() {
        val delayed=CompletableDeferred<TrackPair>()
        show(1f) { if(it==prior) delayed.await() else null }
        open()
        compose.onNodeWithText("Читаем треки…").assertIsDisplayed()
        compose.onNodeWithContentDescription("Выбрать другой поход").performClick()
        compose.onNodeWithText(earlier.name!!).performClick()
        delayed.complete(map)
        open()
        compose.onNodeWithText("Недостаточно точек GPS").assertIsDisplayed()
        compose.onNodeWithTag("paths-map").assertDoesNotExist()
    }

    @Test fun staleDeletionMissingPreviewAndRetry() {
        var calls=0
        show(1f) { if(++calls==1) throw java.io.IOException() else map }
        open()
        compose.onNodeWithText("Не удалось открыть трек").assertIsDisplayed()
        open()
        open()
        compose.onNodeWithTag("paths-map").assertIsDisplayed()
        compose.runOnIdle { history.value=listOf(prior.copy(contentRevision=11)) }
        compose.onNodeWithTag("paths-map").assertDoesNotExist()
        compose.runOnIdle { history.value=listOf(earlier.copy(preview=emptyList())) }
        compose.onNodeWithText("Сравнить треки").assertDoesNotExist()
        compose.runOnIdle { history.value=emptyList() }
        compose.onNodeWithTag("hike-versus").assertDoesNotExist()
        assertEquals(2,calls)
    }
    private fun shot(name: String) {
        compose.waitForIdle()
        val root = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(Canvas(bmp)) }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
