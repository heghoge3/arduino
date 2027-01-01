package com.vabugeode.app.data

import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QueuedButtonTest {
    private class Wire(val gadget: HikeLifecycleTest.Gadget = HikeLifecycleTest.Gadget().apply { patch = 62 }) :
        Transport by gadget {
        var gate: CompletableDeferred<Unit>? = null
        var controlGate = false
        var simulateLostResult = false
        val writes = mutableListOf<Cmd>()
        var attempts = 0
        var busyRemaining = 0

        private fun control(cmd: Cmd) = cmd is Cmd.Record || cmd == Cmd.Clap
        override suspend fun send(data: ByteArray): Boolean {
            val command = Codec.decodeCmd(data)
            if (command == Cmd.Find || controlGate && control(command)) gate?.await()
            if (control(command)) {
                writes += command
                // The ordinary GATT path can retry when a completion reports an error.
                if (simulateLostResult) writes += command
            }
            return gadget.send(data)
        }

        override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
            val command = Codec.decodeCmd(data)
            if (control(command)) {
                attempts++
                if (busyRemaining > 0) { busyRemaining--; return false }
                if (controlGate) gate?.await()
            }
            if (!allowed()) return false
            submitted()
            if (control(command)) writes += command
            return gadget.send(data) && !simulateLostResult
        }
    }

    private fun TestScope.ready(wire: Wire): ProtocolDeviceRepository {
        val repo = ProtocolDeviceRepository(backgroundScope, wire, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        assertTrue(repo.lifecycleFresh.value && repo.statusFresh.value)
        assertEquals(100L, repo.lifecycle.value?.hike)
        return repo
    }

    @Test fun queuedPauseAndClapCannotCrossToANewActiveRecording() = runTest {
        val wire = Wire()
        val repo = ready(wire)
        val gate = CompletableDeferred<Unit>().also { wire.gate = it }
        repo.findDevice()
        runCurrent()
        repo.setRecording(false)
        repo.clap()
        runCurrent()
        wire.gadget.life = wire.gadget.life.copy(hike = 101, revision = 9)
        wire.gadget.snapshot()
        runCurrent()
        assertEquals(101_000L, repo.hikeStartMs.value)
        assertTrue(repo.statusFresh.value)
        gate.complete(Unit)
        runCurrent()
        assertTrue("Commands leaked into next hike: " + wire.writes, wire.writes.isEmpty())
        repo.setRecording(false)
        runCurrent()
        assertEquals(listOf(Cmd.Record(false)), wire.writes)
    }

    @Test fun lastMomentRevisionChangeAtTheGattBoundaryAlsoBlocksResume() = runTest {
        val wire = Wire()
        val repo = ready(wire)
        wire.controlGate = true
        val gate = CompletableDeferred<Unit>().also { wire.gate = it }
        repo.setRecording(true)
        runCurrent()
        wire.gadget.life = wire.gadget.life.copy(revision = 8)
        wire.gadget.snapshot()
        runCurrent()
        assertEquals(HikeStateMsg.ACTIVE, repo.lifecycle.value?.phase)
        gate.complete(Unit)
        runCurrent()
        assertTrue(wire.writes.isEmpty())
    }

    @Test fun aLaterFreshStatusCannotReviveAnExpiredTap() = runTest {
        val wire = Wire()
        val repo = ready(wire)
        wire.controlGate = true
        val gate = CompletableDeferred<Unit>().also { wire.gate = it }
        repo.setRecording(false)
        runCurrent()
        advanceTimeBy(ProtocolDeviceRepository.STATUS_FRESH_MS)
        wire.gadget.snapshot()
        runCurrent()
        assertTrue(repo.statusFresh.value)
        gate.complete(Unit)
        runCurrent()
        assertTrue(wire.writes.isEmpty())
    }

    @Test fun closingAndReturningWhileTheRadioIsBusyDiscardsTheOldTap() = runTest {
        val wire = Wire()
        val repo = ready(wire)
        wire.controlGate = true
        val gate = CompletableDeferred<Unit>().also { wire.gate = it }
        repo.clap()
        runCurrent()
        repo.foreground = false
        repo.foreground = true
        gate.complete(Unit)
        runCurrent()
        assertTrue(wire.writes.isEmpty())
    }

    @Test fun onceAcceptedNeitherCommandIsRetriedOnAnAmbiguousGattResult() = runTest {
        val wire = Wire()
        val repo = ready(wire)
        wire.simulateLostResult = true
        repo.clap()
        runCurrent()
        repo.setRecording(false)
        runCurrent()
        assertEquals(listOf(Cmd.Clap, Cmd.Record(false)), wire.writes)
        assertEquals(2, wire.attempts)
    }

    @Test fun newSameHikeStatusWithNormalDelayStillPermitsBothControls() = runTest {
        val wire = Wire()
        val repo = ready(wire)
        wire.controlGate = true
        val gate = CompletableDeferred<Unit>().also { wire.gate = it }
        repo.clap()
        repo.setRecording(false)
        runCurrent()
        advanceTimeBy(400)
        wire.gadget.snapshot()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(Cmd.Clap, Cmd.Record(false)), wire.writes)
    }

    @Test fun busyStackBeforeSubmissionCanRetryButOnlyForTheCurrentHike() = runTest {
        val wire = Wire()
        val repo = ready(wire)
        wire.busyRemaining = 2
        repo.setRecording(false)
        advanceTimeBy(451)
        assertEquals(3, wire.attempts)
        assertEquals(listOf(Cmd.Record(false)), wire.writes)
        wire.writes.clear()
        wire.busyRemaining = 1
        repo.clap()
        runCurrent()
        wire.gadget.life = wire.gadget.life.copy(hike = 101, revision = 9)
        wire.gadget.snapshot()
        advanceTimeBy(1_000)
        assertTrue(wire.writes.isEmpty())
    }

    @Test fun pendingLifecycleOrInfoWithoutItsMatchingSnapshotCannotAcceptButtons() = runTest {
        val wire = Wire()
        val repo = ready(wire)
        repo.lifecyclePending.value = true
        repo.setRecording(false)
        runCurrent()
        assertTrue(wire.writes.isEmpty())
        repo.lifecyclePending.value = false
        repo.lifecycle.value = wire.gadget.life.copy(hike = 99L)
        repo.clap()
        runCurrent()
        assertTrue(wire.writes.isEmpty())
        repo.lifecycle.value = wire.gadget.life
        repo.clap()
        runCurrent()
        assertEquals(listOf(Cmd.Clap), wire.writes)
    }
}
