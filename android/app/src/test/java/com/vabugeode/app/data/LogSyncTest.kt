package com.vabugeode.app.data

import androidx.room.Room
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LogSyncTest {
    private lateinit var db: StoreDb
    private val dao get() = db.dao()
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    @After fun close() = db.close()

    private class Device(override val key: String, val patch: Int = 21) : Transport {
        val pages = mutableListOf<Cmd.SyncLog>()
        var listing: ArchiveWire.Request? = null
        suspend fun completeArchive() {
            val request = checkNotNull(listing)
            incoming.emit(Packet(Channel.EVENT, ArchiveWire.entry(request.token, 0, 0)))
        }
        override val deviceName = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 600)
        val requests = mutableListOf<Long>()
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        suspend fun emit(msg: DeviceMsg) = incoming.emit(Packet(Channel.EVENT, Codec.encode(msg)))
        suspend fun info() = emit(InfoMsg(0, 1, patch, 1, 10, 100, 90, 0, null, emptyList()))
        suspend fun row(seq: Long) = emit(LogMsg(seq, 1000, 1, 0, true, 1, "test"))
        suspend fun done(n: Long) = emit(SyncDoneMsg(Proto.CMD_SYNC_LOG, n))
        override suspend fun send(data: ByteArray): Boolean {
            ArchiveWire.parseRequest(data)?.let { listing = it; return true }
            when (val cmd = Codec.decodeCmd(data)) {
                Cmd.GetInfo -> info()
                is Cmd.SyncLog -> {
                    pages += cmd
                    requests += cmd.sinceSeq
                }
                else -> Unit
            }
            return true
        }
    }

    private fun TestScope.start(key: String = "a", store: StoreDao = dao): Device {
        val device = Device(key)
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(), store,
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        return device
    }

    @Test fun decemberLogDoesNotReplay6560RowsForMissingSixOnOldFirmware() = runTest {
        dao.saveLogThrough(LogSyncRow("a", 5))
        val device = Device("a", 48)
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(), dao,
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        assertTrue(device.requests.isEmpty())
        device.completeArchive()
        runCurrent()
        assertEquals(listOf(Cmd.SyncLog(5)), device.pages)
        for (seq in 7L..6566L) device.row(seq)
        device.done(6560)
        runCurrent()
        assertEquals(listOf(5L), device.requests)
        assertEquals(6566L, dao.logThrough("a"))
        assertEquals(6560, dao.gadgetLogSize())
        assertNull(repo.transfer.value)
        device.info()
        runCurrent()
        assertEquals(listOf(5L, 6566L), device.requests)
    }

    @Test fun failedSdReadIsNotARecordCount() {
        for (command in listOf(Proto.CMD_SYNC_LOG, Proto.CMD_SYNC_MARKS, Proto.CMD_SYNC_TRACK)) {
            val result = ProtocolDeviceRepository.msgName(SyncDoneMsg(command, 0xffff_ffffL))
            assertTrue(result, "неполная выгрузка" in result)
            assertFalse(result, "4294967295" in result)
            assertTrue(ProtocolDeviceRepository.msgName(SyncDoneMsg(command, 42)).endsWith(": 42"))
        }
    }

    @Test fun failedSdPageCannotMoveCursorOrRepeatForever() = runTest {
        dao.saveLogThrough(LogSyncRow("a", 5))
        val device = Device("a", 51)
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(), dao,
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        device.completeArchive()
        runCurrent()
        repeat(2) {
            device.row(6)
            device.row(7)
            device.done(0xffff_ffffL)
            runCurrent()
            assertEquals(5L, dao.logThrough("a"))
        }
        advanceTimeBy(1500)
        runCurrent()
        assertEquals(listOf(5L, 5L), device.requests)
        assertNull(repo.transfer.value)
        device.disconnect()
        runCurrent()
        val retry = start()
        assertEquals(listOf(5L), retry.requests)
        for (seq in 6L..8L) retry.row(seq)
        retry.done(3)
        runCurrent()
        assertEquals(8L, dao.logThrough("a"))
        assertEquals(3, dao.gadgetLogSize())
    }

    @Test fun pagedLogWaitsForArchiveRechecksOnlyOnePageAndResumesFromDisk() = runTest {
        dao.saveLogThrough(LogSyncRow("a", 5))
        val device = Device("a", 51)
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(), dao,
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        assertTrue(repo.archiveProgress.value.active)
        device.info()
        runCurrent()
        assertTrue(device.requests.isEmpty())
        device.completeArchive()
        runCurrent()
        assertTrue(repo.archiveProgress.value.complete)
        assertEquals(listOf(Cmd.SyncLog(5, 64)), device.pages)
        for (seq in 7L..70L) device.row(seq)
        runCurrent()
        assertEquals(TransferProgress(TransferStage.LOG, 64), repo.transfer.value)
        assertFalse(repo.stats.value.syncing)
        device.done(64)
        runCurrent()
        assertEquals(listOf(5L, 5L), device.requests)
        for (seq in 7L..70L) device.row(seq)
        device.done(64)
        runCurrent()
        assertEquals(70L, dao.logThrough("a"))
        assertEquals(64, dao.gadgetLogSize())
        advanceTimeBy(250)
        runCurrent()
        assertEquals(Cmd.SyncLog(70, 64), device.pages.last())
        for (seq in 71L..134L) device.row(seq)
        device.done(64)
        runCurrent()
        device.disconnect()
        runCurrent()
        advanceTimeBy(1000)
        assertEquals(3, device.pages.size)
        assertNull(repo.transfer.value)
        assertEquals(134L, dao.logThrough("a"))
        assertEquals(listOf(134L), start().requests)
    }

    @Test fun unverifiedLargeLegacyTransferNeverAdvancesOrLoopsOnInfo() = runTest {
        val device = start()
        for (seq in 7L..100L) device.row(seq)
        device.done(95)
        runCurrent()
        repeat(3) { device.info() }
        runCurrent()
        assertEquals(listOf(0L), device.requests)
        assertNull(dao.logThrough("a"))
    }

    @Test fun missingPacketNeverMovesCursorPastTheGapEvenAfterRestart() = runTest {
        val first = start()
        assertEquals(listOf(0L), first.requests)
        first.row(10)
        first.done(1)
        first.info()
        first.row(12)
        first.done(2)
        runCurrent()
        assertEquals(listOf(0L, 10L, 10L), first.requests)
        assertEquals(10L, dao.logThrough("a"))
        first.disconnect()
        runCurrent()
        assertEquals(12L, dao.maxLogSeq("a"))
        val next = start()
        assertEquals(listOf(10L), next.requests)
        next.row(11)
        next.row(12)
        next.done(2)
        runCurrent()
        assertEquals(12L, dao.logThrough("a"))
        assertEquals(listOf(10L, 11L, 12L), dao.allGadgetLog().map { it.seq })
        assertEquals(listOf(0L), start("b").requests)
    }

    @Test fun firstWindowMayStartAtAnyNumberAndPendingRequestsDoNotOverlap() = runTest {
        val device = start()
        device.info()
        for (seq in 9001L..9500L) device.row(seq)
        device.done(500)
        runCurrent()
        assertEquals(listOf(0L), device.requests)
        assertEquals(9500L, dao.logThrough("a"))
        assertEquals(500, dao.gadgetLogSize())
        device.info()
        device.row(9501)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        assertEquals(listOf(0L, 9500L, 9500L), device.requests)
        device.row(9501)
        device.done(1)
        runCurrent()
        assertEquals(9501L, dao.logThrough("a"))
    }

    @Test fun confirmedDeviceHoleIsRecheckedOnlyOnce() = runTest {
        val device = start()
        device.row(10)
        device.row(12)
        device.done(2)
        runCurrent()
        assertEquals(10L, dao.logThrough("a"))
        assertEquals(listOf(0L, 10L), device.requests)
        device.row(12)
        device.done(1)
        runCurrent()
        assertEquals(12L, dao.logThrough("a"))
        assertEquals(2, device.requests.size)
    }

    @Test fun duplicatesAndCountMismatchKeepThePreviousCheckpoint() = runTest {
        val device = start()
        device.row(10)
        device.row(10)
        device.done(2)
        device.row(10)
        device.done(2)
        runCurrent()
        assertNull(dao.logThrough("a"))
        assertEquals(listOf(0L, 0L), device.requests)
        device.info()
        device.row(10)
        device.row(11)
        device.done(2)
        runCurrent()
        assertEquals(11L, dao.logThrough("a"))
    }

    @Test fun writeFailureAndMissingReceiptAreSafeToReplay() = runTest {
        val store = object : StoreDao by dao {
            var full = true
            override suspend fun putGadgetLog(rows: List<GadgetLogRow>) {
                if (full) throw android.database.sqlite.SQLiteFullException()
                dao.putGadgetLog(rows)
            }
        }
        val device = start(store = store)
        device.row(800)
        device.done(1)
        runCurrent()
        assertNull(dao.logThrough("a"))
        assertEquals(0, dao.gadgetLogSize())
        store.full = false
        advanceTimeBy(1_100)
        runCurrent()
        assertNull(dao.logThrough("a"))
        assertEquals(1, dao.gadgetLogSize())
        device.disconnect()
        runCurrent()
        val next = start()
        assertEquals(listOf(0L), next.requests)
        next.row(800)
        next.done(1)
        runCurrent()
        assertEquals(800L, dao.logThrough("a"))
        assertEquals(1, dao.gadgetLogSize())
    }
}
