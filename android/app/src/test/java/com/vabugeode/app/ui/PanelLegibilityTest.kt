package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.assertTrue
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
class PanelLegibilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun warningDoesNotHideTheSdFailureAtDoubleFontSize() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { VabuTheme {
            Panel(title = "Критическая проблема") { Text("SD недоступна") }
        } }
        val warning = compose.onNodeWithText("КРИТИЧЕСКАЯ ПРОБЛЕМА").getUnclippedBoundsInRoot()
        val message = compose.onNodeWithText("SD недоступна").getUnclippedBoundsInRoot()
        assertTrue("Header $warning covers $message", warning.bottom < message.top)
    }

    @Test fun bothLargeArchiveLabelsStayClearOfTheFirstReading() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { VabuTheme {
            Panel(title = "Полевой архив", titleRight = "125 знаков") { Text("Высота") }
        } }
        val title = compose.onNodeWithText("ПОЛЕВОЙ АРХИВ").getUnclippedBoundsInRoot()
        val count = compose.onNodeWithText("125 ЗНАКОВ").getUnclippedBoundsInRoot()
        val body = compose.onNodeWithText("Высота").getUnclippedBoundsInRoot()
        assertTrue("Legends overlap $title $count", title.right <= count.left || title.bottom <= count.top)
        assertTrue(maxOf(title.bottom, count.bottom) < body.top)
    }
}
