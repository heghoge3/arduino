package com.vabugeode.app.data

import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.plus
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class StatusFreshnessTest {
    private class Gadget(override val key: String = "freshness") : Transport {
        override val deviceName = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 10)
        val sent = mutableListOf<Cmd>()
        var gate: CompletableDeferred<Unit>? = null
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray): Boolean {
            gate?.await()
            sent += Codec.decodeCmd(data)
            return true
        }
        override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
            gate?.await()
            return super<Transport>.sendOnce(data, allowed, submitted)
        }
        private var nextSequence = 0
        suspend fun packet(name: String, receivedAtMs: Long? = null, sequence: Int? = null, utc: Long? = null) {
            val json = File("../../docs/protocol_vectors.json").readText()
            val hex = Regex("\"$name\": \"([0-9a-f]+)\"").find(json)!!.groupValues[1]
            val raw = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            if (name.startsWith("status")) {
                val status = Codec.decodeMsg(raw) as StatusMsg
                val sample = status.copy(seq = sequence ?: (nextSequence++ and 0xffff), timeUtc = utc ?: status.timeUtc)
                incoming.emit(Packet(Channel.STATUS, Codec.encode(sample), receivedAtMs))
            } else incoming.emit(Packet(Channel.EVENT, raw, receivedAtMs))
        }
        fun controls() = sent.filter { it is Cmd.Record || it is Cmd.Mark || it == Cmd.Clap }
    }

    /** Count resumed coroutine segments, not Android device wakeups. */
    private class Resumes : ThreadContextElement<Unit>, AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Resumes>
        var count = 0
        override fun updateThreadContext(context: CoroutineContext) { count++ }
        override fun restoreThreadContext(context: CoroutineContext, oldState: Unit) = Unit
    }

    @Test fun noRepositoryPollingDuringAnOfflineHourAndLiveTimersReturnOnce() = runTest {
        val resumes = Resumes()
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope + resumes, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repeat(2) {
            val before = resumes.count
            advanceTimeBy(3_600_000)
            runCurrent()
            assertEquals("idle resumes", 0, resumes.count - before)
            r.connect()
            runCurrent()
            g.packet("status")
            runCurrent()
            assertTrue(r.statusFresh.value)
            r.foreground = false // suppress recovery commands, keep the periodic session and INFO
            g.sent.clear()
            advanceTimeBy(30_001)
            runCurrent()
            assertFalse(r.statusFresh.value)
            assertEquals(1, g.sent.count { it is Cmd.Session })
            assertEquals(1, g.sent.count { it == Cmd.GetInfo })
            r.disconnect()
            runCurrent()
        }
    }

    @Test fun lateMapSnapshotCannotLeakIntoNextDeviceAndNewMarkStillAppears() = runTest {
        switchDuringPreview(replaceDevice = true)
    }

    @Test fun lateMapSnapshotCannotLeakIntoNextHikeOnSameDevice() = runTest {
        switchDuringPreview(replaceDevice = false)
    }

    private suspend fun TestScope.switchDuringPreview(replaceDevice: Boolean) {
        val deferred = ArrayDeque<Runnable>()
        val worker = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { deferred.addLast(block) }
        }
        val a = Gadget("A")
        val r = ProtocolDeviceRepository(backgroundScope, a, emptyList(), trackContext = worker)
        r.connect()
        runCurrent()
        a.packet("info")
        a.packet("point_spoof")
        advanceTimeBy(151)
        assertEquals(1, deferred.size)
        val current = if (replaceDevice) {
            val b = Gadget("B")
            r.use(b)
            r.connect()
            runCurrent()
            b
        } else {
            val next = InfoMsg(0, 1, 21, 1, 10, 100, 90, 0, 123L, emptyList())
            a.incoming.emit(Packet(Channel.EVENT, Codec.encode(next)))
            runCurrent()
            assertEquals(123_000L, r.hikeStartMs.value)
            a
        }
        current.packet("mark")
        runCurrent()
        deferred.removeFirst().run()
        runCurrent()
        advanceTimeBy(151)
        assertTrue(r.track.value.isEmpty())
        deferred.removeFirst().run()
        runCurrent()
        assertTrue(r.track.value.isEmpty())
        assertEquals(1, r.marks.value.size)
        assertTrue(deferred.isEmpty())
    }

    @Test fun largeTransferPublishesDeferredLastSampleEvenWhenPacketsStop() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        r.connect()
        runCurrent()
        g.packet("info")
        runCurrent()
        assertTrue(r.stats.value.syncing)
        val demo = com.vabugeode.app.demo.DemoDevice(backgroundScope, autoStart = false)
        demo.restart(historyMin = 20, live = false)
        val sample = demo.recorded().first.first()
        suspend fun emit(n: Int) {
            g.incoming.emit(Packet(Channel.EVENT, Codec.encode(sample.copy(timeUtc = sample.timeUtc + n))))
        }
        repeat(10_000) { emit(it) }
        advanceTimeBy(151)
        assertEquals(10_000, r.track.value.size)
        emit(10_000)
        g.packet("mark")
        advanceTimeBy(151)
        assertEquals(10_000, r.track.value.size)
        assertEquals(1, r.marks.value.size)
        advanceTimeBy(1_000)
        assertEquals(10_001, r.track.value.size)
    }

    @Test fun processingAnOldBleQueueDoesNotGiveItsReadingsAnotherFiveSeconds() = runTest {
        val g = Gadget()
        var now = 15_000L
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { now })
        runCurrent(); r.connect(); runCurrent()
        g.packet("info"); runCurrent()
        g.packet("status", receivedAtMs = 10_000); runCurrent()
        assertFalse(r.statusFresh.value)
        r.clap(); r.addMark(MarkType.FOUND, "в очереди"); runCurrent()
        assertTrue(g.controls().isEmpty())

        g.packet("status", receivedAtMs = 10_001); runCurrent()
        assertTrue(r.statusFresh.value)
        r.clap(); runCurrent()
        assertEquals(1, g.controls().size)
        now++ // The guard must work before the coroutine polling once per second wakes up.
        r.clap(); r.addMark(MarkType.FOUND, "устарело"); runCurrent()
        assertEquals(1, g.controls().size)
        advanceTimeBy(1_000); runCurrent()
        assertFalse(r.statusFresh.value)
        g.packet("status", receivedAtMs = now + 1); runCurrent()
        assertFalse(r.statusFresh.value)
        g.packet("status", receivedAtMs = now); runCurrent()
        assertTrue(r.statusFresh.value)
    }

    @Test fun connectionAndHistoryCannotMakeCachedStatusLive() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent(); r.connect(); runCurrent()
        assertFalse(r.statusFresh.value)
        g.packet("status"); runCurrent()
        assertTrue(r.statusFresh.value)
        r.disconnect(); runCurrent()
        assertFalse(r.statusFresh.value)
        assertNotNull(r.status.value) // readings remain available offline
        r.addMark(MarkType.FOUND, "offline"); r.clap(); r.setRecording(false); runCurrent()
        assertTrue(g.controls().isEmpty())
        r.connect(); runCurrent()
        g.packet("info"); g.packet("point_spoof"); runCurrent()
        assertFalse(r.statusFresh.value)
        r.setRecording(false); runCurrent()
        assertTrue(g.controls().isEmpty())
        g.packet("status"); runCurrent()
        r.setRecording(false); r.clap(); r.addMark(MarkType.FOUND, "live"); runCurrent()
        assertEquals(3, g.controls().size)
    }

    @Test fun invalidMarksCannotBeSentEvenBypassingTheDialog() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent(); r.connect(); runCurrent(); g.packet("status"); runCurrent()
        r.addMark(MarkType.TEXT, "без номера похода"); runCurrent()
        assertTrue(g.controls().isEmpty())
        g.packet("info"); runCurrent(); g.packet("status"); runCurrent()
        r.addMark(MarkType.TEXT, "я".repeat(29) + "!🌲")
        r.addMark(MarkType.TEXT, "🌲".take(1))
        val valid = "я".repeat(28) + "🌲"
        r.addMark(MarkType.TEXT, valid)
        runCurrent()
        assertEquals(listOf(Cmd.Mark(MarkType.TEXT.ordinal, valid)), g.controls())
    }

    @Test fun statusExpiresDespiteOtherPacketsAndBecomesFreshAgain() = runTest {
        val g = Gadget()
        var elapsed = 100L
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { elapsed })
        runCurrent(); r.connect(); runCurrent(); g.packet("status"); runCurrent()
        elapsed += ProtocolDeviceRepository.STATUS_FRESH_MS
        g.packet("info"); runCurrent()
        // Command guard uses the clock directly, even before the UI's next tick.
        r.clap(); runCurrent(); assertTrue(g.controls().isEmpty())
        advanceTimeBy(1000); runCurrent(); assertFalse(r.statusFresh.value)
        g.packet("status"); runCurrent(); assertTrue(r.statusFresh.value)
        r.clap(); runCurrent(); assertEquals(1, g.controls().size)
        r.use(Gadget("other")); runCurrent()
        assertFalse(r.statusFresh.value); assertNull(r.status.value)
    }

    @Test fun duplicatedAndOutOfOrderStatusCannotRefreshPositionOrUnlockControls() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent(); r.connect(); runCurrent()
        g.packet("info"); g.packet("status", sequence = 47, utc = 1100); runCurrent()
        assertTrue(r.statusFresh.value)
        advanceTimeBy(4_800)
        g.packet("status", sequence = 47, utc = 1100)
        g.packet("status", sequence = 46, utc = 1099)
        runCurrent()
        assertEquals(47, r.status.value?.statusSequence)
        assertEquals(1_100_000L, r.status.value?.timeUtcMs)
        advanceTimeBy(201)
        assertFalse(r.statusFresh.value)
        r.clap(); r.addMark(MarkType.FOUND, "старый сигнал"); runCurrent()
        assertTrue(g.controls().isEmpty())
        g.packet("status", sequence = 48, utc = 1000); runCurrent() // RTC correction
        assertTrue(r.statusFresh.value)
        assertEquals(1_000_000L, r.status.value?.timeUtcMs)
    }

    @Test fun packetSequenceWrapsButCannotRollBackOrCrossReconnect() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent(); r.connect(); runCurrent()
        g.packet("status", sequence = 65534)
        g.packet("status", sequence = 0)
        g.packet("status", sequence = 65535)
        runCurrent()
        assertEquals(0, r.status.value?.statusSequence)
        assertEquals(1L, r.stats.value.lostStatus.toLong())
        r.disconnect(); runCurrent(); r.connect(); runCurrent()
        g.packet("status", sequence = 65535); runCurrent()
        assertEquals(65535, r.status.value?.statusSequence)
        assertTrue(r.statusFresh.value)
    }

    @Test fun queuedActionDoesNotCrossReconnect() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent(); r.connect(); runCurrent(); g.packet("status"); runCurrent()
        val gate = CompletableDeferred<Unit>()
        g.gate = gate
        r.refreshInfo(); runCurrent() // hold sendLock with a harmless query
        r.clap(); runCurrent()
        r.disconnect(); runCurrent(); r.connect(); runCurrent()
        g.packet("status"); runCurrent()
        gate.complete(Unit); runCurrent()
        assertTrue(g.controls().isEmpty())
    }

    @Test fun staleSessionIsReassertedOnceAndOnlyStatusRestoresReadings() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        r.connect(); runCurrent()
        g.packet("status"); runCurrent()
        g.sent.clear()
        advanceTimeBy(4_999); runCurrent()
        assertTrue(g.sent.isEmpty())
        advanceTimeBy(1); runCurrent()
        repeat(5) { r.refreshLive() }
        runCurrent()
        assertFalse(r.statusFresh.value)
        assertTrue(g.sent.filterIsInstance<Cmd.Session>().single().live)
        assertEquals(1, g.sent.count { it == Cmd.GetInfo })
        g.packet("point_spoof"); runCurrent()
        assertFalse(r.statusFresh.value)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(2, g.sent.count { it == Cmd.GetInfo })
        g.packet("status"); runCurrent()
        assertTrue(r.statusFresh.value)
        r.refreshLive(); runCurrent()
        assertEquals(2, g.sent.count { it == Cmd.GetInfo })
    }

    @Test fun recoveryWaitsForFirstPacketAndDoesNotLeakIntoBackground() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        r.connect(); runCurrent()
        g.sent.clear()
        advanceTimeBy(4_999); runCurrent()
        assertTrue(g.sent.isEmpty())
        val gate = CompletableDeferred<Unit>()
        g.gate = gate
        r.refreshInfo(); runCurrent()
        advanceTimeBy(1); runCurrent()
        r.foreground = false
        gate.complete(Unit); runCurrent()
        advanceTimeBy(11_000); runCurrent()
        assertEquals(listOf(Cmd.GetInfo), g.sent)
        r.foreground = true
        r.refreshLive(); runCurrent()
        assertTrue(g.sent.filterIsInstance<Cmd.Session>().single().live)
        assertFalse(r.statusFresh.value)
    }

    @Test fun unknownPressureHistoryIsDistinctFromSteadyPressure() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList())
        runCurrent(); r.connect(); runCurrent()
        g.packet("info"); runCurrent()
        val sample = com.vabugeode.app.demo.DemoDevice(backgroundScope, autoStart = false)
            .apply { restart(historyMin = 0, live = false) }.statusMsg(0)
        listOf(null, 0.0, -3.4, null).forEachIndexed { index, trend ->
            val bytes = Codec.encode(sample.copy(seq = index, trend3h = trend))
            g.incoming.emit(Packet(Channel.STATUS, bytes))
            runCurrent()
            val actual = checkNotNull(r.status.value).env.pressureTrend3h
            if (trend == null) assertTrue(actual.isNaN()) else assertEquals(trend, actual, .001)
        }
    }

    @Test fun virtualBarometerWaitsThreeHoursAndEncodesUnknownAsNoData() = runTest {
        val device = com.vabugeode.app.demo.DemoDevice(backgroundScope, autoStart = false)
        for (minutes in listOf(0, 60, 179, 180, 240)) {
            device.restart(historyMin = minutes, live = false)
            val snapshot = Codec.decodeMsg(Codec.encode(device.statusMsg(minutes))) as StatusMsg
            if (minutes < 180) assertNull(snapshot.trend3h)
            else assertTrue(snapshot.trend3h?.isFinite() == true)
        }
    }

    @Test fun returningBeforeQueuedByeCancelsQuietAndDisconnect() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        r.connect(); runCurrent()
        val gate = CompletableDeferred<Unit>()
        g.gate = gate
        r.refreshInfo(); runCurrent()
        r.foreground = false
        r.setLive(false); r.bye(); runCurrent()
        r.foreground = true
        r.setLive(true)
        gate.complete(Unit)
        advanceTimeBy(500); runCurrent()
        assertFalse(g.sent.contains(Cmd.Bye))
        assertTrue(g.sent.filterIsInstance<Cmd.Session>().all { it.live })
        assertEquals(LinkState.CONNECTED, g.state.value)
    }

    @Test fun foregroundReturnAfterEnteringTransportCanStillPreventBye() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        r.connect(); runCurrent()
        r.foreground = false
        r.setLive(false); runCurrent()
        val gate = CompletableDeferred<Unit>()
        g.gate = gate
        r.bye(); runCurrent()
        r.foreground = true
        r.setLive(true)
        gate.complete(Unit)
        advanceTimeBy(500); runCurrent()
        assertFalse(g.sent.contains(Cmd.Bye))
        assertTrue(g.sent.filterIsInstance<Cmd.Session>().last().live)
        assertEquals(LinkState.CONNECTED, g.state.value)
    }

    @Test fun onlyAnUnsubmittedBusyByeIsRetriedWhileStillInBackground() = runTest {
        val g = Gadget()
        var attempts = 0
        val busy = object : Transport by g {
            override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
                if (Codec.decodeCmd(data) != Cmd.Bye) return g.sendOnce(data, allowed, submitted)
                attempts++
                if (attempts == 1) return false
                g.sendOnce(data, allowed, submitted)
                // Accepted, but GATT reported a failure later. Never repeat such a write.
                return false
            }
        }
        val r = ProtocolDeviceRepository(backgroundScope, busy, emptyList(), elapsedMs = { testScheduler.currentTime })
        r.connect(); runCurrent()
        r.foreground = false
        r.setLive(false); r.bye(); runCurrent()
        advanceTimeBy(149)
        assertEquals(1, attempts)
        advanceTimeBy(302)
        assertEquals(2, attempts)
        assertEquals(1, g.sent.count { it == Cmd.Bye })
        assertEquals(LinkState.DISCONNECTED, g.state.value)
    }

    @Test fun returnDuringByeGracePeriodDoesNotCloseLiveGatt() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        r.connect(); runCurrent()
        r.foreground = false
        r.setLive(false); r.bye(); runCurrent()
        assertTrue(g.sent.contains(Cmd.Bye))
        advanceTimeBy(100)
        r.foreground = true
        r.setLive(true)
        advanceTimeBy(500)
        assertEquals(LinkState.CONNECTED, g.state.value)
    }

    @Test fun expiredBarsCannotReturnOnWakeOrOnTheNextConnection() = runTest {
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), elapsedMs = { testScheduler.currentTime })
        runCurrent(); r.connect(); runCurrent()
        val status = com.vabugeode.app.demo.DemoDevice(backgroundScope, autoStart = false)
            .apply { restart(historyMin = 0, live = false) }.statusMsg(0)
        var seq = 0
        suspend fun refresh(on: Boolean = true): Int {
            val flags = if (on) status.flags or Proto.F_GPS_ON else status.flags and Proto.F_GPS_ON.inv()
            g.incoming.emit(Packet(Channel.STATUS, Codec.encode(status.copy(seq = seq++, flags = flags, hdop = null))))
            runCurrent()
            val gps = checkNotNull(r.status.value).gps
            assertTrue(gps.hdop.isNaN())
            return gps.satellites.size
        }
        suspend fun bars(size: Int = 1, stamp: Long = testScheduler.currentTime) {
            val list = SatsMsg(List(size) { SatMsg(0, it + 1, 41, true) })
            g.incoming.emit(Packet(Channel.EVENT, Codec.encode(list), stamp))
            runCurrent()
        }
        bars()
        assertEquals(1, refresh())
        advanceTimeBy(10_000)
        assertEquals(1, refresh())
        advanceTimeBy(1)
        assertEquals(0, refresh())
        bars(2, 0)
        assertEquals(0, refresh())
        bars()
        bars(2, testScheduler.currentTime - 100)
        assertEquals(1, refresh())
        assertEquals(0, refresh(false))
        bars(2, testScheduler.currentTime - 25)
        assertEquals(0, refresh())
        bars()
        assertEquals(1, refresh())
        g.disconnect(); runCurrent()
        g.connect(); runCurrent()
        assertEquals(0, refresh())
    }
}
