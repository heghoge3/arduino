package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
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
}
