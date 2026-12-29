package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vabugeode.app.data.HikeLifecycleTest
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.Transport
import com.vabugeode.app.ui.screens.HikeControls
import com.vabugeode.app.ui.screens.LocalFinishScope
import com.vabugeode.app.ui.theme.VabuTheme
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h720dp-xhdpi")
class HikeControlSessionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class DeferredAction : CoroutineDispatcher() {
        val actions = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { actions.addLast(block) }
        fun drain() {
            while (actions.isNotEmpty()) actions.removeFirst().run()
        }
    }

    private fun finishAfterSwitch(reconnect: Boolean) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val deferred = DeferredAction()
        val finishing = CoroutineScope(SupervisorJob() + deferred)
        val first = HikeLifecycleTest.Gadget()
        val other = if (reconnect) first else HikeLifecycleTest.Gadget()
        val repo = ProtocolDeviceRepository(scope, first, emptyList())
        fun ready() {
            compose.runOnIdle { repo.connect() }
            compose.waitUntil(5_000) {
                repo.lifecycleFresh.value && repo.statusFresh.value && !repo.stats.value.syncing
            }
        }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalFinishScope provides finishing) {
                    VabuTheme { HikeControls(repo) }
                }
            }
            ready()
            val old = repo.lifecycle.value
            compose.onNodeWithText("Завершить поход").performClick()
            compose.onNodeWithTag("finish-hike-confirm").assertIsEnabled().performClick()
            assertTrue(deferred.actions.isNotEmpty())
            compose.runOnIdle {
                if (reconnect) repo.disconnect()
                else repo.use(object : Transport by other { override val key = "another" })
            }
            compose.waitUntil(5_000) { !repo.lifecycleFresh.value }
            ready()
            assertEquals(old, repo.lifecycle.value)
            compose.runOnIdle { deferred.drain() }
            assertEquals(0, first.actions)
            assertEquals(0, other.actions)
            assertEquals(HikeStateMsg.ACTIVE, repo.lifecycle.value?.phase)
            compose.onNodeWithText("Завершить поход").performClick()
            compose.onNodeWithTag("finish-hike-confirm").assertIsEnabled().performClick()
            compose.runOnIdle { deferred.drain() }
            assertEquals(1, other.actions)
            assertEquals(HikeStateMsg.ENDED, repo.lifecycle.value?.phase)
        } finally {
            finishing.cancel()
            scope.cancel()
        }
    }

    @Test fun delayedConfirmationCannotFinishADifferentDeviceWithAnIdenticalRecording() =
        finishAfterSwitch(reconnect = false)

    @Test fun delayedConfirmationCannotFinishAPreviousSessionOnTheSameDevice() =
        finishAfterSwitch(reconnect = true)
}
