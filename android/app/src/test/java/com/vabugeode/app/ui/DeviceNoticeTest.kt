package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.ui.components.DeviceMessageQueue
import com.vabugeode.app.ui.components.DeviceNotices
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
class DeviceNoticeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var messages: DeviceMessageQueue
    private val close get() = compose.onNodeWithContentDescription("Закрыть сообщение")

    private fun open() {
        RuntimeEnvironment.setFontScale(2f)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme {
            val scope = rememberCoroutineScope()
            messages = remember(scope) { DeviceMessageQueue(scope) }
            DeviceNotices(messages.host)
        } }
    }

    private fun settle() {
        repeat(7) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
        }
    }

    @Test fun anAchievementWaitsForTheLastOperationResultAndDoesNotStack() {
        open()
        val message = "Нет ответа. Проверьте поход на приборе. Повтора не будет."
        compose.runOnIdle { messages.show(message) }
        settle()
        compose.runOnIdle {
            messages.show("Знак 1", badge = true)
            messages.show("Знак 2", badge = true)
        }
        settle()
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.onNodeWithText("Знак 1").assertDoesNotExist()
        compose.onNodeWithText("Знак 2").assertDoesNotExist()
        close.assertIsDisplayed().assertWidthIsAtLeast(48.dp).performClick()
        settle()
        compose.onNodeWithText("Знак 2").assertIsDisplayed()
        close.performClick()
        settle()
        close.assertDoesNotExist()
    }

    @Test fun aNewDeviceResultCanInterruptAnAwardAndNeverReplaysTheOldResult() {
        open()
        compose.runOnIdle { messages.show("Новый знак", badge = true) }
        settle()
        compose.onNodeWithText("Новый знак").assertIsDisplayed()
        compose.runOnIdle {
            messages.show("Соединение прервано")
            messages.show("Прибор подключён")
        }
        settle()
        compose.onNodeWithText("Соединение прервано").assertDoesNotExist()
        compose.onNodeWithText("Прибор подключён").assertIsDisplayed()
        close.performClick()
        settle()
        close.assertDoesNotExist()
    }
}
