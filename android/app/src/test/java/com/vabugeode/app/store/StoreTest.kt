package com.vabugeode.app.store

import androidx.room.Room
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.DeviceMsg
import com.vabugeode.app.protocol.InfoMsg
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.protocol.PointAltitude
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.protocol.SyncDoneMsg
import com.vabugeode.app.transport.Channel
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import com.vabugeode.app.transport.VirtualTransport
import com.vabugeode.app.ui.components.chartBands
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Локальная база: данные переживают «перезапуск приложения», после него догружается только новое. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoreTest {

    private lateinit var db: StoreDb

    @Before
    fun open() {
        // Синхронные исполнители: запросы идут сразу, виртуальное время тестов их не обгоняет
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
    }

    @After
    fun close() = db.close()

    @Test
    fun dataSurvivesRestartAndResyncIsIncremental() = runTest {
        val dev = DemoDevice(backgroundScope).also {it.restart()}
        val t1 = VirtualTransport(backgroundScope, dev)
        val repo1 = ProtocolDeviceRepository(backgroundScope, t1, emptyList(), db.dao())
        repo1.connect()
        advanceTimeBy(6_000)
        val synced = repo1.track.value.size
        assertTrue("история не пришла", synced > 500)
        repo1.disconnect()
        advanceTimeBy(1_500)  // дать записаться в базу
        val stored = db.dao().points("virtual", repo1.hikeStartMs.value!! / 1000).size
        assertTrue("в базе $stored из $synced", stored >= synced)
        // Журнал гаджета тоже в базе
        val logSeq = db.dao().maxLogSeq("virtual") ?: 0
        assertTrue("журнал гаджета не сохранился: $logSeq", logSeq >= 20)

        // «Перезапуск приложения»: новый репозиторий, связи нет — всё видно из базы
        val t2 = VirtualTransport(backgroundScope, dev)
        val repo2 = ProtocolDeviceRepository(backgroundScope, t2, emptyList(), db.dao())
        advanceTimeBy(500)
        assertEquals(LinkState.DISCONNECTED, repo2.link.value)
        assertEquals(stored, repo2.track.value.size)
        assertNotNull("последнее состояние не восстановилось", repo2.status.value)
        org.junit.Assert.assertFalse("кэш после перезапуска не является живыми данными", repo2.statusFresh.value)
        assertNotNull(repo2.lastSeenMs.value)
        assertEquals(repo1.hikeStartMs.value, repo2.hikeStartMs.value)

        // Подключились снова — догружаем только недостающее
        advanceTimeBy(20_000)  // гаджет тем временем пишет дальше
        repo2.connect()
        advanceTimeBy(6_000)
        val received = repo2.stats.value.packetsIn
        val newLogs = dev.logCount - dev.firstLogAfter(logSeq)
        assertTrue("пришло $received пакетов — это почти вся история заново", received < 200 + newLogs)
        assertTrue("журнал пришёл заново: новых строк $newLogs", newLogs < 60)
        val all = db.dao().allGadgetLog().map { it.seq }
        assertEquals("дубли в журнале", all.size, all.toSet().size)
        val times = repo2.track.value.map { it.tsUtcMs }
        assertEquals("дубли", times.size, times.toSet().size)
        assertTrue(dev.pointCount - times.size in 0..1)
    }

    @Test
    fun incompleteUploadAfterTwoDaysResumesFromDurableCheckpoint() = runTest {
        val dao = db.dao()
        val gadget = OfflineGadget()
        val baseline = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        baseline.connect()
        advanceTimeBy(1_500)
        assertEquals(gadget.hike, dao.trackSyncThrough(gadget.key, gadget.hike))
        baseline.use(OfflineGadget("inactive"))
        advanceTimeBy(500)

        // Two days of critical-power logging, including a one-second wake delay.
        val expected = List(577) { gadget.hike + it * 301L }
        gadget.times = expected
        gadget.dropped = expected.subList(31, 535).toSet()
        val partial = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        partial.connect()
        advanceTimeBy(1_500)
        assertEquals(expected.last(), dao.points(gadget.key, gadget.hike).last().ts)
        assertEquals(gadget.hike, dao.trackSyncThrough(gadget.key, gadget.hike))
        assertTrue(chartBands(partial.track.value).any { it.label == "нет данных" })
        partial.use(OfflineGadget("inactive-partial"))
        advanceTimeBy(500)

        gadget.dropped = emptySet()
        val restored = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        restored.connect()
        advanceTimeBy(1_500)
        assertEquals(gadget.hike, gadget.requests.last())
        assertEquals(expected, dao.points(gadget.key, gadget.hike).map { it.ts })
        assertEquals(expected.last(), dao.trackSyncThrough(gadget.key, gadget.hike))
        assertTrue(chartBands(restored.track.value).none { it.label == "нет данных" })
    }

    @Test
    fun existingHistoryWithNoCheckpointIsFetchedAgainFromTheStart() = runTest {
        val dao = db.dao()
        val gadget = OfflineGadget()
        gadget.times = List(4) { gadget.hike + it * 1_800 }
        val newest = gadget.point(gadget.times.last())
        dao.putPoints(listOf(PointRow(gadget.key, gadget.hike, newest.timeUtc, Codec.encode(newest))))

        val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        repo.connect()
        advanceTimeBy(1_500)

        assertEquals(listOf(0L), gadget.requests)
        assertEquals(gadget.times, dao.points(gadget.key, gadget.hike).map { it.ts })
        assertEquals(gadget.times.last(), dao.trackSyncThrough(gadget.key, gadget.hike))
    }

    @Test
    fun altitudeNegotiationBackfillsOldCopiesAndThenResumesIncrementally() = runTest {
        val dao = db.dao()
        val gadget = OfflineGadget()
        gadget.times = listOf(gadget.hike, gadget.hike + 60)
        val old = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        old.connect()
        advanceTimeBy(1_500)
        assertTrue(!gadget.altitudeRequested)
        assertEquals(gadget.times.last(), dao.trackSyncThrough(gadget.key, gadget.hike))
        old.use(OfflineGadget("inactive"))
        advanceTimeBy(500)

        gadget.altitudeTrack = true
        val updated = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        updated.connect()
        advanceTimeBy(1_500)
        assertTrue(gadget.altitudeRequested)
        assertEquals(0L, gadget.requests.last())
        assertEquals(listOf(0.0, 42.0), updated.track.value.map { it.relativeAltitudeM })
        assertEquals(gadget.times.last(), dao.trackSyncThrough(gadget.key, gadget.hike))
        updated.use(OfflineGadget("inactive-again"))
        advanceTimeBy(500)

        val restored = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        advanceTimeBy(500)
        assertEquals(listOf(0.0, 42.0), restored.track.value.map { it.relativeAltitudeM })
        restored.connect()
        advanceTimeBy(1_500)
        assertEquals(gadget.times.last(), gadget.requests.last())
    }

    @Test
    fun lostMarkIsRetriedFromZeroEvenWhenNewestIsPresent() = runTest {
        val gadget = OfflineGadget().apply { loseMark = true }
        val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), db.dao())
        repo.connect()
        advanceTimeBy(2500)
        assertEquals(listOf(0L,0L), gadget.markRequests)
        assertEquals(listOf(1,2), db.dao().marks(gadget.key, gadget.hike).map { it.id })
    }

    @Test
    fun duplicatePointCannotHideAGapEvenWhenThePacketCountMatches() = runTest {
        val dao = db.dao()
        val gadget = OfflineGadget().apply { holdTrack = true; times = emptyList() }
        val h = gadget.hike
        dao.saveTrackSync(listOf(PointRow(gadget.key, h, h, Codec.encode(gadget.point(h)))),
            TrackSyncRow(gadget.key, h, h))
        val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        repo.connect()
        advanceTimeBy(300)
        // Missing h+1, the duplicate is not adjacent to the first copy.
        for (t in listOf(h, h+2, h+3, h+2)) gadget.emit(gadget.point(t))
        gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, 4))
        advanceTimeBy(300)
        assertEquals(h, dao.trackSyncThrough(gadget.key, h))
        assertEquals(listOf(h, h), gadget.requests)
        for (t in h..h+3) gadget.emit(gadget.point(t))
        gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, 4))
        advanceTimeBy(300)
        assertEquals(h + 3, dao.trackSyncThrough(gadget.key, h))
        assertEquals((h..h+3).toList(), dao.points(gadget.key, h).map { it.ts })
        assertTrue(!repo.stats.value.syncing)
    }

    @Test
    fun conflictingReplaysDoNotAdvanceAndReconnectFetchesTheMissingMiddle() = runTest {
        val dao = db.dao()
        val gadget = OfflineGadget().apply { holdTrack = true; times = emptyList() }
        val h = gadget.hike
        val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        repo.connect()
        advanceTimeBy(300)
        for (t in listOf(h + 2, h + 3)) {
            for (time in listOf(h, t, t)) gadget.emit(gadget.point(time))
            gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, 3))
            advanceTimeBy(300)
        }
        assertEquals(listOf(0L, 0L), gadget.requests)
        assertEquals(null, dao.trackSyncThrough(gadget.key, h))
        assertTrue(!repo.stats.value.syncing)
        repo.disconnect()
        advanceTimeBy(100)
        gadget.holdTrack = false
        gadget.times = (h..h+3).toList()
        repo.connect()
        advanceTimeBy(1500)
        assertEquals(listOf(0L, 0L, 0L), gadget.requests)
        assertEquals(gadget.times, dao.points(gadget.key, h).map { it.ts })
        assertEquals(h+3, dao.trackSyncThrough(gadget.key, h))
    }

    @Test
    fun sameSecondStepsAtShutdownAndManualAnchorNeedNoRetry() = runTest {
        val dao = db.dao()
        val gadget = OfflineGadget().apply { holdTrack = true; times = emptyList() }
        val h = gadget.hike
        val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        repo.connect()
        advanceTimeBy(300)
        gadget.emit(gadget.point(h).copy(startAnchor = true, lat = 60.0, lon = 30.0))
        gadget.emit(gadget.point(h))
        gadget.emit(gadget.point(h+5).copy(steps = 12))
        gadget.emit(gadget.point(h+5).copy(steps = 13))
        gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, 4))
        advanceTimeBy(300)
        assertEquals(listOf(0L), gadget.requests)
        assertEquals(h+5, dao.trackSyncThrough(gadget.key, h))
        val points = dao.points(gadget.key, h)
        assertEquals(2, points.size)
        assertTrue((Codec.decodeMsg(points.first().data) as PointMsg).startAnchor)
        assertEquals(13L, (Codec.decodeMsg(points.last().data) as PointMsg).steps)
    }

    @Test
    fun identicalShutdownSampleAndBackwardsClockCanBeConfirmedWithANewTail() = runTest {
        val dao = db.dao()
        val gadget = OfflineGadget().apply { holdTrack = true; times = emptyList() }
        val h = gadget.hike
        val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), dao)
        repo.connect()
        advanceTimeBy(300)
        val rows = listOf(h, h+5, h+5, h+3)
        for (batch in listOf(rows, rows + (h+6))) {
            for (time in batch) gadget.emit(gadget.point(time))
            gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, batch.size.toLong()))
            advanceTimeBy(300)
        }
        assertEquals(listOf(0L, 0L), gadget.requests)
        assertEquals(h+6, dao.trackSyncThrough(gadget.key, h))
        assertEquals(listOf(h, h+3, h+5, h+6), dao.points(gadget.key, h).map { it.ts })
        assertTrue(!repo.stats.value.syncing)
    }

    @Test
    fun unchangedIdenticalShutdownSampleCanBeConfirmedOnLegacyFirmware() = runTest {
        val gadget = OfflineGadget().apply { times = listOf(hike, hike + 2, hike + 2) }
        val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), db.dao())
        repo.connect()
        advanceTimeBy(1500)
        assertEquals(listOf(0L, 0L), gadget.requests)
        assertEquals(gadget.hike + 2, db.dao().trackSyncThrough(gadget.key, gadget.hike))
        assertTrue(!repo.stats.value.syncing)
    }

    @Test
    fun largeHistoryCoalescesPreviewsButSavesAllPointsAndPublishesTheTail() = runTest {
        val gadget = OfflineGadget()
        gadget.holdTrack = true
        gadget.times = List(10_000) { gadget.hike + it }
        val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), db.dao(),
            elapsedMs = { testScheduler.currentTime })
        repo.connect()
        advanceTimeBy(250)
        assertTrue(repo.stats.value.syncing)
        assertEquals(10_000, repo.track.value.size)
        val first = repo.track.value
        gadget.emit(gadget.point(gadget.hike + 10_000))
        advanceTimeBy(500)
        assertTrue(first === repo.track.value)
        advanceTimeBy(600)
        assertEquals(10_001, repo.track.value.size)
        gadget.emit(gadget.point(gadget.hike + 10_001))
        gadget.emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, 10_002))
        advanceTimeBy(200)
        assertTrue(!repo.stats.value.syncing)
        assertEquals(10_002, repo.track.value.size)
        assertEquals(10_002, db.dao().points(gadget.key, gadget.hike).size)
        assertEquals(gadget.hike + 10_001, db.dao().trackSyncThrough(gadget.key, gadget.hike))
    }

    private class OfflineGadget(override val key: String = "offline-test") : Transport {
        override val deviceName = "Offline gadget"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 1_024)
        val hike = 1_790_000_000L
        var times = listOf(hike)
        var dropped = emptySet<Long>()
        var altitudeTrack = false
        var altitudeRequested = false
        val requests = mutableListOf<Long>()
        val markRequests = mutableListOf<Long>()
        var loseMark = false
        var holdTrack = false

        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() {
            state.value = LinkState.DISCONNECTED
            altitudeRequested = false
        }

        fun point(time: Long) = PointMsg(time, null, null, 0, false, 0, null, null,
            20.0, 20.0, 50.0, 1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0)

        suspend fun emit(msg: DeviceMsg) {
            incoming.emit(Packet(Channel.EVENT, Codec.encode(msg)))
        }

        override suspend fun send(data: ByteArray): Boolean {
            when (val cmd = Codec.decodeCmd(data)) {
                Cmd.GetInfo -> emit(InfoMsg(0, 1, if (altitudeTrack) 34 else 33, 0, 20, 100, 90,
                    if (altitudeTrack) Proto.INFO_ALTITUDE_TRACK else 0, hike, emptyList()))
                is Cmd.Session -> altitudeRequested = cmd.includeAltitude
                is Cmd.SyncTrack -> {
                    requests += cmd.sinceUtc
                    val batch = times.filter { it >= cmd.sinceUtc }
                    for (time in batch) if (time !in dropped) {
                        val p = point(time)
                        emit(if (altitudeTrack && altitudeRequested)
                            p.copy(altitude = PointAltitude(if (time == hike) 0.0 else 42.0, 0.0, null, 0, 0, null))
                        else p)
                    }
                    if (!holdTrack) emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK, batch.size.toLong()))
                }
                is Cmd.SyncMarks -> if (loseMark) {
                    markRequests += cmd.sinceUtc
                    for (id in (if (markRequests.size == 1) 2 else 1)..2) {
                        emit(com.vabugeode.app.protocol.MarkMsg(id,hike+id,0,null,null,""))
                    }
                    emit(SyncDoneMsg(Proto.CMD_SYNC_MARKS, 2))
                } else emit(SyncDoneMsg(Proto.CMD_SYNC_MARKS, 0))
                is Cmd.SyncLog -> emit(SyncDoneMsg(Proto.CMD_SYNC_LOG, 0))
                else -> Unit
            }
            return true
        }
    }
}
