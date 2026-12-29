package com.vabugeode.app.data

import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.transport.Transport
import com.vabugeode.app.transport.VIRTUAL_ID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneEvidenceVisibilityTest {
    private class Rig(private val scope: TestScope, patch: Int, virtual: Boolean) {
        val device = HikeLifecycleTest.Gadget().apply { this.patch = patch }
        private val transport = object : Transport by device {
            override val key = if (virtual) VIRTUAL_ID else "test-radio"
            override suspend fun send(data: ByteArray): Boolean {
                if (Codec.decodeCmd(data) == Cmd.Find) delay(10_000)
                return device.send(data)
            }
        }
        val repo = ProtocolDeviceRepository(scope.backgroundScope, transport, emptyList(),
            elapsedMs = { scope.testScheduler.currentTime })
        var reads = 0
        var position = PhoneLocation.Fix(60.0, 30.0, 20, 1_000, 1)
        val evidence get() = device.commands.filter { it is Cmd.PhoneEvidence || it is Cmd.PhonePos }

        init {
            repo.phonePosition = { reads++; position }
            scope.runCurrent()
            repo.connect()
            scope.runCurrent()
        }

        fun reset() {
            device.commands.clear()
            reads = 0
        }

        suspend fun nextHike() {
            device.life = device.life.copy(hike = device.life.hike + 1, revision = device.life.revision + 1)
            device.snapshot()
            scope.runCurrent()
        }
    }

    private fun TestScope.rig(patch: Int = 25, virtual: Boolean = false) = Rig(this, patch, virtual)

    @Test fun changingHikeRequestsOnePhonePositionAndOnePacketForEitherFirmware() = runTest {
        for (patch in listOf(21, 25, 52)) {
            val r = rig(patch)
            r.reset()
            r.nextHike()
            assertEquals(1, r.reads)
            assertEquals(1, r.evidence.size)
            assertEquals(patch >= 25, r.evidence.single() is Cmd.PhoneEvidence)
        }
    }

    @Test fun emulatorDoesNotConsultTheRealPhonePositionOnConnectionHikeOrRefresh() = runTest {
        val r = rig(virtual = true)
        r.nextHike()
        r.repo.refreshInfo()
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()
        assertTrue(r.device.commands.contains(Cmd.GetInfo))
        assertEquals(0, r.reads)
        assertTrue(r.evidence.isEmpty())
    }

    @Test fun repeatedInfoInTheBackgroundDoesNotConsultOrTransmitThePhonePosition() = runTest {
        val r = rig()
        r.reset()
        r.repo.foreground = false
        advanceTimeBy(30_000)
        r.repo.setLive(false)
        advanceTimeBy(75_000)
        runCurrent()
        assertTrue(r.device.commands.contains(Cmd.GetInfo))
        assertEquals(0, r.reads)
        assertTrue(r.evidence.isEmpty())
        r.repo.foreground = true
        r.repo.setLive(true)
        runCurrent()
        assertEquals(1, r.reads)
        assertEquals(1, r.evidence.size)
    }

    @Test fun shortBackgroundHikeChangeUsesANewFixWhenTheAppReturns() = runTest {
        for (patch in listOf(21, 25)) {
            val r = rig(patch)
            r.reset()
            r.repo.foreground = false
            r.nextHike()
            assertEquals(0, r.reads)
            assertTrue(r.evidence.isEmpty())
            r.position = r.position.copy(lat = 51.5, lon = 0.1)
            r.repo.foreground = true
            r.repo.setLive(true)
            runCurrent()
            assertEquals(1, r.reads)
            val sent = r.evidence.single()
            assertEquals(51.5, if (sent is Cmd.PhoneEvidence) sent.lat else (sent as Cmd.PhonePos).lat, 0.00001)
        }
    }

    @Test fun oldFirmwareDoesNotReceiveAStaleLegacyFixThatExpiredBehindAnotherWrite() = runTest {
        val r = rig(21)
        r.reset()
        r.position = r.position.copy(ageMs = 25_000)
        r.repo.findDevice()
        runCurrent()
        r.nextHike()
        assertEquals(1, r.reads)
        advanceTimeBy(11_000)
        runCurrent()
        assertTrue(r.evidence.isEmpty())
    }

    @Test fun backgroundingDropsAlreadyQueuedFixesForBothCommandFormats() = runTest {
        for (patch in listOf(21, 25)) {
            val r = rig(patch)
            r.reset()
            r.repo.findDevice()
            runCurrent()
            r.nextHike()
            assertTrue(r.reads > 0)
            r.repo.foreground = false
            advanceTimeBy(11_000)
            runCurrent()
            assertTrue(r.evidence.isEmpty())
        }
    }

    @Test fun queuedEvidenceCannotOutliveItsPermission() = runTest {
        for (patch in listOf(21, 25)) {
            val r = rig(patch)
            var granted = true
            r.repo.phonePositionAllowed = { granted }
            r.reset()
            r.repo.findDevice()
            runCurrent()
            r.nextHike()
            assertTrue(r.reads > 0)
            granted = false
            advanceTimeBy(11_000)
            runCurrent()
            assertTrue(r.evidence.isEmpty())
        }
    }

    @Test fun aQuickReturnBeforeTheQueueDrainsNeverSendsCoordinatesFromThePreviousVisit() = runTest {
        for (patch in listOf(21, 25)) {
            val r = rig(patch)
            r.reset()
            r.repo.findDevice()
            runCurrent()
            r.nextHike()
            r.repo.foreground = false
            r.position = r.position.copy(lat = 51.5, lon = 0.1)
            r.repo.foreground = true
            r.repo.setLive(true)
            advanceTimeBy(11_000)
            runCurrent()
            assertTrue(r.evidence.isNotEmpty())
            for (sent in r.evidence) {
                assertEquals(51.5, if (sent is Cmd.PhoneEvidence) sent.lat else (sent as Cmd.PhonePos).lat, 0.00001)
            }
        }
    }

    @Test fun currentVersionIncludesQueueTimeWhenTheFixIsStillFresh() = runTest {
        val r = rig()
        r.reset()
        r.repo.findDevice()
        runCurrent()
        r.device.snapshot()
        runCurrent()
        advanceTimeBy(10_001)
        runCurrent()
        assertEquals(11_000L, (r.evidence.first() as Cmd.PhoneEvidence).ageMs)
    }
}
