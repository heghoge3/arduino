package com.vabugeode.app.data

import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.BeaconMsg
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.DeviceMsg
import com.vabugeode.app.protocol.InfoMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.protocol.SyncDoneMsg
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.transport.GadgetScanner
import com.vabugeode.app.transport.NoTransport
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.transport.VirtualScanner
import com.vabugeode.app.transport.VirtualTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Подключение по маячку и восстановление связи с выбранным гаджетом. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkManagerTest {

    private class MemPrefs(
        override var source: Source = Source.EMULATOR,
        override var gadgetId: String? = null,
        override var gadgetName: String? = null,
        override var firstConnectionPending: Boolean = false,
    ) : LinkPrefs

    private class FakeScanner : GadgetScanner {
        override val found = MutableStateFlow<Map<String, FoundGadget>>(emptyMap())
        override val scanning = MutableStateFlow(false)
        override val error = MutableStateFlow<String?>(null)
        var starts = 0
        override fun start() {
            if (!scanning.value) starts++
            scanning.value = true
        }
        override fun stop() { scanning.value = false }
        fun hear(id: String) {
            val b = BeaconMsg(1, 0, 0, 5.0, 80, 7, 1010.0, 0, 1, 0)
            found.value = found.value + (id to FoundGadget(id, "vabuGEOde", -60, b, System.currentTimeMillis()))
        }
    }

    /** Гаджет, который только считает попытки подключения */
    private class FakeTransport(override val deviceName: String) : Transport {
        override val key = deviceName
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>()
        var connects = 0
        var hikeStart: Long? = null
        val trackRequests = mutableListOf<Long>()
        override fun connect() { connects++; state.value = LinkState.CONNECTING }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        suspend fun emit(msg: DeviceMsg) = incoming.emit(Packet(com.vabugeode.app.transport.Channel.EVENT, Codec.encode(msg)))

        override suspend fun send(data: ByteArray): Boolean {
            val hike = hikeStart ?: return false
            when (val command = Codec.decodeCmd(data)) {
                Cmd.GetInfo -> emit(InfoMsg(0, 1, 17, 1, 100, 100, 80, 0, hike, emptyList()))
                is Cmd.SyncTrack -> trackRequests += command.sinceUtc
                else -> Unit
            }
            return true
        }
    }

    private class Rig(scope: TestScope, prefs: MemPrefs) {
        val dev = DemoDevice(scope.backgroundScope)
        val virtual = VirtualTransport(scope.backgroundScope, dev)
        val repo = ProtocolDeviceRepository(scope.backgroundScope, virtual, emptyList(), elapsedMs = { scope.testScheduler.currentTime })
        val ble = FakeScanner()
        val transports = mutableMapOf<String, FakeTransport>()
        val watchSelections = mutableListOf<Pair<Source, String?>>()
        val link = LinkManager(
            scope.backgroundScope, repo, prefs,
            VirtualScanner(scope.backgroundScope, dev) { repo.currentTransport === virtual && repo.link.value != LinkState.DISCONNECTED },
            virtual, { ble }, { id, name -> FakeTransport(name).also { transports[id] = it } },
            selectionChanged = { watchSelections += prefs.source to prefs.gadgetId },
        )
    }

    @Test
    fun existingBondConnectsOnceWithoutBeaconAndStillNeedsFreshStatus() = runTest {
        val prefs = MemPrefs(Source.GADGET)
        val rig = Rig(this, prefs)
        val known = com.vabugeode.app.transport.PairedPolimer("AA:BB:CC:DD:EE:01", "vabuGEOde")
        rig.link.setForeground(true)
        rig.link.choosePaired(known)
        rig.link.choosePaired(known.copy(address = "AA:BB:CC:DD:EE:02"))
        runCurrent()
        assertEquals(known.address, prefs.gadgetId)
        assertEquals(1, rig.transports.size)
        val target = rig.transports.getValue(known.address)
        assertEquals(1, target.connects)
        assertEquals(null, rig.link.lastBeacon.value)
        assertTrue(rig.link.firstConnectionPending.value)
        target.state.value = LinkState.CONNECTED
        runCurrent()
        assertTrue(rig.link.firstConnectionPending.value)
        target.emit(rig.dev.statusMsg(1))
        advanceTimeBy(100)
        assertFalse(rig.link.firstConnectionPending.value)
    }

    @Test
    fun manualConnectionRestoresForegroundAndCancelsQuietTimeout() = runTest {
        val rig = Rig(this, MemPrefs(Source.GADGET, "A", "tracker"))
        rig.link.setForeground(false)
        advanceTimeBy(31_000)
        rig.link.connectNow()
        runCurrent()
        assertTrue(rig.repo.foreground)
        assertEquals(1, rig.transports.getValue("A").connects)
        assertTrue(rig.ble.scanning.value)
    }

    @Test
    fun localArchiveStopsDiscoveryIncludingResumeFromFilePicker() = runTest {
        val r = Rig(this, MemPrefs(Source.GADGET))
        r.link.setForeground(true)
        assertTrue(r.ble.scanning.value)
        r.link.setLocalArchive(true)
        assertFalse(r.ble.scanning.value)
        r.link.setForeground(false)
        r.link.setForeground(true)
        r.link.restartScan()
        advanceTimeBy(10000)
        assertFalse(r.ble.scanning.value)
        assertTrue(r.transports.isEmpty())
        r.link.setLocalArchive(false)
        assertTrue(r.ble.scanning.value)
        assertEquals(Source.GADGET, r.link.source.value)
    }

    @Test
    fun emulatorConnectsByBeacon() = runTest {
        val r = Rig(this, MemPrefs())
        advanceTimeBy(1000)
        assertEquals("без экрана не подключаемся", LinkState.DISCONNECTED, r.repo.link.value)
        r.link.setForeground(true)
        advanceTimeBy(5000)
        assertEquals(LinkState.CONNECTED, r.repo.link.value)
        assertEquals(VIRTUAL_ID, r.link.lastBeacon.value?.id)
        assertTrue("до явного старта не должно быть трека", r.repo.track.value.isEmpty())
        assertEquals(0,r.repo.lifecycle.value?.phase)
    }

    @Test
    fun emulatorReconnectsWhenPoweredBackOn() = runTest {
        val r = Rig(this, MemPrefs())
        r.link.setForeground(true)
        advanceTimeBy(5000)
        r.dev.losePower()
        advanceTimeBy(10_000)
        assertEquals(LinkState.DISCONNECTED, r.repo.link.value)
        r.dev.reboot()
        advanceTimeBy(5000)
        assertEquals(LinkState.CONNECTED, r.repo.link.value)
    }

    @Test
    fun backgroundGoesQuietThenBye() = runTest {
        val r = Rig(this, MemPrefs())
        r.link.setForeground(true)
        advanceTimeBy(5000)
        assertEquals(LinkState.CONNECTED, r.repo.link.value)
        r.link.setForeground(false)
        advanceTimeBy(LinkManager.QUIET_AFTER_MS + 2000)
        // Тихий сеанс: STATUS больше не идут
        val seq = r.repo.stats.value.lastSeq
        advanceTimeBy(10_000)
        assertEquals("в тихом сеансе STATUS не должен идти", seq, r.repo.stats.value.lastSeq)
        assertEquals(LinkState.CONNECTED, r.repo.link.value)
        // Через 2 мин — BYE и отключение; маячки не слушаем — само не переподключается
        advanceTimeBy(LinkManager.BYE_AFTER_MS)
        assertEquals(LinkState.DISCONNECTED, r.repo.link.value)
        // Вернулись — снова подключились и живой сеанс
        r.link.setForeground(true)
        advanceTimeBy(8000)
        assertEquals(LinkState.CONNECTED, r.repo.link.value)
        val s1 = r.repo.stats.value.lastSeq
        advanceTimeBy(3000)
        assertTrue("живой сеанс не возобновился", (r.repo.stats.value.lastSeq ?: 0) > (s1 ?: 0))
    }

    @Test
    fun backgroundKeepsLegacyHistoryUntilFollowUpCompletes() = runTest {
        val id = "AA:BB:CC:DD:EE:01"
        val rig = Rig(this, MemPrefs(Source.GADGET, id, "vabuGEOde"))
        val gadget = rig.transports.getValue(id)
        val demo = DemoDevice(backgroundScope, autoStart = false)
        demo.restart(historyMin = 20, live = false)
        val point = demo.recorded().first.first()
        gadget.hikeStart = point.timeUtc

        rig.link.setForeground(true)
        advanceTimeBy(100)
        gadget.state.value = LinkState.CONNECTED
        advanceTimeBy(100)
        assertEquals(listOf(0L), gadget.trackRequests)
        assertTrue(rig.repo.stats.value.syncing)

        rig.link.setForeground(false)
        repeat(7) { n ->
            gadget.emit(point.copy(timeUtc = point.timeUtc + n * 60L))
            advanceTimeBy(20_000)
        }
        assertEquals(LinkState.CONNECTED, rig.repo.link.value)
        assertTrue(rig.repo.stats.value.syncing)

        gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, 7))
        gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_MARKS, 0))
        advanceTimeBy(500)
        val last = point.timeUtc + 360
        assertEquals(listOf(0L, last), gadget.trackRequests)
        assertEquals(LinkState.CONNECTED, rig.repo.link.value)

        gadget.emit(point.copy(timeUtc = last))
        gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, 1))
        gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_MARKS, 0))
        advanceTimeBy(500)
        assertEquals(LinkState.DISCONNECTED, rig.repo.link.value)
        assertEquals(7, rig.repo.track.value.size)
    }

    @Test
    fun gadgetSelectedAndAutoConnectOnBeacon() = runTest {
        val prefs = MemPrefs(Source.GADGET, "AA:BB:CC:DD:EE:01", "vabuGEOde")
        val r = Rig(this, prefs)
        advanceTimeBy(100)
        val t = r.transports["AA:BB:CC:DD:EE:01"]!!
        assertSame(t, r.repo.currentTransport)
        r.link.setForeground(true)
        assertTrue(r.ble.scanning.value)
        // Чужой гаджет в эфире — не трогаем
        r.ble.hear("11:22:33:44:55:66")
        advanceTimeBy(100)
        assertEquals(1, t.connects) // setForeground уже попробовал один раз
        t.state.value = LinkState.DISCONNECTED
        r.ble.hear("AA:BB:CC:DD:EE:01")
        advanceTimeBy(100)
        assertEquals("маячок своего гаджета → подключение", 2, t.connects)
        // Свернули приложение — поиск остановлен
        r.link.setForeground(false)
        assertTrue(!r.ble.scanning.value)
    }

    @Test
    fun firstConnectionWaitsForLiveReadings() = runTest {
        val prefs = MemPrefs(Source.GADGET, "AA:BB:CC:DD:EE:02", "vabuGEOde", firstConnectionPending = true)
        val r = Rig(this, prefs)
        assertTrue(r.link.firstConnectionPending.value)
        val transport = r.transports.getValue("AA:BB:CC:DD:EE:02")
        transport.state.value = LinkState.CONNECTED
        advanceTimeBy(100)
        assertTrue(r.link.firstConnectionPending.value)
        transport.emit(r.dev.statusMsg(1))
        advanceTimeBy(100)
        assertTrue(r.repo.statusFresh.value)
        assertTrue(!r.link.firstConnectionPending.value)
        assertTrue(!prefs.firstConnectionPending)
    }

    @Test
    fun chooseAndForget() = runTest {
        val prefs = MemPrefs(Source.GADGET)
        val r = Rig(this, prefs)
        advanceTimeBy(100)
        assertSame(NoTransport, r.repo.currentTransport)
        r.ble.hear("AA:BB:CC:DD:EE:02")
        r.link.choose(r.ble.found.value.getValue("AA:BB:CC:DD:EE:02"))
        assertEquals("AA:BB:CC:DD:EE:02", prefs.gadgetId)
        assertTrue(prefs.firstConnectionPending)
        assertEquals(1, r.transports.getValue("AA:BB:CC:DD:EE:02").connects)
        r.link.forget()
        assertSame(NoTransport, r.repo.currentTransport)
        assertEquals(null, prefs.gadgetId)
        assertTrue(!r.link.firstConnectionPending.value)
        // Обратно на эмулятор
        r.link.setSource(Source.EMULATOR)
        assertSame(r.virtual, r.repo.currentTransport)
        assertEquals(listOf(Source.GADGET to "AA:BB:CC:DD:EE:02", Source.GADGET to null,
            Source.EMULATOR to null), r.watchSelections)
    }

    @Test
    fun reconnectRetriesWithoutAnotherBeaconWhileInForeground() = runTest {
        val id = "AA:BB:CC:DD:EE:01"
        val r = Rig(this, MemPrefs(Source.GADGET, id, "ПОЛИМЕР"))
        val transport = r.transports.getValue(id)
        r.link.setForeground(true)
        advanceTimeBy(100)
        assertEquals(1, transport.connects)
        transport.disconnect()
        r.ble.stop()
        advanceTimeBy(LinkManager.RECONNECT_RETRY_MS)
        assertTrue(r.ble.scanning.value)
        assertEquals(2, transport.connects)

        r.link.setForeground(false)
        transport.disconnect()
        advanceTimeBy(2 * LinkManager.RECONNECT_RETRY_MS)
        assertEquals(2, transport.connects)
    }

    @Test fun lateStopAfterSecondStartKeepsLiveSessionBeyondByeDeadline() = runTest {
        val rig = Rig(this, MemPrefs())
        val windows = VisibleWindows(rig.link::setForeground)
        val previous = Any()
        val current = Any()
        windows.show(previous)
        advanceTimeBy(1_000)
        windows.show(current)
        windows.show(current) // RESUME for the same window
        windows.hide(previous)
        windows.hide(previous) // DESTROY after STOP
        for (seconds in listOf(43, 83)) {
            val before = rig.repo.stats.value.lastSeq ?: -1
            advanceTimeBy(seconds * 1_000L)
            assertTrue(rig.repo.appVisible.value)
            assertEquals(LinkState.CONNECTED, rig.repo.link.value)
            assertTrue(rig.repo.statusFresh.value)
            assertTrue(rig.repo.status.value?.sdOk == true)
            assertTrue((rig.repo.stats.value.lastSeq ?: -1) > before)
        }
        windows.hide(current)
        advanceTimeBy(LinkManager.QUIET_AFTER_MS + 7_000)
        assertFalse(rig.repo.appVisible.value)
        assertFalse(rig.repo.statusFresh.value)
        windows.show(current)
        advanceTimeBy(2_000)
        assertTrue(rig.repo.statusFresh.value)
        advanceTimeBy(LinkManager.BYE_AFTER_MS)
        assertTrue(rig.repo.statusFresh.value)
        assertEquals(LinkState.CONNECTED, rig.repo.link.value)
    }

    @Test fun stableGattStopsDiscoveryAndRapidReturnsDoNotRestartIt() = runTest {
        val rig = Rig(this, MemPrefs(Source.GADGET, "A", "A"))
        val device = rig.transports.getValue("A")
        rig.link.setForeground(true)
        advanceTimeBy(100)
        device.state.value = LinkState.CONNECTED
        advanceTimeBy(10_001)
        assertFalse(rig.ble.scanning.value)
        repeat(60) {
            rig.link.setForeground(false)
            advanceTimeBy(40)
            rig.link.setForeground(true)
            advanceTimeBy(100)
        }
        assertEquals(1, rig.ble.starts)
        assertEquals(1, device.connects)
        assertFalse(rig.ble.scanning.value)
        device.disconnect()
        runCurrent()
        assertTrue(rig.ble.scanning.value)
        rig.ble.hear("A")
        runCurrent()
        assertEquals(2, device.connects)
    }

    @Test fun firstPairingKeepsDiscoveryUntilFreshStatusAndForgettingRestartsIt() = runTest {
        val rig = Rig(this, MemPrefs(Source.GADGET, "A", "A", firstConnectionPending = true))
        val device = rig.transports.getValue("A")
        rig.link.setForeground(true)
        advanceTimeBy(100)
        device.state.value = LinkState.CONNECTED
        advanceTimeBy(30_000)
        assertTrue(rig.ble.scanning.value)
        device.emit(rig.dev.statusMsg(1))
        advanceTimeBy(10_001)
        assertFalse(rig.link.firstConnectionPending.value)
        assertFalse(rig.ble.scanning.value)
        rig.link.forget()
        runCurrent()
        assertTrue(rig.ble.scanning.value)
        rig.link.setForeground(false)
        advanceTimeBy(130_000)
        assertFalse(rig.ble.scanning.value)
    }

    @Test fun explicitSearchAndBeaconWatchRemainActiveAcrossWindows() = runTest {
        val rig = Rig(this, MemPrefs(Source.GADGET, "A", "A"))
        rig.link.setForeground(true)
        advanceTimeBy(100)
        rig.transports.getValue("A").state.value = LinkState.CONNECTED
        advanceTimeBy(10_001)
        assertFalse(rig.ble.scanning.value)
        val first = rig.link.requestDiscovery()
        val second = rig.link.requestDiscovery()
        first()
        first()
        advanceTimeBy(20_000)
        assertTrue(rig.ble.scanning.value)
        second()
        advanceTimeBy(5_000)
        rig.link.setWatchedDevice("A")
        advanceTimeBy(20_000)
        assertTrue(rig.ble.scanning.value)
        assertEquals(2, rig.ble.starts)
        rig.link.setForeground(false)
        assertFalse(rig.ble.scanning.value)
        rig.link.setForeground(true)
        advanceTimeBy(20_000)
        assertTrue(rig.ble.scanning.value)
        rig.link.setWatchedDevice(null)
        advanceTimeBy(10_001)
        assertFalse(rig.ble.scanning.value)
    }

    @Test fun quickReconnectAndSearchTogglesReuseAnActiveScan() = runTest {
        val rig = Rig(this, MemPrefs(Source.GADGET, "A", "A"))
        val device = rig.transports.getValue("A")
        rig.link.setForeground(true)
        advanceTimeBy(100)
        repeat(5) {
            device.state.value = LinkState.CONNECTED
            advanceTimeBy(400)
            device.disconnect()
            advanceTimeBy(400)
        }
        device.state.value = LinkState.CONNECTED
        advanceTimeBy(100)
        repeat(40) {
            val release = rig.link.requestDiscovery()
            advanceTimeBy(100)
            release()
            advanceTimeBy(200)
        }
        assertEquals(1, rig.ble.starts)
        advanceTimeBy(10_001)
        assertFalse(rig.ble.scanning.value)
    }
}
