package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.allViews
import com.vabugeode.app.data.HikeLifecycleTest
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.screens.HikeControls
import com.vabugeode.app.ui.theme.VabuTheme
import kotlinx.coroutines.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34], qualifiers="w320dp-h720dp-xhdpi")
class HikeControlsTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()

    private fun screenshot(name: String, view: View) {
        val bitmap = compose.runOnIdle {
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun finishRequiresConfirmationAndOffersSeparateStart() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        val gadget=HikeLifecycleTest.Gadget().also { it.endedAt=1_793_000_000 }
        val repo=ProtocolDeviceRepository(scope,gadget,emptyList())
        try {
            compose.setContent { VabuTheme { HikeControls(repo) } }
            compose.runOnIdle { repo.connect() }
            compose.waitUntil(5000) { repo.lifecycleFresh.value && repo.statusFresh.value && !repo.stats.value.syncing }
            compose.onNodeWithText("Завершить поход").performClick()
            compose.onNodeWithText("Завершить поход?").assertIsDisplayed()
            assertEquals(0, gadget.actions)
            compose.onNodeWithText("Продолжить").performClick()
            compose.onNodeWithText("Завершить поход?").assertDoesNotExist()
            assertEquals(0, gadget.actions)
            compose.onNodeWithText("Завершить поход").performClick()
            compose.onNodeWithText("Завершить поход?").assertIsDisplayed()
            compose.onNodeWithTag("finish-hike-confirm").assertIsEnabled().performClick()
            compose.waitUntil(5000) { repo.lifecycle.value?.phase==HikeStateMsg.ENDED && !repo.hikeBusy.value }
            compose.onNodeWithText("Поход завершён").assertExists()
            compose.onNodeWithText("Начать поход").assertExists()
            compose.onNodeWithText("Завершить поход").assertDoesNotExist()
            assertEquals(1,gadget.actions)
            screenshot("hike-ended", compose.activity.window.decorView)
            compose.runOnIdle { repo.disconnect() }
            compose.onNodeWithText("Последний подтверждённый поход завершён").assertExists()
            compose.onNodeWithText("Начать поход").assertIsNotEnabled()

            compose.runOnIdle { repo.connect() }
            compose.waitUntil(5000) { repo.lifecycleFresh.value && repo.statusFresh.value && !repo.stats.value.syncing }
            compose.onNodeWithText("Начать поход").performClick()
            compose.waitUntil(5000) { repo.lifecycle.value?.phase==HikeStateMsg.ACTIVE && !repo.hikeBusy.value }
            assertEquals(2,gadget.actions)
            assertEquals(101L,gadget.life.hike)
            compose.onNodeWithText("Начать поход?").assertDoesNotExist()
        } finally { scope.cancel() }
    }

    @Test fun recoveryStillResumesTheSameHikeAfterSwipe() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val gadget = HikeLifecycleTest.Gadget().apply { life = life.copy(phase = HikeStateMsg.RECOVERY) }
        val repo = ProtocolDeviceRepository(scope, gadget, emptyList())
        try {
            compose.setContent { VabuTheme { HikeControls(repo) } }
            compose.runOnIdle { repo.connect() }
            compose.waitUntil(5000) { repo.lifecycleFresh.value && repo.statusFresh.value && !repo.stats.value.syncing }
            compose.onNodeWithText("Продолжить поход").performClick()
            val title = compose.onNodeWithText("Продолжить поход?").assertIsDisplayed()
            val close = compose.onNodeWithContentDescription("Закрыть").assertIsDisplayed()
            val thumb = compose.onNodeWithTag("hike-swipe")
            val track = compose.onNodeWithTag("hike-swipe-track")
            assertTrue(title.fetchSemanticsNode().boundsInRoot.right <= close.fetchSemanticsNode().boundsInRoot.left)
            assertEquals(thumb.fetchSemanticsNode().boundsInRoot.height, track.fetchSemanticsNode().boundsInRoot.height, 0f)
            track.performTouchInput {
                swipe(Offset(height / 2f, centerY), Offset(width / 2f, centerY), 350)
            }
            compose.runOnIdle {
                val dialogViews = ShadowDialog.getLatestDialog().window!!.decorView.allViews
                assertTrue(dialogViews.any { Shadows.shadowOf(it).lastHapticFeedbackPerformed() == HapticFeedbackConstants.SEGMENT_TICK })
            }
            assertEquals(0f, thumb.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
            assertEquals(0, gadget.actions)
            track.performTouchInput {
                swipe(Offset(height / 2f, centerY), Offset(right, centerY), 480)
            }
            compose.waitUntil(5000) { repo.lifecycle.value?.phase == HikeStateMsg.ACTIVE && !repo.hikeBusy.value }
            assertEquals(1, gadget.actions)
            assertEquals(100L, gadget.life.hike)
        } finally { scope.cancel() }
    }

    @Test fun cachedActiveStateCannotFinishOffline() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        val repo=ProtocolDeviceRepository(scope,HikeLifecycleTest.Gadget(),emptyList())
        try {
            compose.setContent { VabuTheme { HikeControls(repo) } }
            compose.runOnIdle { repo.lifecycle.value=HikeStateMsg(1,255,7,100,0,0) }
            compose.onNodeWithText("Завершение не подтверждено").assertExists()
            compose.onNodeWithText("Завершить поход").assertIsNotEnabled()
        } finally { scope.cancel() }
    }
}
