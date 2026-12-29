package com.vabugeode.app.data

import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class PersistRetryTest {
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    private val dao get() = db.dao()
    @After fun close() = db.close()

    private class Device : Transport {
        override val key = "device"
        override val deviceName = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 32)
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray) = true
        suspend fun emit(msg: DeviceMsg) = incoming.emit(Packet(Channel.EVENT, Codec.encode(msg)))
        suspend fun batch(n: Int) {
            emit(PointMsg(100L + n, null, null, 0, false, 0, null, null, 20.0, 20.0,
                50.0, 1000.0, null, null, 3200, 3, 0, null, 0, 0.0, 0.0))
            emit(MarkMsg(n, 100L + n, 0, null, null, "Ручей"))
            emit(LogMsg(n.toLong(), 100L + n, 1, 1, true, 1, "test"))
        }
    }

    private fun exercise(which: String) = runTest {
        val points = mutableListOf<List<Long>>()
        val marks = mutableListOf<List<Int>>()
        val logs = mutableListOf<List<Long>>()
        val store = object : StoreDao by dao {
            var full = true
            fun failAt(name: String) {
                if (full && which == name) throw SQLiteFullException("full")
            }
            override suspend fun putPoints(rows: List<PointRow>) {
                points += rows.map { it.ts }
                failAt("points")
                dao.putPoints(rows)
                failAt("uncertain")
            }
            override suspend fun putMarks(rows: List<MarkRow>) {
                marks += rows.map { it.id }
                failAt("marks")
                dao.putMarks(rows)
            }
            override suspend fun putGadgetLog(rows: List<GadgetLogRow>) {
                logs += rows.map { it.seq }
                failAt("logs")
                dao.putGadgetLog(rows)
            }
        }
        val device = Device()
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(), store,
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        device.emit(InfoMsg(0, 1, 21, 1, 10, 100, 90, 0, 100, emptyList()))
        runCurrent()
        device.batch(1)
        advanceTimeBy(1100)
        runCurrent()
        assertTrue(points.isNotEmpty())
        device.batch(2)
        store.full = false
        advanceTimeBy(2200)
        runCurrent()
        assertEquals(listOf(101L, 102L), dao.points(device.key, 100).map { it.ts })
        assertEquals(listOf(1, 2), dao.marks(device.key, 100).map { it.id })
        assertEquals(listOf(1L, 2L), dao.allGadgetLog().map { it.seq })
        assertEquals(if (which == "points" || which == "uncertain") listOf(101L, 102L) else listOf(102L),
            points.last())
        assertEquals(if (which == "logs") listOf(2) else listOf(1, 2), marks.last())
        assertEquals(listOf(1L, 2L), logs.last())
    }

    @Test fun failedPointsRetryTheWholeBatch() = exercise("points")
    @Test fun uncertainCommitIsStillRetried() = exercise("uncertain")
    @Test fun failedMarksDoNotRepeatSavedPoints() = exercise("marks")
    @Test fun failedLogsDoNotRepeatSavedPointsOrMarks() = exercise("logs")
}
