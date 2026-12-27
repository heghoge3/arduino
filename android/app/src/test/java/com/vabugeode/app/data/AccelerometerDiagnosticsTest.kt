package com.vabugeode.app.data

import com.vabugeode.app.model.CheckLevel
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.Channel
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import com.vabugeode.app.ui.gadgetIssues
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccelerometerDiagnosticsTest {
    private val missing = CheckMsg(3, 2, 1, 0x69)
    private val healthy = CheckMsg(3, 0, 0, 0x69)
    private val report = InfoMsg(0, 1, 53, 1, 10, 100, 90, 0, 100, listOf(missing))
    private val active = HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 7, 100, 0, 0)
    private val paused = StatusMsg(
        timeUtc = 110, mode = 0, flags = Proto.F_SD_OK, fix = 0, satsUsed = 0, satsView = 0,
        hdop = null, lat = null, lon = null, src = 0, spoofMask = 0, altGps = null,
        speedKmh = 0.0, courseDeg = 0.0, tempRaw = null, tempCorr = null, humidity = 0.0,
        pressureHpa = 0.0, altBaro = null, trend3h = null, battMv = 3900, battMa = 0.0,
        battPct = 85, usedMah = 0, steps = 5, headingDeg = 0.0, distanceM = 4, hoursLeft = 10.0, seq = 1,
    )
    private val recording = paused.copy(flags = Proto.F_SD_OK or Proto.F_RECORDING, seq = 2)

    private class Gadget(private val scope: TestScope) : Transport {
        override val key = "pause"
        override val deviceName = key
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 10)
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        var infoRequests = 0
        override suspend fun send(data: ByteArray): Boolean {
            if (Codec.decodeCmd(data) == Cmd.GetInfo) infoRequests++
            return true
        }

        val repo = ProtocolDeviceRepository(scope.backgroundScope, this, emptyList(),
            elapsedMs = { scope.testScheduler.currentTime })
        val checks get() = repo.info.value!!.checks
        val accelerometer get() = checks.single { it.id == 3 }
        val warnings get() = gadgetIssues(repo.status.value!!, checks).map { it.key }
        init {
            scope.runCurrent()
            repo.connect()
            scope.runCurrent()
        }
        fun receive(vararg packets: DeviceMsg) {
            packets.forEach {
                val channel = if (it is StatusMsg) Channel.STATUS else Channel.EVENT
                assertTrue(incoming.tryEmit(Packet(channel, Codec.encode(it))))
                scope.runCurrent()
            }
        }
    }

    @Test fun confirmsPauseInAnyPacketOrderAndPreservesOtherFaults() = runTest {
        val info = report.copy(checks = listOf(missing, CheckMsg(5, 2, 1, 0x76)))
        val packets = listOf(info, paused, active)
        for (first in packets) for (second in packets - first) {
            val g = Gadget(this)
            g.receive(first, second, (packets - first - second).single())
            assertEquals(CheckLevel.DEFERRED, g.accelerometer.level)
            assertTrue(g.accelerometer.detail.contains("Пауза"))
            assertEquals(listOf("module-5"), g.warnings)
            assertEquals(1, g.infoRequests)
        }
    }

    @Test fun noExceptionForDifferentFaultsDevicesOrPhases() = runTest {
        val g = Gadget(this)
        g.receive(report, paused)
        assertEquals(CheckLevel.ERROR, g.accelerometer.level)
        for (phase in listOf(HikeStateMsg.IDLE, HikeStateMsg.RECOVERY, HikeStateMsg.ENDED, HikeStateMsg.ERROR)) {
            g.receive(active.copy(phase = phase, hike = if (phase == HikeStateMsg.IDLE) 0 else 100,
                endedAt = if (phase == HikeStateMsg.ENDED) 110 else 0))
            assertEquals(CheckLevel.ERROR, g.accelerometer.level)
        }
        g.receive(active.copy(hike = 101))
        assertEquals(CheckLevel.ERROR, g.accelerometer.level)
        g.receive(active)
        assertEquals(CheckLevel.DEFERRED, g.accelerometer.level)
        for (ineligible in listOf(
            report.copy(fwPatch = 43), report.copy(fwPatch = 54),
            report.copy(checks = listOf(missing.copy(addr = 0x68))),
            report.copy(checks = listOf(missing.copy(code = 2))),
        )) {
            g.receive(ineligible)
            assertEquals(CheckLevel.ERROR, g.accelerometer.level)
            assertEquals(listOf("module-3"), g.warnings)
        }
    }

    @Test fun infoCanBeatThePausedStatusForPhoneAndHardwareButtons() = runTest {
        for (phone in listOf(true, false)) {
            val g = Gadget(this)
            g.receive(report.copy(checks = listOf(healthy)), active, recording)
            if (phone) {
                g.repo.setRecording(false)
                runCurrent()
                assertEquals(2, g.infoRequests)
            }
            g.receive(report, active, report)
            assertEquals(CheckLevel.DEFERRED, g.accelerometer.level)
            assertTrue(g.warnings.isEmpty())
            g.receive(paused.copy(seq = 3), report, active)
            assertEquals(CheckLevel.DEFERRED, g.accelerometer.level)
            assertTrue(g.warnings.isEmpty())
            val before = g.infoRequests
            if (phone) g.repo.setRecording(true)
            g.receive(recording.copy(seq = 4))
            assertEquals(before + 1, g.infoRequests)
            g.receive(report.copy(checks = listOf(healthy)), active)
            assertEquals(CheckLevel.OK, g.accelerometer.level)
            assertTrue(g.warnings.isEmpty())
        }
    }

    @Test fun firstRecordingStatusAfterLosingAHealthySensorShowsTheFault() = runTest {
        val g = Gadget(this)
        g.receive(report.copy(checks = listOf(healthy)), active, recording, report)
        assertTrue(g.warnings.isEmpty())
        g.receive(recording.copy(seq = 3))
        assertEquals(listOf("module-3"), g.warnings)
    }

    @Test fun confirmedFaultPersistsOnReconnectToTheSamePausedHike() = runTest {
        val g = Gadget(this)
        g.receive(report.copy(checks = listOf(healthy)), active, recording, report, active,
            recording.copy(seq = 3), paused.copy(seq = 4))
        assertEquals(CheckLevel.ERROR, g.accelerometer.level)
        g.repo.disconnect()
        runCurrent()
        g.repo.connect()
        runCurrent()
        g.receive(report, paused, active)
        assertEquals(listOf("module-3"), g.warnings)
        g.receive(recording, report.copy(checks = listOf(healthy)))
        assertEquals(CheckLevel.OK, g.accelerometer.level)
    }

    @Test fun realFailureWhileRecordingSurvivesPauseUntilHealthyCheck() = runTest {
        val g = Gadget(this)
        g.receive(report, active, recording, paused, report)
        assertEquals(CheckLevel.ERROR, g.accelerometer.level)
        assertEquals(listOf("module-3"), g.warnings)
        g.receive(recording, report.copy(checks = listOf(healthy)))
        assertEquals(CheckLevel.OK, g.accelerometer.level)
        g.receive(paused, report)
        assertEquals(CheckLevel.DEFERRED, g.accelerometer.level)
    }

    @Test fun resumeRechecksOnceAndUsesTheNextReportEvenIfUnchanged() = runTest {
        for (result in listOf(healthy, missing)) {
            val g = Gadget(this)
            g.receive(report, active, paused, recording, recording.copy(seq = 3), active)
            assertEquals(2, g.infoRequests)
            assertEquals(CheckLevel.DEFERRED, g.accelerometer.level)
            assertTrue(g.warnings.isEmpty())
            g.receive(report.copy(checks = listOf(result)))
            assertEquals(if (result == healthy) CheckLevel.OK else CheckLevel.ERROR, g.accelerometer.level)
        }
    }

    @Test fun lostInfoReplyCannotSuppressTheFaultIndefinitely() = runTest {
        val g = Gadget(this)
        g.receive(report, active, paused, recording)
        repeat(5) {
            advanceTimeBy(1_000)
            g.receive(recording.copy(seq = it + 3))
        }
        assertEquals(2, g.infoRequests)
        assertEquals(listOf("module-3"), g.warnings)
    }

    @Test fun staleStatusAndPreviousConnectionDoNotConfirmAPause() = runTest {
        val g = Gadget(this)
        g.receive(report, active, paused)
        advanceTimeBy(ProtocolDeviceRepository.STATUS_FRESH_MS)
        runCurrent()
        assertEquals(CheckLevel.ERROR, g.accelerometer.level)
        g.receive(paused)
        assertEquals(CheckLevel.DEFERRED, g.accelerometer.level)
        g.repo.disconnect()
        runCurrent()
        g.repo.connect()
        runCurrent()
        g.receive(report, paused)
        assertEquals(CheckLevel.ERROR, g.accelerometer.level)
        g.receive(active)
        assertEquals(CheckLevel.DEFERRED, g.accelerometer.level)
    }
}
