package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.ui.screens.ConnectionIntro
import com.vabugeode.app.ui.screens.IntroAction
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class ConnectionProgressTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun step() {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(150)
    }

    @Test fun connectionProgressChangeKeepsCancelUnderTheFinger() {
        val title = mutableStateOf("Ищем прибор…")
        var cancels = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                ConnectionIntro(
                    detected = false, ready = false, title = title.value, onFinished = {},
                    onArchive = null, inProgress = true,
                ) {
                    IntroAction("Отмена", secondary = true) { cancels++ }
                }
            }
        }
        step()
        compose.onNodeWithText("Ищем прибор…").assertIsDisplayed()
        compose.onNodeWithText("Отмена").assertIsDisplayed().performTouchInput { down(center) }
        compose.runOnIdle { title.value = "Подключаемся…" }
        step()
        compose.onNodeWithText("Подключаемся…").assertIsDisplayed()
        compose.onNodeWithText("Отмена").performTouchInput { up() }
        step()
        assertEquals(1, cancels)
    }
}
