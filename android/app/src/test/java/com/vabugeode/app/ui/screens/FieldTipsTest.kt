package com.vabugeode.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Surface
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.theme.Palette
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
class FieldTipsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun directQuestionsUseWordsAndKeepOtherSettingsSeparate() {
        for ((words, answer) in mapOf(
            "как поставить виджет" to FieldTip.WIDGET,
            "QR-код" to FieldTip.QR, "сохранить GPX" to FieldTip.GPX,
            "  как    сравнить походы? " to FieldTip.PAIR,
            "подобрать название" to FieldTip.NAME, "календарь" to FieldTip.DAYS,
            "на ходу" to FieldTip.GLANCE, "послушать поход" to FieldTip.MELODY,
            "линейка" to FieldTip.RULER, "измерить расстояние на карте" to FieldTip.RULER,
            "из прошлых походов" to FieldTip.PAST, "перенести метку" to FieldTip.PAST,
            "по фото" to FieldTip.CLOCK, "перейти ко времени" to FieldTip.CLOCK,
            "найти прибор" to FieldTip.FIND,
        )) assertEquals(words, listOf(answer), findFieldTips(words))
        for (term in listOf("", "   ", "!", "на", "где мне", "копии", "GPS", "длина шага", "фоновое",
                "метка", "на карте", "карты", "время", "время трека", "походов", "прибор", "экран", "поставить")) {
            assertTrue(term, findFieldTips(term).isEmpty())
        }
        assertEquals(FieldTip.entries, findFieldTips("Что НОВОГО?"))
    }

    @Test fun onlyOneHintOpensAndTheChoiceSurvivesARecreatedWindow() {
        RuntimeEnvironment.setFontScale(2f)
        val restore = StateRestorationTester(compose)
        restore.setContent { VabuTheme { Column(Modifier.verticalScroll(rememberScrollState())) { FieldTips() } } }
        for (tip in FieldTip.entries) {
            compose.onNodeWithText(tip.title).performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithText(tip.path).assertExists()
            val others = FieldTip.entries.filterNot { it == tip }
            others.forEach { compose.onNodeWithText(it.path).assertDoesNotExist() }
        }
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(FieldTip.FIND.path).assertExists()
        compose.onNodeWithText(FieldTip.FIND.title).performScrollTo().performClick()
        compose.onNodeWithText(FieldTip.FIND.path).assertDoesNotExist()
    }

    @Test fun titlesAndQuestionsOpenTheRightGuide() {
        for (tip in FieldTip.entries) {
            for (phrase in tip.phrases + tip.title) {
                assertEquals(phrase, listOf(tip), findFieldTips("Как мне ${phrase.uppercase().replace('Ё', 'Е')}?"))
            }
        }
    }

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(350)
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        val file = File("build/screenshots/tips-$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun browse(scale: Float, label: String) {
        RuntimeEnvironment.setFontScale(scale)
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    SettingsScreen(vm, PaddingValues(0.dp), null) {}
                }
            }
        }
        val search = compose.onNode(hasSetTextAction())
        search.performTextReplacement("Что нового")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Что попробовать", ignoreCase = true).assertIsDisplayed()
        val first = FieldTip.entries.first()
        compose.onNodeWithText(first.title).performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText(first.path).assertIsDisplayed()
        capture("all-$label")
        for (question in listOf("место съемки", "сравнить запуски", "сравнить треки", "на ходу")) {
            val tip = findFieldTips(question).singleOrNull() ?: continue
            search.performTextReplacement(question)
            compose.mainClock.advanceTimeBy(300)
            compose.onNodeWithText(tip.path).assertIsDisplayed()
            if (tip != first) compose.onNodeWithText(first.path).assertDoesNotExist()
            capture("${tip.name}-$label")
            compose.onNodeWithText(tip.title).performClick()
            compose.mainClock.advanceTimeBy(300)
            compose.onNodeWithText(tip.path).assertDoesNotExist()
        }
        compose.onNodeWithContentDescription("Очистить поиск настроек").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Что попробовать", ignoreCase = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun browseNewToolsInSettings() = browse(1f, "phone")

    @Test fun browseNewToolsWithLargeText() = browse(2f, "large")
}
