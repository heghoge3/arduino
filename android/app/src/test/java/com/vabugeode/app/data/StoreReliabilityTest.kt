package com.vabugeode.app.data

import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoreReliabilityTest {
    private lateinit var db: StoreDb
    private val dao get() = db.dao()
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    @After fun close() = db.close()

    // Isolate the initial empty cache from the insert and flush operations being interleaved.
    private open class Fixture(base: StoreDao) : StoreDao by base {
        override fun hikeStates() = flowOf(emptyList<HikeStateRow>())
        override suspend fun latestHikeState(device: String): HikeStateRow? = null
        override suspend fun hikePending(device: String): HikePendingRow? = null
        override suspend fun gadget(device: String): GadgetRow? = null
    }

    private class Gadget(override val key: String = "freshness") : Transport {
        override val deviceName = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 10)
        val sent = mutableListOf<Cmd>()
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray): Boolean {
            sent += Codec.decodeCmd(data)
            return true
        }
        suspend fun packet(name: String) {
            val json = File("../../docs/protocol_vectors.json").readText()
            val hex = Regex("\"$name\": \"([0-9a-f]+)\"").find(json)!!.groupValues[1]
            incoming.emit(Packet(if (name.startsWith("status")) Channel.STATUS else Channel.EVENT,
                hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()))
        }
    }

    @Test fun restoredDeviceIsNotWrittenBackUntilNewDataArrives() = runTest {
        val g = Gadget()
        val saved = GadgetRow(g.key, null, null, null, null, 123L)
        dao.putGadget(saved)
        // Count real SQLite mutations independently of the Kotlin DAO wrapper.
        val memory = db.openHelper.writableDatabase
        memory.execSQL("CREATE TABLE state_writes (device TEXT)")
        memory.execSQL("CREATE TRIGGER count_write AFTER UPDATE OF lastSeenMs ON gadgets " +
            "BEGIN INSERT INTO state_writes VALUES (NEW.device); END")
        fun writes() = memory.query("SELECT COUNT(*) FROM state_writes").use { it.moveToFirst(); it.getInt(0) }
        val store = object : Fixture(dao) {
            override suspend fun gadget(device: String) = saved
            override suspend fun logThrough(device: String): Long? = null
        }
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store, elapsedMs = { testScheduler.currentTime })
        runCurrent()
        assertEquals(123L, r.lastSeenMs.value)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(0, writes())
        r.connect()
        runCurrent()
        g.packet("status")
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(1, writes())
        assertNotNull(dao.gadget(g.key)?.status)
        r.disconnect()
        runCurrent()
        assertEquals(2, writes())
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(2, writes())
    }

    @Test fun failedFinalStatusWriteIsRetriedOfflineEvenInsideTheNormalThirtySecondWindow() = runTest {
        val g = Gadget()
        val store = object : Fixture(dao) {
            var full = false
            override suspend fun updateState(device: String, hike: Long?, status: ByteArray?, sats: ByteArray?,
                                             info: ByteArray?, seen: Long): Int {
                if (full) throw SQLiteFullException("full")
                return dao.updateState(device, hike, status, sats, info, seen)
            }
        }
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store, elapsedMs = { testScheduler.currentTime })
        r.connect()
        runCurrent()
        g.packet("status")
        advanceTimeBy(1_001)
        val first = dao.gadget(g.key)!!.status!!
        store.full = true
        g.packet("status_no_data")
        runCurrent()
        r.disconnect()
        runCurrent()
        assertArrayEquals(first, dao.gadget(g.key)!!.status)
        store.full = false
        advanceTimeBy(1_001)
        assertFalse(first.contentEquals(dao.gadget(g.key)!!.status))
    }

    @Test fun failedDisconnectThenDeviceSwitchRetriesOriginalStateAndLeavesIdleCacheUntouched() = runTest {
        val a = Gadget("A")
        val b = Gadget("B")
        val cached = GadgetRow("B", null, byteArrayOf(7), null, null, 123L)
        dao.putGadget(cached)
        val store = object : Fixture(dao) {
            var full = false
            val persisted = mutableListOf<String>()
            override suspend fun gadget(device: String) = cached.takeIf { device == "B" }
            override suspend fun updateState(device: String, hike: Long?, status: ByteArray?, sats: ByteArray?,
                                             info: ByteArray?, seen: Long): Int {
                if (full) throw SQLiteFullException("full")
                val count = dao.updateState(device, hike, status, sats, info, seen)
                if (count > 0) persisted += device
                return count
            }
        }
        val r = ProtocolDeviceRepository(backgroundScope, a, emptyList(), store, elapsedMs = { testScheduler.currentTime })
        r.connect()
        runCurrent()
        a.packet("status")
        advanceTimeBy(1_001)
        val first = dao.gadget("A")!!.status!!
        store.persisted.clear()
        store.full = true
        a.packet("status_no_data")
        runCurrent()
        r.disconnect()
        runCurrent()
        r.use(b)
        runCurrent()
        assertEquals(123L, r.lastSeenMs.value)
        assertArrayEquals(first, dao.gadget("A")!!.status)
        store.full = false
        advanceTimeBy(2_001)
        assertEquals(listOf("A"), store.persisted)
        assertFalse(first.contentEquals(dao.gadget("A")!!.status))
        assertArrayEquals(cached.status, dao.gadget("B")!!.status)
        assertEquals(123L, dao.gadget("B")!!.lastSeenMs)
    }

    @Test fun secondBeaconArrivingLateDoesNotRewindLastKnownLocation() = runBlocking {
        dao.saveBeacon("A", byteArrayOf(1), 5000, 60.0, 30.0, 20)
        dao.saveBeacon("A", byteArrayOf(2), 4000, null, null, null)
        assertEquals(5000L, dao.gadget("A")!!.beaconMs)
    }

    @Test fun storageFullDoesNotPreventSavingTheNextBeacon() = runTest {
        val store = object : Fixture(dao) {
            var full = true
            override suspend fun putGadget(row: GadgetRow) {
                if (full) throw SQLiteFullException("storage full")
                dao.putGadget(row)
            }
        }
        val app = RuntimeEnvironment.getApplication()
        val beacon = BeaconMsg(1, 0, 0, 5.0, 80, 7, 1010.0, 0, 1, 0)
        val first = FoundGadget("A", "test", -60, beacon, 1000)
        store.rememberBeacon(app, first)
        assertNull(dao.gadget(first.id))
        store.full = false
        store.rememberBeacon(app, first.copy(seenAtMs = 2000))
        assertEquals(2000L, dao.gadget(first.id)!!.beaconMs)
    }

    @Test fun concurrentFirstBeaconAndFirstStatus() = runTest {
        val atInsert = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val store = object : Fixture(dao) {
            override suspend fun putGadget(row: GadgetRow) {
                atInsert.complete(Unit)
                finish.await()
                dao.putGadget(row)
            }
        }
        val beacon = async { store.saveBeacon("A", byteArrayOf(5), 5000, 60.0, 30.0, 20) }
        atInsert.await()
        dao.saveState("A", 1234L, byteArrayOf(7), null, null, 4000L)
        finish.complete(Unit)
        beacon.await()
        val row = dao.gadget("A")!!
        assertEquals(5000L, row.beaconMs)
        assertEquals(1234L, row.hike)
    }

    @Test fun disconnectWithStorageFull() = runTest {
        val failures = mutableListOf<Throwable>()
        var storageFull = true
        val store = object : Fixture(dao) {
            override suspend fun putGadgetLog(rows: List<GadgetLogRow>) {
                if (storageFull) throw SQLiteFullException("storage full")
                dao.putGadgetLog(rows)
            }
        }
        val handler = CoroutineExceptionHandler { _, error -> failures.add(error) }
        val job = SupervisorJob()
        try {
            val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + job + handler)
            val g = Gadget()
            val r = ProtocolDeviceRepository(scope, g, emptyList(), store, elapsedMs = { testScheduler.currentTime })
            runCurrent()
            r.connect()
            runCurrent()
            g.incoming.emit(Packet(Channel.EVENT, Codec.encode(LogMsg(10, 1000, 1, 1, true, 1, "test"))))
            runCurrent()
            r.disconnect()
            runCurrent()
            assertTrue("unhandled=$failures", failures.isEmpty())
            assertTrue(dao.allGadgetLog().isEmpty())
            storageFull = false
            advanceTimeBy(1100)
            runCurrent()
            assertEquals(listOf(10L), dao.allGadgetLog().map { it.seq })
        } finally {
            job.cancel()
            runCurrent()
        }
    }

    @Test fun switchingDeviceWhileSavingDoesNotMixState() = runTest {
        val saving = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val store = object : Fixture(dao) {
            override suspend fun putGadgetLog(rows: List<GadgetLogRow>) {
                saving.complete(Unit)
                finish.await()
                dao.putGadgetLog(rows)
            }
        }
        val a = Gadget("A")
        val b = Gadget("B")
        val r = ProtocolDeviceRepository(backgroundScope, a, emptyList(), store, elapsedMs = { testScheduler.currentTime })
        runCurrent()
        r.connect()
        runCurrent()
        a.incoming.emit(Packet(Channel.EVENT, Codec.encode(LogMsg(10, 1000, 1, 1, true, 1, "test"))))
        runCurrent()
        advanceTimeBy(1000)
        runCurrent()
        assertTrue(saving.isCompleted)
        r.use(b)
        runCurrent()
        r.connect()
        runCurrent()
        b.packet("status")
        runCurrent()
        assertNotNull("B packet received", r.status.value)
        finish.complete(Unit)
        runCurrent()
        assertNull("B status saved as A", dao.gadget("A")?.status)
    }

    @Test fun logCursorWhenSecondDeviceHasNoCachedRow() = runTest {
        val a = Gadget("A")
        val b = Gadget("B")
        val r = ProtocolDeviceRepository(backgroundScope, a, emptyList(), Fixture(dao), elapsedMs = { testScheduler.currentTime })
        runCurrent()
        r.connect()
        runCurrent()
        a.incoming.emit(Packet(Channel.EVENT, Codec.encode(LogMsg(900, 1000, 1, 1, true, 1, "test"))))
        runCurrent()
        advanceTimeBy(1100)
        runCurrent()
        r.use(b)
        runCurrent()
        r.connect()
        runCurrent()
        b.incoming.emit(Packet(Channel.EVENT, Codec.encode(InfoMsg(0, 1, 21, 1, 10, 100, 90, 0, null, emptyList()))))
        runCurrent()
        assertEquals(0L, b.sent.filterIsInstance<Cmd.SyncLog>().last().sinceSeq)
    }

    @Test fun sequentialStatusAndBeaconPreserveBothFields() = runBlocking {
        dao.saveState("A", 1234L, byteArrayOf(7), null, null, 4000L)
        dao.saveBeacon("A", byteArrayOf(1), 5000, 60.0, 30.0, 20)
        val row = dao.gadget("A")!!
        assertEquals(5000L, row.beaconMs)
        assertEquals(1234L, row.hike)
    }

    @Test fun startupDoesNotLoadOtherDevicesOrRereadTheLatestState() = runTest {
        val g = Gadget()
        val previous = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.SNAPSHOT, 3, 123, 130, 0)
        val current = HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 4, 140, 0, 0)
        for (msg in listOf(current, previous)) {
            dao.putHikeState(HikeStateRow(g.key, msg.hike, msg.revision, Codec.encode(msg)))
        }
        // A large unrelated history must stay in SQLite, including higher revisions.
        db.openHelper.writableDatabase.execSQL("""
            WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<4096)
            INSERT INTO hike_states(device,hike,revision,data)
            SELECT 'other', i, i+10, ? FROM n
        """.trimIndent(), arrayOf(Codec.encode(previous)))
        var rowsRead = 0
        var fullScans = 0
        var latestQueries = 0
        val store = object : StoreDao by dao {
            override suspend fun deviceHikeStates(device: String) =
                dao.deviceHikeStates(device).also { rowsRead += it.size }
            override fun hikeStates(): Flow<List<HikeStateRow>> {
                fullScans++
                // Avoid subscribing Room's invalidation tracker on the test dispatcher.
                return flowOf(emptyList())
            }
            override suspend fun latestHikeState(device: String): HikeStateRow? {
                latestQueries++
                return dao.latestHikeState(device)
            }
        }
        val repo = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store)
        runCurrent()
        assertEquals(current, repo.lifecycle.value)
        assertFalse(repo.lifecycleFresh.value)
        assertEquals(2, rowsRead)
        assertEquals(0, fullScans)
        assertEquals(0, latestQueries)
    }

    @Test fun placeholderTransportNeverReadsAGadgetCache() = runTest {
        var reads = 0
        val store = object : Fixture(dao) {
            override suspend fun gadget(device: String): GadgetRow? { reads++; return null }
        }
        val repo = ProtocolDeviceRepository(backgroundScope, NoTransport, emptyList(), store)
        runCurrent()
        assertEquals(0, reads)
        repo.use(Gadget()); runCurrent()
        assertEquals(1, reads)
        repo.use(NoTransport); runCurrent()
        assertEquals(1, reads)
    }

    private suspend fun Gadget.emit(message: DeviceMsg) =
        incoming.emit(Packet(Channel.EVENT, Codec.encode(message)))

    @Test fun failedHikeSnapshotDoesNotKillTheReceiverOrPermitStaleActions() = runTest {
        val store = object : Fixture(dao) {
            var full = false
            override suspend fun putHikeState(row: HikeStateRow) {
                if (full) throw SQLiteFullException("full")
                dao.putHikeState(row)
            }
        }
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store, elapsedMs = { testScheduler.currentTime })
        r.connect()
        runCurrent()
        val active = HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 3, 100, 0, 0)
        val ended = active.copy(phase = HikeStateMsg.ENDED, revision = 4, endedAt = 200)
        g.emit(active)
        runCurrent()
        assertTrue(r.lifecycleFresh.value)
        store.full = true
        g.emit(ended)
        g.packet("status")
        runCurrent()
        assertFalse(r.lifecycleFresh.value)
        assertEquals(active, r.lifecycle.value)
        assertTrue(r.statusFresh.value)
        assertEquals(3L, dao.latestHikeState(g.key)!!.revision)
        store.full = false
        g.emit(ended)
        runCurrent()
        assertTrue(r.lifecycleFresh.value)
        assertEquals(ended, r.lifecycle.value)
        assertEquals(4L, dao.latestHikeState(g.key)!!.revision)
    }

    @Test fun failedReconciliationKeepsTheIntentUntilAnotherSnapshotWithoutResendingIt() = runTest {
        val g = Gadget()
        dao.putHikePending(HikePendingRow(g.key, Codec.encode(Cmd.HikeAction(HikeStateMsg.FINISH, 100, 3, 12))))
        val store = object : Fixture(dao) {
            var full = true
            override suspend fun hikePending(device: String) = dao.hikePending(device)
            override suspend fun clearHikePending(device: String) {
                if (full) throw SQLiteFullException("full")
                dao.clearHikePending(device)
            }
        }
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store, elapsedMs = { testScheduler.currentTime })
        r.connect()
        runCurrent()
        val ended = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.SNAPSHOT, 4, 100, 200, 0)
        g.emit(ended)
        runCurrent()
        assertTrue(r.lifecyclePending.value)
        assertNotNull(dao.hikePending(g.key))
        store.full = false
        g.emit(ended)
        runCurrent()
        assertFalse(r.lifecyclePending.value)
        assertNull(dao.hikePending(g.key))
        assertTrue(g.sent.none { it is Cmd.HikeAction })
    }

    @Test fun failedTrackCursorReadDoesNotLeaveSyncBusyOrStopTheNextInfo() = runTest {
        val g = Gadget()
        val store = object : Fixture(dao) {
            var unavailable = true
            override suspend fun trackSyncThrough(device: String, hike: Long): Long? {
                if (unavailable) throw android.database.sqlite.SQLiteDiskIOException("unavailable")
                return dao.trackSyncThrough(device, hike)
            }
        }
        dao.putTrackSync(TrackSyncRow(g.key, 100, 144))
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store, elapsedMs = { testScheduler.currentTime })
        r.connect()
        runCurrent()
        val info = InfoMsg(0, 1, 21, 1, 10, 100, 90, 0, 100, emptyList())
        g.emit(info)
        g.packet("status")
        runCurrent()
        assertFalse(r.stats.value.syncing)
        assertNull(r.transfer.value)
        assertTrue(r.statusFresh.value)
        assertTrue(g.sent.none { it is Cmd.SyncTrack })
        assertEquals(144L, dao.trackSyncThrough(g.key, 100))
        store.unavailable = false
        g.emit(info)
        runCurrent()
        assertEquals(listOf(Cmd.SyncTrack(144)), g.sent.filterIsInstance<Cmd.SyncTrack>())
        assertTrue(r.stats.value.syncing)
    }

    @Test fun failedFinishReceiptRemainsPendingUntilSnapshotWithoutRepeatingFinish() = runTest {
        val store = object : Fixture(dao) {
            var full = false
            override suspend fun putHikeState(row: HikeStateRow) {
                if (full) throw SQLiteFullException("full")
                dao.putHikeState(row)
            }
        }
        val g = Gadget()
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store, elapsedMs = { testScheduler.currentTime })
        r.connect()
        runCurrent()
        g.emit(InfoMsg(0, 1, 21, 1, 10, 100, 90, 0, 100, emptyList()))
        g.emit(HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 3, 100, 0, 0))
        g.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, 0))
        g.emit(SyncDoneMsg(Proto.CMD_SYNC_MARKS, 0))
        g.packet("status")
        runCurrent()
        val result = async { r.changeHike(HikeStateMsg.FINISH) }
        runCurrent()
        val request = g.sent.filterIsInstance<Cmd.HikeAction>().single()
        val ended = HikeStateMsg(HikeStateMsg.ENDED, Proto.ACK_OK, 4, 100, 200, request.operation)
        store.full = true
        g.emit(ended)
        runCurrent()
        assertTrue(result.isCompleted)
        assertFalse(result.await())
        assertFalse(r.lifecycleFresh.value)
        assertTrue(r.lifecyclePending.value)
        assertNotNull(dao.hikePending(g.key))
        store.full = false
        g.emit(ended.copy(result = HikeStateMsg.SNAPSHOT, operation = 0))
        runCurrent()
        assertTrue(r.lifecycleFresh.value)
        assertFalse(r.lifecyclePending.value)
        assertNull(dao.hikePending(g.key))
        assertEquals(1, g.sent.filterIsInstance<Cmd.HikeAction>().size)
    }

    @Test fun startupRetriesTransientStorageFailureWithoutRepeatingAnUnresolvedFinish() = runTest {
        val g = Gadget()
        val completed = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.SNAPSHOT, 4, 100, 200, 0)
        dao.putHikePending(HikePendingRow(g.key, Codec.encode(Cmd.HikeAction(HikeStateMsg.FINISH, 100, 3, 10))))
        val store = object : Fixture(dao) {
            var attempts = 0
            override suspend fun hikePending(device: String): HikePendingRow? {
                if (++attempts == 1) throw SQLiteFullException("first read")
                return dao.hikePending(device)
            }
        }
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store)
        r.connect(); runCurrent()
        assertTrue(g.sent.isEmpty())
        advanceTimeBy(500); runCurrent()
        assertEquals(2, store.attempts)
        assertTrue(r.lifecyclePending.value)
        g.emit(completed); runCurrent()
        assertEquals(completed, r.lifecycle.value)
        assertTrue(r.lifecycleFresh.value)
        assertNull(dao.hikePending(g.key))
        assertFalse(r.lifecyclePending.value)
        assertTrue(g.sent.none { it is Cmd.HikeAction })
    }

    @Test fun unreadableIntentKeepsActionsBlockedUntilSnapshotAndDoesNotStopLiveStatus() = runTest {
        val g = Gadget()
        val store = object : Fixture(dao) {
            var reads = 0
            override suspend fun hikePending(device: String): HikePendingRow? {
                reads++
                throw SQLiteFullException("unreadable")
            }
        }
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store)
        r.connect(); advanceTimeBy(1_000); runCurrent()
        g.packet("status"); runCurrent()
        assertTrue(r.statusFresh.value)
        assertTrue(r.lifecyclePending.value)
        assertEquals(2, store.reads)
        g.emit(HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 3, 100, 0, 0))
        runCurrent()
        assertFalse(r.lifecyclePending.value)
        assertTrue(r.lifecycleFresh.value)
        assertTrue(g.sent.none { it is Cmd.HikeAction })
        advanceTimeBy(60_000); runCurrent()
        assertEquals(2, store.reads)
    }

    @Test fun changingDevicesCancelsACacheRetry() = runTest {
        val reads = mutableListOf<String>()
        val store = object : Fixture(dao) {
            override suspend fun gadget(device: String): GadgetRow? {
                reads += device
                if (device == "A") throw SQLiteFullException("A")
                return GadgetRow(device, 200, null, null, null, 2_000)
            }
        }
        val r = ProtocolDeviceRepository(backgroundScope, Gadget("A"), emptyList(), store)
        runCurrent()
        r.use(Gadget("B"))
        advanceTimeBy(1_000); runCurrent()
        assertEquals(listOf("A", "B"), reads)
        assertEquals("B", r.currentTransport.key)
        assertEquals(200_000L, r.hikeStartMs.value)
        assertFalse(r.lifecyclePending.value)
    }

    @Test fun failedStartupTrackReadRetriesTheSavedPrefixBeforeTheFirstLiveSync() = runTest {
        val g = Gadget()
        val hex = Regex("\"point_spoof\": \"([0-9a-f]+)\"")
            .find(File("../../docs/protocol_vectors.json").readText())!!.groupValues[1]
        val raw = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val sample = Codec.decodeMsg(raw) as PointMsg
        val row = PointRow(g.key, 1000, sample.timeUtc, raw)
        var reads = 0
        val store = object : Fixture(dao) {
            override suspend fun gadget(device: String) = GadgetRow(device, 1000, null, null, null, 2_000)
            override suspend fun points(device: String, hike: Long): List<PointRow> {
                if (++reads <= 2) throw SQLiteFullException("busy")
                return listOf(row)
            }
        }
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store)
        r.connect(); advanceTimeBy(500); runCurrent()
        assertTrue(r.track.value.isEmpty())
        assertEquals(2, reads)
        g.emit(InfoMsg(0, 1, 62, 1, 60, 4000, 3000, 0, 1000, emptyList()))
        advanceTimeBy(200); runCurrent()
        assertEquals(3, reads)
        assertEquals(1, r.track.value.size)
    }

    @Test fun unreadableIntentDoesNotRequireAnUnsupportedLifecycleSnapshot() = runTest {
        val g = Gadget()
        val store = object : Fixture(dao) {
            override suspend fun hikePending(device: String): HikePendingRow? =
                throw SQLiteFullException("unavailable")
        }
        val r = ProtocolDeviceRepository(backgroundScope, g, emptyList(), store)
        r.connect(); advanceTimeBy(500); runCurrent()
        assertTrue(r.lifecyclePending.value)
        g.emit(InfoMsg(0, 1, 20, 1, 60, 4000, 3000, 0, 1000, emptyList()))
        runCurrent()
        assertFalse(r.supportsLifecycle())
        assertFalse(r.lifecyclePending.value)
        assertTrue(g.sent.none { it is Cmd.HikeAction })
    }
}
