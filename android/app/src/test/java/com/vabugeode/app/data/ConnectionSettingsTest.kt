package com.vabugeode.app.data

import com.vabugeode.app.model.*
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
class ConnectionSettingsTest {
    private class Peer : Transport {
        override val key = "pairing"
        override val deviceName = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 100)
        val sent = mutableListOf<Cmd>()
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray): Boolean {
            sent += Codec.decodeCmd(data)
            return true
        }
        suspend fun info(patch: Int, stride: Int? = null) {
            val info = InfoMsg(0, 1, patch, 1, 20, 7600, 7500, 0, 1793000000, emptyList(),
                tempOffset100 = stride?.let { -350 }, strideCm = stride)
            incoming.emit(Packet(Channel.EVENT, Codec.encode(info)))
        }
    }

    @Test fun zonesUseOnlyTheVersionOfThisConnection() = runTest {
        val peer = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, peer, listOf(BlacklistPoint(60.0, 30.0, 1000, "test")))
        for (patch in listOf(52, 15, 16)) {
            peer.sent.clear()
            r.connect()
            advanceTimeBy(500)
            r.setBlacklistRadius(0, 1000)
            advanceTimeBy(100)
            assertTrue(peer.sent.contains(Cmd.GetInfo))
            assertTrue(peer.sent.none { it is Cmd.Blacklist })
            peer.info(patch)
            advanceTimeBy(500)
            peer.info(patch)
            advanceTimeBy(100)
            val zones = peer.sent.filterIsInstance<Cmd.Blacklist>().single()
            assertEquals(patch >= 16, zones.explicitRadius)
            assertEquals(1000, zones.points.single().radiusM)
            r.setBlacklistRadius(0, 700)
            advanceTimeBy(100)
            assertEquals(700, peer.sent.filterIsInstance<Cmd.Blacklist>().last().points.single().radiusM)
            r.disconnect()
            advanceTimeBy(100)
        }
    }

    @Test fun onePhoneFixAfterIdentificationEvenAcrossFirmwareChanges() = runTest {
        val peer = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, peer, emptyList())
        var reads = 0
        r.phonePosition = { reads++; PhoneLocation.Fix(60.0, 30.0, 20, 1_000, 1) }
        for (patch in listOf(25, 24, 52)) {
            peer.sent.clear()
            reads = 0
            r.connect()
            advanceTimeBy(500)
            assertEquals(0, reads)
            peer.info(patch)
            advanceTimeBy(500)
            assertEquals(1, reads)
            val sent = peer.sent.filter { it is Cmd.PhoneEvidence || it is Cmd.PhonePos }.single()
            assertEquals(patch >= 25, sent is Cmd.PhoneEvidence)
            r.disconnect()
            advanceTimeBy(50)
        }
    }
}
