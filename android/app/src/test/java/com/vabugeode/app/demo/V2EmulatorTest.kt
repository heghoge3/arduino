package com.vabugeode.app.demo

import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.data.toTrackPoint
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.ui.components.chartBands
import com.vabugeode.app.ui.components.chartPointAt
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.VirtualTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class V2EmulatorTest {
    private class Disk: EmulatorStorage {
        var bytes:ByteArray?=null
        var fail=false
        override fun load()=bytes?.copyOf()
        override fun save(bytes:ByteArray):Boolean {if(fail)return false;this.bytes=bytes.copyOf();return true}
    }
    private class Rig(val scope:TestScope,val disk:Disk=Disk()) {
        val device=DemoDevice(scope.backgroundScope,storage=disk)
        val transport=VirtualTransport(scope.backgroundScope,device)
        val repo=ProtocolDeviceRepository(scope.backgroundScope,transport,emptyList(),elapsedMs={scope.testScheduler.currentTime})
        fun connect(){repo.connect();scope.advanceTimeBy(5000);scope.runCurrent()}
        suspend fun start(){assertTrue(repo.changeHike(HikeStateMsg.START));scope.advanceTimeBy(3000);scope.runCurrent()}
    }
    @Test fun activeTargetRequiresTheSameConfirmedHikeAndSurvivesReboot() = runTest {
        val rig = Rig(this)
        assertFalse(rig.repo.supportsActiveTarget())
        rig.connect()
        assertTrue(rig.repo.supportsActiveTarget())
        val goal = 55.1234567 to -123.4567890
        assertFalse(rig.repo.setActiveTarget(rig.repo.lifecycle.value!!, goal))
        rig.start()
        val active = rig.repo.lifecycle.value!!
        val change = Cmd.ActiveTarget(active.hike, active.revision, goal)
        assertFalse(rig.repo.setActiveTarget(active.copy(hike = active.hike + 1), goal))
        assertFalse(rig.repo.setActiveTarget(active.copy(revision = active.revision + 1), goal))
        assertFalse(rig.repo.setActiveTarget(active, Double.NaN to 1.0))
        assertEquals(Proto.ACK_BUSY, rig.device.handle(change.copy(hike = active.hike + 1)))
        assertEquals(Proto.ACK_BUSY, rig.device.handle(change.copy(revision = active.revision + 1)))
        rig.repo.lifecycleFresh.value = false
        assertFalse(rig.repo.setActiveTarget(active, goal))
        rig.repo.lifecycleFresh.value = true
        assertNull(rig.device.hikeTarget)
        assertTrue(rig.repo.setActiveTarget(active, goal))
        assertTrue(rig.repo.setActiveTarget(active, goal))
        assertEquals(active.revision, rig.device.lifecycle.value.revision)
        assertEquals(goal, rig.device.hikeTarget)
        assertEquals(goal, DemoDevice(backgroundScope, storage = rig.disk).hikeTarget)
    }

    @Test fun activeTargetCanChangeWhilePausedAndFailedWritesPreserveThePreviousPoint() = runTest {
        val rig = Rig(this)
        rig.connect()
        rig.start()
        val active = rig.repo.lifecycle.value!!
        assertEquals(Proto.ACK_OK, rig.device.handle(Cmd.Record(false)))
        val goal = 0.0 to 0.0
        assertTrue(rig.repo.setActiveTarget(active, goal))
        rig.disk.fail = true
        assertFalse(rig.repo.setActiveTarget(active, 1.0 to 2.0))
        assertFalse(rig.repo.setActiveTarget(active, null))
        assertEquals(goal, rig.device.hikeTarget)
        rig.disk.fail = false
        assertTrue(rig.repo.setActiveTarget(active, null))
        assertNull(rig.device.hikeTarget)
        assertTrue(rig.repo.setActiveTarget(active, goal))
        assertTrue(rig.repo.changeHike(HikeStateMsg.FINISH))
        assertFalse(rig.repo.setActiveTarget(active, goal))
        assertNull(rig.device.hikeTarget)
        advanceTimeBy(3000)
        runCurrent()
        rig.start()
        assertNull(rig.device.hikeTarget)
    }

    @Test fun targetConfiguredThroughBlePersistsAndAppliesToOnlyTheNextHike() = runTest {
        val rig = Rig(this)
        rig.connect()
        val before = requireNotNull(rig.repo.lifecycle.value)
        val goal = 60.1 to 30.5
        assertTrue(rig.repo.setHikeTarget(before, goal))
        assertNull(rig.device.hikeTarget)

        val restored = DemoDevice(backgroundScope, storage = rig.disk)
        val initial = restored.lifecycle.value
        assertEquals(Proto.ACK_OK, restored.handle(Cmd.HikeAction(HikeStateMsg.START, initial.hike, initial.revision, 1)))
        assertEquals(goal, restored.hikeTarget)
        assertEquals(Proto.ACK_BUSY, restored.handle(Cmd.HikeTarget(initial.hike, initial.revision, null)))

        val active = restored.lifecycle.value
        assertEquals(Proto.ACK_OK, restored.handle(Cmd.HikeAction(HikeStateMsg.FINISH, active.hike, active.revision, 2)))
        assertNull(restored.hikeTarget)
        val ended = restored.lifecycle.value
        assertEquals(Proto.ACK_OK, restored.handle(Cmd.HikeAction(HikeStateMsg.START, ended.hike, ended.revision, 3)))
        assertNull(restored.hikeTarget)
    }

    @Test fun walkingSpeedAndRestChangeTheRecordedHike() = runTest {
        val device = DemoDevice(backgroundScope)
        device.speed.value = 1
        val start = Cmd.HikeAction(HikeStateMsg.START, 0, device.lifecycle.value.revision, 1)
        assertEquals(Proto.ACK_OK, device.handle(start))
        val hikeId = device.hikeStartUtcSec

        device.setWalkingSpeedKmh(2.0)
        advanceTimeBy(60_000)
        runCurrent()
        val slow = device.statusMsg(0)
        assertTrue(slow.distanceM in 28L..38L)
        assertTrue(slow.steps in 36L..52L)
        assertTrue(slow.speedKmh in 1.0..3.0)

        device.setWalkingSpeedKmh(6.0)
        advanceTimeBy(60_000)
        runCurrent()
        val fast = device.statusMsg(0)
        assertTrue(fast.distanceM - slow.distanceM in 90L..110L)
        assertTrue(fast.speedKmh in 5.0..7.0)

        device.setRestMode(EmulatorRestMode.REST)
        val pointCount = device.pointCount
        advanceTimeBy(120_000)
        runCurrent()
        val rested = device.statusMsg(0)
        assertEquals(PowerMode.CAMP.ordinal, rested.mode)
        assertEquals(0.0, rested.speedKmh, 0.0)
        assertEquals(fast.steps, rested.steps)
        assertEquals(fast.distanceM, rested.distanceM)
        assertTrue(device.pointCount > pointCount)
        assertTrue(device.recorded().first.drop(pointCount).all { it.steps == fast.steps && !it.measurementGap })

        device.setRestMode(EmulatorRestMode.WALK)
        advanceTimeBy(20_000)
        runCurrent()
        val walking = device.statusMsg(0)
        assertEquals(PowerMode.MOVING.ordinal, walking.mode)
        assertTrue(walking.steps > rested.steps)
        assertTrue(walking.distanceM > rested.distanceM)
        assertEquals(hikeId, device.hikeStartUtcSec)

        device.setRestMode(EmulatorRestMode.SCENARIO)
        device.speed.value = 120
        advanceTimeBy(22_000)
        runCurrent()
        assertEquals(PowerMode.CAMP.ordinal, device.statusMsg(0).mode)
        device.setRestMode(EmulatorRestMode.WALK)
        assertEquals(PowerMode.MOVING.ordinal, device.statusMsg(0).mode)
    }

    @Test fun connectingEmulatorDoesNotQueryFirmwareUpdate() = runTest {
        val rig = Rig(this)
        val notices = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            rig.repo.notices.collect { notices.add(it) }
        }
        rig.connect()

        assertTrue(rig.repo.statusFresh.value)
        assertTrue(notices.toString(), notices.isEmpty())
        assertFalse(rig.repo.log.value.any { it.name.startsWith("ACK 0x30") })
    }

    @Test fun reconnectsAfterRestoreOfLongRunningEmulator() = runTest {
        val disk = Disk()
        val previousProcess = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val device = DemoDevice(previousProcess, storage = disk)
        device.speed.value = 120
        val initialTime = device.statusMsg(0).timeUtc
        val elapsedSeconds = 35L * 24 * 60 * 60
        advanceTimeBy(elapsedSeconds * 1_000 / device.speed.value)
        runCurrent()
        assertTrue(device.checkpoint())
        previousProcess.cancel()

        val restored = Rig(this, disk)
        assertEquals(initialTime + elapsedSeconds, restored.device.statusMsg(0).timeUtc)
        restored.connect()
        assertTrue(restored.repo.statusFresh.value)
        val env = restored.repo.status.value!!.env
        assertTrue(env.pressureHpa > 0)
        assertTrue(env.altBaro.isFinite())
    }

    @Test fun idleExplicitStartFinishAndNextStartUseRealProtocol()=runTest {
        val r=Rig(this);r.connect()
        assertEquals(0,r.repo.lifecycle.value!!.phase);assertEquals(0,r.device.pointCount)
        r.start();val id=r.device.hikeStartUtcSec
        advanceTimeBy(5000);runCurrent();assertTrue(r.device.pointCount>0)
        assertTrue(r.repo.changeHike(HikeStateMsg.FINISH));val n=r.device.pointCount
        advanceTimeBy(5000);runCurrent()
        assertEquals(n,r.device.pointCount);assertEquals(id,r.device.hikeStartUtcSec)
        assertEquals(3,r.repo.lifecycle.value!!.phase)
        r.start();assertTrue(r.device.hikeStartUtcSec>id)
        assertEquals(3,r.device.archivedEnd(id)!!.phase)
    }
    @Test fun longInterruptionAndSdErrorDoNotSilentlyCloseOrStart()=runTest {
        val r=Rig(this);r.connect();r.start();val id=r.device.hikeStartUtcSec
        r.device.reboot(downtimeSeconds = 3600);advanceTimeBy(5000);runCurrent()
        assertEquals(2,r.repo.lifecycle.value!!.phase);assertEquals(id,r.device.hikeStartUtcSec)
        val n=r.device.pointCount;advanceTimeBy(3000);runCurrent();assertEquals(n,r.device.pointCount)
        r.device.setSdFailure(true)
        assertFalse(r.repo.changeHike(HikeStateMsg.FINISH));assertEquals(2,r.device.lifecycle.value.phase)
        r.device.setSdFailure(false);advanceTimeBy(2000);runCurrent()
        assertTrue(r.repo.changeHike(HikeStateMsg.RESUME));assertEquals(id,r.device.hikeStartUtcSec)
    }
    @Test fun shortRebootResumesSameHikeAndMarksGapWithoutPhone()=runTest {
        val disk = Disk()
        val device=DemoDevice(backgroundScope, storage = disk)
        device.handle(Cmd.SetTime(1_790_000_000,180))
        device.handle(Cmd.HikeAction(1,0,device.lifecycle.value.revision,9))
        advanceTimeBy(500);runCurrent()
        val lastSnapshot = disk.bytes!!.copyOf()
        val earlierCount = device.pointCount
        advanceTimeBy(2_000);runCurrent()
        val id=device.hikeStartUtcSec
        val before=device.recorded().first
        assertTrue(before.size > earlierCount)
        assertArrayEquals(lastSnapshot, disk.bytes)
        device.reboot(downtimeSeconds=60)
        assertEquals(HikeStateMsg.ACTIVE,device.lifecycle.value.phase)
        assertEquals(id,device.hikeStartUtcSec)
        val after=device.recorded().first
        assertEquals(before.size+1,after.size)
        for ((a,b) in before.zip(after)) assertArrayEquals(Codec.encode(a),Codec.encode(b))
        assertTrue(after.last().breakBefore)
        assertEquals(3,after.last().src)
        assertTrue(after.last().timeUtc>before.last().timeUtc)
        val points=after.map { it.toTrackPoint() }
        val gap=chartBands(points).single { it.restart }
        assertNull(chartPointAt(points.map { it.tsUtcMs to it.tempRaw },gap.startMs+1,listOf(gap.endMs)))
        advanceTimeBy(2_000);runCurrent()
        assertTrue(device.pointCount>after.size)
    }

    @Test fun immediatePowerLossCanResumeFromStartPointButFailedSdRequiresRecovery() = runTest {
        val device = DemoDevice(backgroundScope)
        device.handle(Cmd.SetTime(1_790_000_000, 180))
        assertEquals(Proto.ACK_OK, device.handle(Cmd.HikeAction(HikeStateMsg.START, 0, device.lifecycle.value.revision, 9)))
        val id = device.hikeStartUtcSec
        assertEquals(1, device.pointCount)
        device.losePower()
        device.reboot(downtimeSeconds = 3_599)
        assertEquals(HikeStateMsg.ACTIVE, device.lifecycle.value.phase)
        assertEquals(id, device.hikeStartUtcSec)
        assertEquals(2, device.pointCount)

        device.setSdFailure(true)
        device.reboot()
        assertEquals(HikeStateMsg.RECOVERY, device.lifecycle.value.phase)
        assertEquals(id, device.hikeStartUtcSec)
        assertEquals(2, device.pointCount)
    }
    @Test fun fullPauseFreezesMeasurementsAndSurvivesReboot() = runTest {
        val r = Rig(this)
        r.connect()
        r.start()
        val id = r.device.hikeStartUtcSec
        r.repo.setRecording(false)
        advanceTimeBy(2_000)
        runCurrent()
        val before = r.device.statusMsg(0)
        val points = r.device.pointCount
        val marks = r.device.markCount
        assertEquals(0, before.flags and Proto.F_RECORDING)
        assertEquals(Proto.ACK_BUSY, r.device.handle(Cmd.Mark(0, "")))
        advanceTimeBy(65_000)
        runCurrent()
        val held = r.device.statusMsg(0)
        assertEquals(before.steps, held.steps)
        assertEquals(before.tempRaw, held.tempRaw)
        assertEquals(before.battMv, held.battMv)
        assertEquals(points, r.device.pointCount)
        assertEquals(marks, r.device.markCount)

        r.device.reboot(downtimeSeconds = 7_200)
        advanceTimeBy(8_000)
        runCurrent()
        assertEquals(id, r.device.hikeStartUtcSec)
        assertEquals(HikeStateMsg.ACTIVE, r.device.lifecycle.value.phase)
        assertEquals(points, r.device.pointCount)
        r.repo.setRecording(true)
        advanceTimeBy(3_000)
        runCurrent()
        val resumed = Codec.decodeMsg(Codec.encode(r.device.recorded().first[points])) as PointMsg
        assertTrue(resumed.measurementGap)
        assertTrue(resumed.breakBefore)
        val gap = chartBands(r.device.recorded().first.map { it.toTrackPoint() }).single { it.label == "пауза" }
        assertTrue(gap.restart)
        r.repo.setRecording(false)
        advanceTimeBy(2_000)
        runCurrent()
        val pausedCount = r.device.pointCount
        assertTrue(r.repo.changeHike(HikeStateMsg.FINISH))
        assertEquals(pausedCount, r.device.pointCount)
    }
    @Test fun lostReplyIsReconciledWithoutAnotherTransition()=runTest {
        val r=Rig(this);r.connect();r.start()
        r.device.loseNextReply.value=true
        assertFalse(r.repo.changeHike(HikeStateMsg.FINISH))
        assertTrue(r.repo.lifecyclePending.value);assertEquals(3,r.device.lifecycle.value.phase)
        val revision=r.device.lifecycle.value.revision
        r.repo.refreshInfo();advanceTimeBy(1000);runCurrent()
        assertFalse(r.repo.lifecyclePending.value);assertEquals(3,r.repo.lifecycle.value!!.phase)
        assertEquals(revision,r.device.lifecycle.value.revision)
    }
    @Test fun persistentDeviceSurvivesPhoneRestartAndRefusesCorruption()=runTest {
        val disk=Disk();val d=DemoDevice(backgroundScope,storage=disk)
        assertEquals(Proto.ACK_OK,d.handle(Cmd.HikeAction(1,0,d.lifecycle.value.revision,22)))
        val id=d.hikeStartUtcSec
        val restored=DemoDevice(backgroundScope,storage=disk)
        assertEquals(id,restored.hikeStartUtcSec);assertEquals(1,restored.lifecycle.value.phase)
        restored.reboot();assertEquals(2,restored.lifecycle.value.phase)
        disk.bytes!![8]=(disk.bytes!![8].toInt() xor 1).toByte()
        val broken=DemoDevice(backgroundScope,storage=disk)
        assertEquals(4,broken.lifecycle.value.phase)
        assertEquals(Proto.ACK_BUSY,broken.handle(Cmd.HikeAction(1,0,1,33)))
    }
    @Test fun persistenceFailureAndRepeatedCommandNeverCreateSecondHike()=runTest {
        val disk=Disk();val d=DemoDevice(backgroundScope,storage=disk)
        val command=Cmd.HikeAction(1,0,1,9)
        disk.fail=true;assertEquals(Proto.ACK_BUSY,d.handle(command));assertEquals(4,d.lifecycle.value.phase)
        disk.fail=false;d.reboot();assertEquals(Proto.ACK_OK,d.handle(command));val id=d.hikeStartUtcSec
        assertEquals(Proto.ACK_OK,d.handle(command));assertEquals(id,d.hikeStartUtcSec)
        assertEquals(Proto.ACK_BUSY,d.handle(command.copy(operation=10)))
    }
    @Test fun checkpointPreservesRecordedWirePackets()=runTest {
        val disk=Disk();val d=DemoDevice(backgroundScope,storage=disk)
        d.restart(historyMin=30,live=false);assertTrue(d.checkpoint())
        val saved=d.recorded()
        val restored=DemoDevice(backgroundScope,storage=disk).recorded()
        assertEquals(saved.first.size,restored.first.size)
        for((a,b) in saved.first.zip(restored.first))assertArrayEquals(Codec.encode(a),Codec.encode(b))
        for((a,b) in saved.second.zip(restored.second))assertArrayEquals(Codec.encode(a),Codec.encode(b))
    }
    @Test fun shutdownWithAndWithoutFinishPreservesCorrectState()=runTest {
        val d=DemoDevice(backgroundScope)
        d.handle(Cmd.HikeAction(1,0,1,9));val id=d.hikeStartUtcSec
        assertTrue(d.shutdown(false));assertFalse(d.powered.value);d.reboot()
        assertEquals(2,d.lifecycle.value.phase);assertEquals(id,d.hikeStartUtcSec)
        assertTrue(d.shutdown(true));d.reboot();assertEquals(3,d.lifecycle.value.phase)
    }
}
