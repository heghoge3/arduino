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
            if (cmd !is Cmd.TemperatureOffset && cmd !is Cmd.SetStart) return true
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
}
