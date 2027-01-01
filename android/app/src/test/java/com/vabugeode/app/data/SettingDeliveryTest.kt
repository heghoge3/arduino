package com.vabugeode.app.data

import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingDeliveryTest {
    private class Peer : Transport {
        override val key = "test"
        override val deviceName = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 50)
        val writes = mutableListOf<Cmd>()
        val mounts = mutableListOf<Cmd.PdrSettings>()
        var failAfterSubmit = false
        var sendAllowed = true
        var result: Int? = Proto.ACK_OK
        var onceCalls = 0
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        suspend fun packet(m: DeviceMsg) = incoming.emit(Packet(Channel.EVENT, Codec.encode(m)))
        suspend fun identify(patch: Int = 52) = packet(InfoMsg(
            0, 1, patch, 1, 25, 8000, 7800, 0, 1793000000, emptyList(),
            tempOffset100 = if (patch >= 16) 50 else null, strideCm = if (patch >= 16) 108 else null,
        ))
        override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
            onceCalls++
            if (!sendAllowed || !allowed()) return false
            submitted()
            return send(data)
        }
        override suspend fun send(data: ByteArray): Boolean {
            val cmd = Codec.decodeCmd(data)
            if (cmd is Cmd.PdrSettings) mounts += cmd
            if (cmd !is Cmd.TemperatureOffset && cmd !is Cmd.SetStart && cmd !is Cmd.SetStride && cmd !is Cmd.SetIntervals && cmd !is Cmd.SetDebug) return true
            writes += cmd
            result?.let { packet(AckMsg(Codec.cmdCode(data), it)) }
            delay(10) // Device notification can beat Android's write callback.
            return !failAfterSubmit
        }
    }

    @Test fun acceptedByDeviceBeforeGattFailureSendsOnceAndDoesNotBlockNextChange() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.connect()
        advanceTimeBy(50)
        p.identify()
        advanceTimeBy(50)
        p.failAfterSubmit = true
        assertTrue(r.setTemperatureOffset(-400))
        assertEquals(-400, r.temperatureOffset100.value)
        assertTrue(r.setStart(60.0, 30.0))
        assertTrue(r.setTemperatureOffset(100))
        assertEquals(3, p.onceCalls)
        assertEquals(3, p.writes.size)
    }

    @Test fun unknownFirmwareAndDowngradeAreNeverAllowedToUseLastConnection() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.connect()
        advanceTimeBy(100)
        p.identify()
        advanceTimeBy(100)
        assertEquals(50, r.temperatureOffset100.value)
        r.disconnect()
        advanceTimeBy(100)
        r.connect()
        advanceTimeBy(100)
        assertFalse(r.setTemperatureOffset(200))
        assertFalse(r.setStart(60.0, 30.0))
        p.identify(15)
        advanceTimeBy(50)
        assertNull(r.temperatureOffset100.value)
        assertFalse(r.setTemperatureOffset(200))
        assertTrue(p.writes.isEmpty())
    }

    @Test fun rejectedBeforeSubmissionAndBusyCanRetryButLostReplyCannot() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.connect()
        advanceTimeBy(100)
        p.identify()
        advanceTimeBy(100)
        p.sendAllowed = false
        assertFalse(r.setTemperatureOffset(250))
        assertTrue(p.writes.isEmpty())
        p.sendAllowed = true
        p.result = Proto.ACK_BUSY
        assertFalse(r.setTemperatureOffset(250))
        assertEquals(50, r.temperatureOffset100.value)
        p.result = null
        assertFalse(r.setTemperatureOffset(300))
        p.packet(AckMsg(Proto.CMD_TEMP_OFFSET, Proto.ACK_OK))
        advanceTimeBy(50)
        assertFalse(r.setTemperatureOffset(350))
        assertEquals(50, r.temperatureOffset100.value)
        assertEquals(2, p.writes.size)
        assertFalse(r.settingBusy.value)
        assertEquals(3, p.onceCalls)
    }

    @Test fun oneActionableMessageForEachRejectionAndNoReconnectAdviceBeforeSubmission() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        val notices = mutableListOf<String>()
        backgroundScope.launch { r.notices.collect { notices.add(it) } }
        r.connect()
        advanceTimeBy(100)
        p.identify()
        advanceTimeBy(100)
        notices.clear()
        p.result = Proto.ACK_BUSY
        assertFalse(r.setTemperatureOffset(100))
        advanceTimeBy(50)
        assertTrue(notices.single().contains("занят"))
        notices.clear()
        p.sendAllowed = false
        assertFalse(r.setTemperatureOffset(100))
        advanceTimeBy(50)
        assertTrue(notices.single().contains("не отправлена"))
        notices.clear()
        p.sendAllowed = true
        p.result = null
        assertFalse(r.setTemperatureOffset(100))
        advanceTimeBy(50)
        assertTrue(notices.single().contains("Переподключитесь"))
    }

    private fun strideInfo(stride: Int? = null) = InfoMsg(
        0, 1, 62, 1, 25, 8000, 7800, Proto.INFO_DEVICE_OPTIONS, 1793000000, emptyList(),
        tempOffset100 = stride?.let { 50 }, strideCm = stride,
        options = stride?.let { DeviceOptions(10, 120, -120, true, false) },
    )

    @Test fun oldPhoneDefaultsCannotOverwriteMountBeforeOrAfterOptions() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.restoreStrideChoice(98, Cmd.PdrSettings(98, 0, false))
        r.connect()
        advanceTimeBy(100)
        p.packet(strideInfo())
        advanceTimeBy(100)
        assertTrue(r.strideOnlyAvailable.value)
        assertTrue(p.writes.isEmpty() && p.mounts.isEmpty())
        repeat(3) { p.packet(strideInfo(109)) }
        advanceTimeBy(100)
        assertEquals(listOf(Cmd.SetStride(98)), p.writes)
        assertTrue(p.mounts.isEmpty())
        assertEquals(Cmd.PdrSettings(98, -120, true), r.pdrSettings.value)
        r.disconnect()
        advanceTimeBy(100)
        assertFalse(r.strideOnlyAvailable.value)
        r.connect()
        advanceTimeBy(100)
        p.packet(strideInfo(98))
        advanceTimeBy(100)
        assertEquals(1, p.writes.size)
        assertTrue(p.mounts.isEmpty())
    }

    @Test fun changingBeforeOptionsArriveCannotReplaceUnknownMountOrTriggerAnOldRestore() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.restoreStrideChoice(98, Cmd.PdrSettings(98, 0, false))
        r.connect()
        advanceTimeBy(100)
        p.packet(strideInfo())
        advanceTimeBy(100)
        assertTrue(r.changeStride(111))
        p.packet(strideInfo(111))
        advanceTimeBy(100)
        assertEquals(listOf(Cmd.SetStride(111)), p.writes)
        assertTrue(p.mounts.isEmpty())
        assertEquals(Cmd.PdrSettings(111, -120, true), r.pdrSettings.value)
    }

    @Test fun strideIsConfirmedAndNeverFallsBackToCombinedCommand() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.connect()
        advanceTimeBy(100)
        assertFalse(r.changeStride(99))
        p.packet(strideInfo(109))
        advanceTimeBy(100)
        val session = r.targetSession
        p.result = Proto.ACK_BUSY
        assertFalse(r.changeStride(98))
        assertEquals(109, r.pdrSettings.value.strideCm)
        p.result = Proto.ACK_OK
        p.failAfterSubmit = true
        assertTrue(r.changeStride(99))
        assertEquals(Cmd.PdrSettings(99, -120, true), r.pdrSettings.value)
        p.result = null
        assertFalse(r.changeStride(100))
        assertFalse(r.changeStride(101))
        assertEquals(99, r.pdrSettings.value.strideCm)
        r.disconnect()
        advanceTimeBy(100)
        r.connect()
        advanceTimeBy(100)
        p.identify()
        advanceTimeBy(100)
        assertFalse(r.changeStride(99))
        assertFalse(r.changeStride(99, session))
        assertTrue(p.mounts.isEmpty())
        assertEquals(listOf(Cmd.SetStride(98), Cmd.SetStride(99), Cmd.SetStride(100)), p.writes)
    }

    @Test fun noSilentLegacyFallbackAfterRestoringOnlyTheStride() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.restoreStrideChoice(98, null)
        assertEquals(98, r.pdrSettings.value.strideCm)
        r.connect()
        advanceTimeBy(100)
        p.identify()
        advanceTimeBy(100)
        assertEquals(108, r.pdrSettings.value.strideCm)
        assertTrue(p.writes.isEmpty() && p.mounts.isEmpty())
        r.disconnect()
        advanceTimeBy(100)
        r.connect()
        advanceTimeBy(100)
        p.packet(strideInfo(98))
        advanceTimeBy(100)
        assertEquals(Cmd.PdrSettings(98, -120, true), r.pdrSettings.value)
        assertTrue(p.writes.isEmpty() && p.mounts.isEmpty())
    }

    @Test fun changingBothIntervalsKeepsMountAndChecksCurrentSessionAndAck() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.connect()
        advanceTimeBy(100)
        p.packet(strideInfo(111))
        advanceTimeBy(100)
        val session = r.targetSession
        val initial = r.deviceOptions.value!!
        assertTrue(r.changeIntervals(10, 120, initial, session))
        assertTrue(p.writes.isEmpty())
        p.result = Proto.ACK_BUSY
        assertFalse(r.changeIntervals(2, 3600, initial, session))
        assertEquals(initial, r.deviceOptions.value)
        p.result = Proto.ACK_OK
        assertTrue(r.changeIntervals(1, 3600, initial, session))
        val next = initial.copy(movingSec = 1, campSec = 3600)
        assertEquals(next, r.deviceOptions.value)
        assertFalse(r.changeIntervals(7, 31, initial, session))
        p.packet(strideInfo(111).copy(options = next.copy(movingSec = 20)))
        advanceTimeBy(100)
        assertFalse(r.changeIntervals(7, 31, next, session))
        r.disconnect()
        advanceTimeBy(100)
        r.connect()
        advanceTimeBy(100)
        p.packet(strideInfo(111))
        advanceTimeBy(100)
        assertFalse(r.changeIntervals(7, 31, initial, session))
        assertEquals(listOf(Cmd.SetIntervals(2, 3600), Cmd.SetIntervals(1, 3600)), p.writes)
        assertTrue(p.mounts.isEmpty())
    }

    @Test fun detailedLogUsesTheReportedValueAndWaitsForConfirmation() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.debugLog = true
        r.connect()
        advanceTimeBy(50)
        p.packet(strideInfo())
        advanceTimeBy(100)
        assertTrue(p.writes.isEmpty())
        p.packet(strideInfo(111))
        advanceTimeBy(100)
        assertEquals(listOf(Cmd.SetDebug(true)), p.writes)
        assertEquals(true, r.deviceOptions.value?.debug)
        r.debugLog = true
        r.demoDebugLog = false
        advanceTimeBy(100)
        assertEquals(1, p.writes.size)
        p.result = Proto.ACK_BUSY
        r.debugLog = false
        advanceTimeBy(100)
        assertEquals(true, r.deviceOptions.value?.debug)
        p.result = Proto.ACK_OK
        r.debugLog = false
        advanceTimeBy(100)
        assertEquals(false, r.deviceOptions.value?.debug)
        assertEquals(3, p.writes.size)
        r.disconnect()
        advanceTimeBy(100)
        r.connect()
        advanceTimeBy(100)
        p.packet(strideInfo(111))
        advanceTimeBy(100)
        assertEquals(3, p.writes.size)
    }

    @Test fun secondLogToggleDuringWriteIsNotLost() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.connect()
        advanceTimeBy(50)
        p.packet(strideInfo(111))
        advanceTimeBy(100)
        r.debugLog = true
        advanceTimeBy(2)
        r.debugLog = false
        advanceTimeBy(100)
        assertEquals(listOf(Cmd.SetDebug(true), Cmd.SetDebug(false)), p.writes)
        assertEquals(false, r.deviceOptions.value?.debug)
    }

    @Test fun lostDebugAckDoesNotInventTheDeviceModeOrRetryOnTheSameLink() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.connect()
        advanceTimeBy(50)
        p.packet(strideInfo(111))
        advanceTimeBy(100)
        p.result = null
        r.debugLog = true
        advanceTimeBy(5_000)
        assertEquals(false, r.deviceOptions.value?.debug)
        r.debugLog = true
        advanceTimeBy(100)
        assertEquals(listOf(Cmd.SetDebug(true)), p.writes)
        r.disconnect()
        advanceTimeBy(100)
        assertNull(r.deviceOptions.value)
        p.result = Proto.ACK_OK
        r.connect()
        advanceTimeBy(100)
        p.packet(strideInfo(111))
        advanceTimeBy(100)
        assertEquals(true, r.deviceOptions.value?.debug)
        assertEquals(2, p.writes.size)
    }
}
