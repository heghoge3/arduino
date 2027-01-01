package com.vabugeode.app.data

import com.vabugeode.app.model.BlacklistPoint
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExchangePrivacyTest {
    private class Peer : Transport {
        override val deviceName = "phone"
        override val key = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 50)
        val sent = mutableListOf<Cmd>()
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray): Boolean {
            val cmd = Codec.decodeCmd(data)
            sent += cmd
            if (cmd is Cmd.SetStart) packet(AckMsg(Proto.CMD_SET_START, Proto.ACK_OK))
            return true
        }
        suspend fun packet(m: DeviceMsg) = incoming.emit(Packet(Channel.EVENT, Codec.encode(m)))
    }

    @Test fun locationCommandsReachTheDeviceButTheirCoordinatesStayOutOfTheLog() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, listOf(BlacklistPoint(60.125, 30.625, 1000, "test")))
        r.phonePosition = { PhoneLocation.Fix(60.125, 30.625, 5, 800, 1) }
        r.connect()
        advanceTimeBy(100)
        p.packet(InfoMsg(0, 1, 62, 1, 5, 8000, 7000, 0, 1793000000, emptyList(),
            tempOffset100 = 0, strideCm = 100))
        advanceTimeBy(100)
        assertTrue(r.setStart(60.125, 30.625))
        r.anchorFromPhone(60.125, 30.625, 5)
        advanceTimeBy(100)
        val sensitive = p.sent.filter { it is Cmd.SetStart || it is Cmd.PhonePos || it is Cmd.PhoneEvidence || it is Cmd.Blacklist }
        assertEquals(4, sensitive.size)
        val log = r.log.value.filter { it.outgoing }
        assertEquals(4, log.count { it.hex == "Координаты скрыты" })
        assertTrue(log.any { it.hex == Codec.encode(Cmd.GetInfo).toHex() })
        sensitive.forEach { cmd -> assertFalse(log.any { it.hex == Codec.encode(cmd).toHex() }) }
    }

    @Test fun statusRedactsOnlyTheCoordinatePairAndUnknownPayloadsAreNeverDumped() = runTest {
        val p = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, p, emptyList())
        r.connect()
        advanceTimeBy(100)
        val vector = java.io.File("../../docs/protocol_vectors.json").readLines().first { it.contains("\"status\"") }
            .split('"')[3].chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val status = (Codec.decodeMsg(vector) as StatusMsg).copy(lat = 60.125, lon = 30.625, seq = 10)
        val bytes = Codec.encode(status)
        p.incoming.emit(Packet(Channel.STATUS, bytes.copyOf()))
        advanceTimeBy(100)
        val entry = r.log.value.last { !it.outgoing }
        assertEquals(bytes.size, entry.size)
        assertEquals(bytes.toHex().split(" ").mapIndexed { i, b -> if (i in 12..19) "**" else b }.joinToString(" "), entry.hex)
        val damaged = bytes.copyOf(20)
        p.incoming.emit(Packet(Channel.STATUS, damaged))
        advanceTimeBy(100)
        val failure = r.log.value.last { it.error }
        assertEquals(damaged.size, failure.size)
        assertEquals("Содержимое скрыто", failure.hex)
    }
}
