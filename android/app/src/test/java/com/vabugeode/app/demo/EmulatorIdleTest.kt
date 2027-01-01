package com.vabugeode.app.demo

import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.Proto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EmulatorIdleTest {
    private class Disk : EmulatorStorage {
        var saves = 0
        private var value: ByteArray? = null
        override fun load() = value?.copyOf()
        override fun save(bytes: ByteArray): Boolean {
            saves++
            value = bytes.copyOf()
            return true
        }
    }

    private fun TestScope.device(storage: Disk) = DemoDevice(backgroundScope, storage = storage,
        uptimeMs = { testScheduler.currentTime })

    private fun DemoDevice.action(action: Int) {
        val state = lifecycle.value
        assertEquals(Proto.ACK_OK, handle(Cmd.HikeAction(action, state.hike, state.revision, state.revision + 1)))
    }

    @Test fun idleHiddenHourDoesNotWriteOrPublishAndCatchesUpOnSelection() = runTest {
        val disk = Disk()
        val demo = device(disk)
        assertEquals(HikeStateMsg.IDLE, demo.lifecycle.value.phase)
        val start = demo.statusMsg(0).timeUtc
        val initial = disk.saves
        demo.setSelected(false)
        advanceTimeBy(3_600_000L)
        runCurrent()
        assertEquals(initial, disk.saves)
        assertEquals(start, demo.statusMsg(0).timeUtc)
        demo.setSelected(true)
        runCurrent()
        assertEquals(start + 3_600L * demo.speed.value, demo.statusMsg(0).timeUtc)
        assertEquals(initial + 1, disk.saves)
        assertEquals(0, demo.pointCount)
        demo.action(HikeStateMsg.START)
        assertEquals(start + 3_600L * demo.speed.value, demo.lifecycle.value.hike)
    }

    @Test fun activeAndManualPauseKeepTheirClockAndRecoveryWhileAnotherDeviceIsSelected() = runTest {
        val disk = Disk()
        val demo = device(disk)
        demo.speed.value = 120
        demo.action(HikeStateMsg.START)
        val hike = demo.lifecycle.value.hike
        demo.setSelected(false)
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(demo.pointCount > 1)
        assertTrue(disk.saves > 2)
        assertEquals(hike + 2_400, demo.statusMsg(0).timeUtc)
        assertEquals(Proto.ACK_OK, demo.handle(Cmd.Record(false)))
        val pausedCount = demo.pointCount
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(pausedCount, demo.pointCount)
        assertEquals(hike + 4_800, demo.statusMsg(0).timeUtc)
        demo.reboot()
        assertEquals(HikeStateMsg.ACTIVE, demo.lifecycle.value.phase)
        assertEquals(0, demo.statusMsg(0).flags and Proto.F_RECORDING)
        val rebooted = demo.statusMsg(0).timeUtc
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(rebooted + 1_200, demo.statusMsg(0).timeUtc)
        assertEquals(pausedCount, demo.pointCount)
        demo.setSelected(true)
        assertEquals(Proto.ACK_OK, demo.handle(Cmd.Record(true)))
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(demo.pointCount > pausedCount)
        assertEquals(hike, demo.lifecycle.value.hike)
    }

    @Test fun hiddenRecoveryRetainsItsCountdownAndCanBeResumedAfterSelectingDemo() = runTest {
        val demo = device(Disk())
        demo.action(HikeStateMsg.START)
        demo.setSelected(false)
        advanceTimeBy(15_000)
        runCurrent()
        demo.reboot(downtimeSeconds = 3_600)
        assertEquals(HikeStateMsg.RECOVERY, demo.lifecycle.value.phase)
        val rebooted = demo.statusMsg(0).timeUtc
        val pausedCount = demo.pointCount
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(rebooted + 150, demo.statusMsg(0).timeUtc)
        assertEquals(pausedCount, demo.pointCount)
        demo.setSelected(true)
        demo.action(HikeStateMsg.RESUME)
        assertEquals(HikeStateMsg.ACTIVE, demo.lifecycle.value.phase)
        assertTrue(demo.pointCount > pausedCount)
    }

    @Test fun restoredFinishedHikeDoesNotRewriteCheckpointsOrAlterArchivedMeasurements() = runTest {
        val disk = Disk()
        val source = device(disk)
        source.action(HikeStateMsg.START)
        advanceTimeBy(10_000)
        runCurrent()
        source.action(HikeStateMsg.FINISH)
        source.setSelected(false)
        val completed = source.lifecycle.value
        val restored = device(disk)
        restored.setSelected(false)
        val expected = restored.recorded()
        val initial = disk.saves
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(initial, disk.saves)
        restored.setSelected(true)
        runCurrent()
        assertEquals(HikeStateMsg.ENDED, restored.lifecycle.value.phase)
        assertEquals(completed.endedAt, restored.lifecycle.value.endedAt)
        assertEquals(expected, restored.recorded())
        assertEquals(completed.hike, restored.lifecycle.value.hike)
        restored.action(HikeStateMsg.START)
        assertNotEquals(completed.hike, restored.lifecycle.value.hike)
    }
}
