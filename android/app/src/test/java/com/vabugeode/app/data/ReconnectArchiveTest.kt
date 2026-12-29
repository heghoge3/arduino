package com.vabugeode.app.data

import androidx.room.Room
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.zip.CRC32

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReconnectArchiveTest {
    private lateinit var db: StoreDb
    private val dao get() = db.dao()
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    @After fun close() = db.close()

    private class Device(override val key: String = "A", val hike: Long? = 100L) : Transport {
        override val deviceName = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 100)
        val trackRequests = mutableListOf<Long>()
        val requests = mutableListOf<ArchiveWire.Request>()
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        suspend fun emit(bytes: ByteArray) = incoming.emit(Packet(Channel.EVENT, bytes))
        suspend fun emit(message: DeviceMsg) = emit(Codec.encode(message))
        override suspend fun send(data: ByteArray): Boolean {
            ArchiveWire.parseRequest(data)?.let { requests += it; return true }
            when (val command = Codec.decodeCmd(data)) {
                Cmd.GetInfo -> emit(InfoMsg(0, 1, 52, 1, 10, 100, 90, 0, hike, emptyList()))
                is Cmd.SyncTrack -> trackRequests += command.sinceUtc
                else -> Unit
            }
            return true
        }
        suspend fun finish(points: Long) {
            emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, points))
            emit(SyncDoneMsg(Proto.CMD_SYNC_MARKS, 0))
        }
    }

    private fun TestScope.start(device: Device, store: StoreDao = dao): ProtocolDeviceRepository {
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(), store,
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        return repo
    }

    private fun point(t: Long) = PointMsg(t, null, null, 0, false, 0, null, null, 20.0, 20.0, 50.0,
        1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0)

    @Test fun queuedEventsFromPreviousConnectionCannotPolluteTheNextTrack() = runTest {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val store = object : StoreDao by dao {
            override suspend fun putHikeState(row: HikeStateRow) {
                entered.complete(Unit)
                gate.await()
                dao.putHikeState(row)
            }
        }
        val device = Device()
        val repo = start(device, store)
        device.emit(HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 3, 100, 0, 0))
        runCurrent()
        assertTrue(entered.isCompleted)
        // These are already in the transport buffer when the GATT connection drops.
        device.emit(point(999))
        device.emit(MarkMsg(8, 999, 0, null, null, "старый сеанс"))
        device.finish(1)
        repo.disconnect()
        runCurrent()
        repo.connect()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(0L, 0L), device.trackRequests)
        device.emit(point(123))
        device.finish(1)
        runCurrent()
        assertEquals(123L, dao.trackSyncThrough(device.key, 100))
        assertEquals(listOf(123L), dao.points(device.key, 100).map { it.ts })
        assertTrue(dao.marks(device.key, 100).isEmpty())
    }

    @Test fun connectingCanReplaceADisconnectBeforeTheStateCollectorRuns() = runTest {
        val device = Device()
        val repo = start(device)
        assertTrue(repo.stats.value.syncing)
        device.emit(point(111))
        runCurrent()
        // StateFlow can conflate DISCONNECTED -> CONNECTING while the UI dispatcher is busy.
        repo.disconnect()
        device.state.value = LinkState.CONNECTING
        runCurrent()
        assertFalse(repo.stats.value.syncing)
        repo.connect()
        runCurrent()
        assertEquals(listOf(0L, 0L), device.trackRequests)
        device.emit(point(111))
        device.emit(point(112))
        device.finish(2)
        runCurrent()
        assertEquals(112L, dao.trackSyncThrough(device.key, 100))
        assertEquals(2, dao.points(device.key, 100).size)
    }

    @Test fun reconnectDoesNotWaitForThePreviousDisconnectFlush() = runTest {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val store = object : StoreDao by dao {
            override suspend fun putPoints(rows: List<PointRow>) {
                entered.complete(Unit)
                gate.await()
                dao.putPoints(rows)
            }
        }
        val device = Device()
        val repo = start(device, store)
        device.emit(point(111))
        runCurrent()
        repo.disconnect()
        runCurrent()
        assertTrue(entered.isCompleted)
        repo.connect()
        runCurrent()
        assertEquals(LinkState.CONNECTED, repo.link.value)
        assertEquals(listOf(0L, 0L), device.trackRequests)
        device.emit(point(111))
        device.emit(point(112))
        device.finish(2)
        runCurrent()
        assertNull(dao.trackSyncThrough(device.key, 100))
        gate.complete(Unit)
        runCurrent()
        assertEquals(112L, dao.trackSyncThrough(device.key, 100))
        assertEquals(2, dao.points(device.key, 100).size)
    }

    @Test fun reconnectRestartsAnInterruptedCacheReadBeforeFetchingOnlyTheSuffix() = runTest {
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val store = object : StoreDao by dao {
            override suspend fun points(device: String, hike: Long): List<PointRow> {
                if (++reads == 1) gate.await()
                return dao.points(device, hike)
            }
        }
        val device = Device()
        dao.saveTrackSync(listOf(111L, 112L).map { PointRow(device.key, 100, it, Codec.encode(point(it))) },
            TrackSyncRow(device.key, 100, 112))
        val repo = start(device, store)
        assertEquals(1, reads)
        repo.disconnect()
        runCurrent()
        repo.connect()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(112L), device.trackRequests)
        device.emit(point(112))
        device.emit(point(113))
        device.finish(2)
        advanceTimeBy(500)
        assertEquals(listOf(111000L, 112000L, 113000L), repo.track.value.map { it.tsUtcMs })
    }

    private suspend fun TestScope.listArchive(device: Device): ArchiveWire.Request {
        val request = device.requests.last()
        assertEquals(ArchiveWire.LIST, request.op)
        assertEquals(0L, request.hike)
        device.emit(ArchiveWire.entry(request.token, 100, 1, 200, 3, 33, 1))
        runCurrent()
        val end = device.requests.last()
        assertEquals(100L, end.hike)
        device.emit(ArchiveWire.entry(end.token, 0, 0))
        runCurrent()
        return device.requests.last()
    }

    private suspend fun page(device: Device, request: ArchiveWire.Request, partial: Int? = null) {
        assertEquals(ArchiveWire.PAGE, request.op)
        val start = request.arg.toInt()
        val count = minOf(32, 34 - start)
        val crc = CRC32()
        repeat(partial ?: count) {
            val i = start + it
            val raw = Codec.encode(if (i == 33) MarkMsg(5, 120, 0, null, null, device.key) else point(100L + i))
            crc.update(raw)
            device.emit(ArchiveWire.record(request.token, request.hike, i, raw))
        }
        if (partial == null) device.emit(ArchiveWire.end(request.token, request.hike, start, count, crc.value))
    }

    @Test fun incompletePageAndLostReceiptSurviveSwitchingDevicesWithIdenticalHikeIds() = runTest {
        val a = Device("A", null)
        val b = Device("B", null)
        val repo = start(a)
        page(a, listArchive(a))
        runCurrent()
        val tail = a.requests.last()
        assertEquals(32L, tail.arg)
        page(a, tail, partial = 2) // all data arrived, but no END
        runCurrent()
        repo.use(b)
        repo.connect()
        runCurrent()
        assertEquals(32, dao.stagedCount("A", 100))
        assertTrue(dao.points("A", 100).isEmpty())
        page(b, listArchive(b))
        runCurrent()
        page(b, b.requests.last())
        runCurrent()
        assertEquals(ArchiveWire.VERIFIED, b.requests.last().op)
        assertFalse(dao.archive("B", 100)!!.acknowledged)
        repo.use(a)
        repo.connect()
        runCurrent()
        val resumed = listArchive(a)
        assertEquals(32L, resumed.arg)
        page(a, tail) // delayed full response for the cancelled request
        runCurrent()
        assertEquals(resumed, a.requests.last())
        page(a, resumed)
        runCurrent()
        val receipt = a.requests.last()
        assertEquals(ArchiveWire.VERIFIED, receipt.op)
        a.emit(ArchiveWire.status(receipt.op, receipt.token, 100, 0))
        runCurrent()
        assertTrue(repo.archiveProgress.value.complete)
        assertTrue(dao.archive("A", 100)!!.acknowledged)
        repo.use(b)
        repo.connect()
        runCurrent()
        val retry = listArchive(b)
        assertEquals(ArchiveWire.VERIFIED, retry.op)
        b.emit(ArchiveWire.status(retry.op, retry.token, 100, 0))
        runCurrent()
        assertTrue(repo.archiveProgress.value.complete)
        assertTrue(dao.archive("B", 100)!!.acknowledged)
        for (device in listOf(a, b)) {
            assertEquals(33, dao.points(device.key, 100).size)
            val mark = Codec.decodeMsg(dao.marks(device.key, 100).single().data) as MarkMsg
            assertEquals(device.key, mark.text)
        }
    }
}
