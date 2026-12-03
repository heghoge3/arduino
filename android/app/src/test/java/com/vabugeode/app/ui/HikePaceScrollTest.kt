package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.screens.PaceHoursList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-xhdpi")
class HikePaceScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun pageStaysInPlaceAtBothListEdgesAndScrollsOutsideTheList() {
        val page = ScrollState(40)
        compose.setContent {
            Column(Modifier.fillMaxSize().verticalScroll(page)) {
                Spacer(Modifier.height(96.dp))
                PaceHoursList(Modifier.fillMaxWidth().testTag("pace list")) {
                    items(12) { hour -> Text("Час $hour", Modifier.height(52.dp)) }
                }
                Spacer(Modifier.fillMaxWidth().height(1_200.dp).testTag("outside"))
            }
        }

        val list = compose.onNodeWithTag("pace list")
        list.performTouchInput { swipeDown() }
        compose.onNodeWithText("Час 0").assertIsDisplayed()
        compose.runOnIdle { assertEquals(40, page.value) }

        repeat(3) { list.performTouchInput { swipeUp() } }
        compose.onNodeWithText("Час 11").assertIsDisplayed()
        compose.runOnIdle { assertEquals(40, page.value) }

        compose.onNodeWithTag("outside").performTouchInput { swipeUp() }
        compose.runOnIdle { assertTrue(page.value > 40) }
    }

    @Test
    fun edgeDisplacesTheRowsThenReturnsThemAfterRelease() {
        val page = ScrollState(40)
        compose.setContent {
            Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(page)) {
                Spacer(Modifier.height(96.dp))
                PaceHoursList(Modifier.fillMaxWidth().testTag("pace list")) {
                    item { Box(Modifier.fillMaxWidth().height(80.dp).background(Color.White)) }
                }
                Spacer(Modifier.height(1_200.dp))
            }
        }
        val list = compose.onNodeWithTag("pace list")
        fun topColor(): Color {
            val bounds = list.fetchSemanticsNode().boundsInRoot
            return compose.runOnIdle {
                val content = compose.activity.findViewById<View>(android.R.id.content)
                val bitmap = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
                content.draw(Canvas(bitmap))
                Color(bitmap.getPixel(bounds.center.x.toInt(), bounds.top.toInt() + 1))
            }
        }

        assertEquals(Color.White, topColor())
        list.performTouchInput {
            down(center)
            moveBy(Offset(0f, height * 0.4f))
        }
        assertEquals(Color.Black, topColor())
        compose.runOnIdle { assertEquals(40, page.value) }

        list.performTouchInput { up() }
        assertEquals(Color.White, topColor())
        compose.runOnIdle { assertEquals(40, page.value) }
    }
}
