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
        suspend fun info(patch: Int, stride: Int? = null, options: DeviceOptions? = null,
                         capable: Boolean = options != null) {
            val info = InfoMsg(0, 1, patch, 1, 20, 7600, 7500,
                if (capable) Proto.INFO_DEVICE_OPTIONS else 0, 1793000000, emptyList(), options = options,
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

    @Test fun aFreshInstallLearnsStrideWithoutOverwritingDeviceCalibration() = runTest {
        val peer = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, peer, emptyList())
        r.connect()
        advanceTimeBy(300)
        peer.info(52)
        advanceTimeBy(100)
        peer.info(52, 109)
        advanceTimeBy(100)
        assertTrue(peer.sent.none { it is Cmd.PdrSettings })
        assertEquals(109, r.pdrSettings.value.strideCm)
        peer.info(52, 0)
        advanceTimeBy(100)
        assertEquals(109, r.pdrSettings.value.strideCm)
        r.disconnect()
        advanceTimeBy(100)
        r.connect()
        advanceTimeBy(200)
        peer.info(52, 94)
        advanceTimeBy(100)
        assertEquals(94, r.pdrSettings.value.strideCm)
        assertTrue(peer.sent.none { it is Cmd.PdrSettings })
    }

    @Test fun userCalibrationDuringHandshakeSurvivesOlderInfoAndReconnect() = runTest {
        val peer = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, peer, emptyList())
        val explicit = Cmd.PdrSettings(98, -250, true)
        for (patch in listOf(52, 13, 14)) {
            peer.sent.clear()
            r.connect()
            advanceTimeBy(100)
            if (patch != 14) r.setPdrSettings(98, -250, true)
            advanceTimeBy(100)
            assertTrue(peer.sent.none { it is Cmd.PdrSettings })
            peer.info(patch, if (patch == 52) 109 else null)
            advanceTimeBy(100)
            peer.info(patch)
            advanceTimeBy(100)
            assertEquals(explicit, r.pdrSettings.value)
            assertEquals(if (patch >= 14) listOf(explicit) else emptyList(), peer.sent.filterIsInstance<Cmd.PdrSettings>())
            r.disconnect()
            advanceTimeBy(100)
        }
    }

    @Test fun loggingChangesOnlyByExplicitSelectionAndAfterInfo() = runTest {
        val peer = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, peer, emptyList())
        r.connect()
        advanceTimeBy(200)
        peer.info(52, 109)
        advanceTimeBy(200)
        assertTrue(peer.sent.none { it is Cmd.SetDebug })
        r.debugLog = false
        advanceTimeBy(200)
        assertEquals(listOf(Cmd.SetDebug(false)), peer.sent.filterIsInstance<Cmd.SetDebug>())
        r.disconnect()
        advanceTimeBy(50)
        peer.sent.clear()
        r.connect()
        advanceTimeBy(100)
        r.debugLog = true
        advanceTimeBy(100)
        assertTrue(peer.sent.none { it is Cmd.SetDebug })
        repeat(2) {
            peer.info(52)
            advanceTimeBy(100)
        }
        assertEquals(listOf(Cmd.SetDebug(true)), peer.sent.filterIsInstance<Cmd.SetDebug>())
    }

    @Test fun asksOnceForExtendedInfoAfterZonesWithoutSendingLocationTwice() = runTest {
        val peer = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, peer, emptyList(),
            elapsedMs = { testScheduler.currentTime })
        var reads = 0
        r.phonePosition = { reads++; PhoneLocation.Fix(60.0, 30.0, 20, 1_000, 1) }
        for (patch in listOf(52, 16, 15, 25)) {
            peer.sent.clear()
            reads = 0
            r.connect()
            advanceTimeBy(300)
            peer.info(patch)
            advanceTimeBy(200)
            val index = peer.sent.indexOfFirst { it is Cmd.Blacklist }
            assertTrue(index >= 0)
            assertEquals(1, peer.sent.count { it == Cmd.GetInfo })
            if (patch >= 16) {
                val ack = AckMsg(Proto.CMD_BLACKLIST_V2, if (patch == 16) Proto.ACK_BUSY else Proto.ACK_OK)
                repeat(2) { peer.incoming.emit(Packet(Channel.EVENT, Codec.encode(ack))) }
                advanceTimeBy(100)
            }
            assertEquals(if (patch >= 16) 1 else 0, peer.sent.drop(index).count { it == Cmd.GetInfo })
            if (patch >= 16) {
                peer.info(patch, if (patch == 25) null else 97)
                advanceTimeBy(200)
                assertEquals(2, peer.sent.count { it == Cmd.GetInfo })
            }
            assertEquals(1, reads)
            if (patch >= 25) {
                advanceTimeBy(5_000)
                peer.info(patch, 102)
                advanceTimeBy(100)
                assertEquals(2, reads)
                assertEquals(102, r.pdrSettings.value.strideCm)
            }
            r.disconnect()
            advanceTimeBy(100)
        }
    }

    @Test fun optionsUseAnExistingRequestAndNeverLeakToAnotherConnection() = runTest {
        val peer = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, peer, emptyList(),
            elapsedMs = { testScheduler.currentTime })
        var reads = 0
        r.phonePosition = { reads++; PhoneLocation.Fix(60.0, 30.0, 20, 1_000, 1) }
        val actual = DeviceOptions(13, 144, -120, inverted = true, debug = false)
        r.connect()
        advanceTimeBy(300)
        peer.info(62, capable = true)
        advanceTimeBy(200)
        assertNull(r.deviceOptions.value)
        val ack = AckMsg(Proto.CMD_BLACKLIST_V2, Proto.ACK_OK)
        repeat(2) { peer.incoming.emit(Packet(Channel.EVENT, Codec.encode(ack))) }
        advanceTimeBy(100)
        assertEquals(1, peer.sent.count { it == Cmd.GetInfo })
        assertEquals(1, peer.sent.count { it == Cmd.ReadOptions })
        peer.info(62, 109, actual)
        advanceTimeBy(100)
        assertEquals(1, reads)
        assertEquals(actual, r.deviceOptions.value)
        assertEquals(Cmd.PdrSettings(109, -120, true), r.pdrSettings.value)
        peer.info(62, 110, capable = true)
        advanceTimeBy(100)
        assertEquals(actual, r.deviceOptions.value)
        assertEquals(Cmd.PdrSettings(110, -120, true), r.pdrSettings.value)
        r.refreshInfo()
        advanceTimeBy(100)
        assertEquals(2, peer.sent.count { it == Cmd.ReadOptions })
        val changed = actual.copy(movingSec = 20, debug = true)
        peer.info(62, 110, changed)
        advanceTimeBy(100)
        assertEquals(changed, r.deviceOptions.value)
        assertTrue(peer.sent.none { it is Cmd.PdrSettings || it is Cmd.SetDebug })
        r.disconnect()
        advanceTimeBy(100)
        assertNull(r.deviceOptions.value)
        peer.sent.clear()
        r.connect()
        advanceTimeBy(300)
        peer.info(62, 104)
        advanceTimeBy(100)
        r.refreshInfo()
        advanceTimeBy(100)
        assertTrue(peer.sent.none { it == Cmd.ReadOptions })
        assertEquals(Cmd.PdrSettings(104, 0, false), r.pdrSettings.value)
    }

    @Test fun explicitPhoneCalibrationStillReadsOtherDeviceOptions() = runTest {
        val peer = Peer()
        val r = ProtocolDeviceRepository(backgroundScope, peer, emptyList())
        r.setPdrSettings(102, 80, true)
        r.connect()
        advanceTimeBy(300)
        peer.info(62, capable = true)
        advanceTimeBy(200)
        val ack = AckMsg(Proto.CMD_BLACKLIST_V2, Proto.ACK_BUSY)
        peer.incoming.emit(Packet(Channel.EVENT, Codec.encode(ack)))
        advanceTimeBy(100)
        assertEquals(1, peer.sent.count { it == Cmd.ReadOptions })
        val actual = DeviceOptions(5, 120, 0, false, false)
        peer.info(62, 98, actual)
        advanceTimeBy(100)
        assertEquals(actual, r.deviceOptions.value)
        assertEquals(Cmd.PdrSettings(102, 80, true), r.pdrSettings.value)
    }
}
