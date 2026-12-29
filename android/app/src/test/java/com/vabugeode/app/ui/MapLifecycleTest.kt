package com.vabugeode.app.ui

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.vabugeode.app.ui.screens.MapLifecycleBinding
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class MapLifecycleTest {
    private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
    private val life = owner.lifecycle
    private val events = mutableListOf<String>()
    private fun attach() = MapLifecycleBinding(life,
        { events.add("start") }, { events.add("resume") }, { events.add("pause") },
        { events.add("stop") }, { events.add("destroy") },
    )

    @Test fun sixtyFourVisitsDuringAnAlreadyResumedActivityStayBalanced() {
        life.currentState = Lifecycle.State.RESUMED
        repeat(64) { attach().close() }
        assertEquals(64, events.count { it == "start" })
        assertEquals(64, events.count { it == "resume" })
        assertEquals(64, events.count { it == "pause" })
        assertEquals(64, events.count { it == "stop" })
        assertEquals(64, events.count { it == "destroy" })
        assertEquals(0, life.observerCount)
    }

    @Test fun leavingAfterStopDoesNotStopTheRendererAgain() {
        life.currentState = Lifecycle.State.CREATED
        val binding = attach()
        life.currentState = Lifecycle.State.RESUMED
        life.currentState = Lifecycle.State.CREATED
        binding.close()
        assertEquals(listOf("start", "resume", "pause", "stop", "destroy"), events)
        assertEquals(0, life.observerCount)
    }

    @Test fun neverStartedRendererDoesNotReceivePauseOrStop() {
        life.currentState = Lifecycle.State.CREATED
        attach().close()
        assertEquals(listOf("destroy"), events)
    }

    @Test fun ownerDestructionAndCompositionDisposalReleaseTheMapExactlyOnce() {
        life.currentState = Lifecycle.State.STARTED
        val binding = attach()
        life.currentState = Lifecycle.State.DESTROYED
        assertEquals(listOf("start", "stop", "destroy"), events)
        binding.close()
        assertEquals(listOf("start", "stop", "destroy"), events)
    }

    @Test fun repeatedBackgroundAndSplitScreenCyclesKeepTheMapAliveUntilDisposal() {
        val binding = attach()
        repeat(12) {
            life.currentState = Lifecycle.State.RESUMED
            life.currentState = Lifecycle.State.STARTED
            life.currentState = Lifecycle.State.RESUMED
            life.currentState = Lifecycle.State.CREATED
        }
        assertFalse("destroy" in events)
        binding.close()
        assertEquals(12, events.count { it == "start" })
        assertEquals(24, events.count { it == "resume" })
        assertEquals(24, events.count { it == "pause" })
        assertEquals(12, events.count { it == "stop" })
        assertEquals(1, events.count { it == "destroy" })
    }
}
