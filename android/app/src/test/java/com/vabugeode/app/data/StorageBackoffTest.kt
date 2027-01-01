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
class StorageBackoffTest {
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    private val dao get() = db.dao()
    @After fun close() = db.close()

    private val device = object : Transport {
        override val key = "device"
        override val deviceName = "test"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 32)
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray) = true
        suspend fun log(n: Int) = incoming.emit(Packet(Channel.EVENT,
            Codec.encode(LogMsg(n.toLong(), 100L + n, 1, 1, true, 1, "test"))))
    }

    private val attempts = mutableListOf<Long>()
    private var full = true

    private suspend fun TestScope.begin(): ProtocolDeviceRepository {
        val store = object : StoreDao by dao {
            override suspend fun putGadgetLog(rows: List<GadgetLogRow>) {
                attempts += testScheduler.currentTime
                if (full) throw SQLiteFullException("full")
                dao.putGadgetLog(rows)
            }
        }
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(), store,
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        device.log(1)
        runCurrent()
        return repo
    }

    @Test fun halfHourOfflinePreservesTheQueueWithoutAWriteEverySecond() = runTest {
        val repo = begin()
        repo.disconnect()
        runCurrent()
        advanceTimeBy(1_800_000)
        runCurrent()
        assertEquals(64, attempts.size)
        assertEquals(listOf(0L, 1000L, 3000L, 7000L, 15000L, 31000L), attempts.take(6))
        assertTrue(dao.allGadgetLog().isEmpty())
        full = false
        advanceTimeBy(30_001)
        assertEquals(listOf(1L), dao.allGadgetLog().map { it.seq })
        val recovered = attempts.size
        advanceTimeBy(60_000)
        assertEquals(recovered, attempts.size)
    }

    @Test fun reconnectInterruptsOfflineWaitAndRestoresNormalCadence() = runTest {
        val repo = begin()
        repo.disconnect()
        runCurrent()
        advanceTimeBy(40_000)
        full = false
        repo.connect()
        runCurrent()
        device.log(2)
        advanceTimeBy(1001)
        assertEquals(listOf(1L, 2L), dao.allGadgetLog().map { it.seq })
        device.log(3)
        advanceTimeBy(1001)
        assertEquals(listOf(1L, 2L, 3L), dao.allGadgetLog().map { it.seq })
    }

    @Test fun connectedRecoveryIsBoundedAndForcedFlushIsImmediate() = runTest {
        val repo = begin()
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(25, attempts.size)
        device.log(2)
        runCurrent()
        full = false
        repo.disconnect()
        runCurrent()
        assertEquals(120_000L, attempts.last())
        assertEquals(listOf(1L, 2L), dao.allGadgetLog().map { it.seq })
    }

    @Test fun activeStorageRecoversInAtMostFiveSecondsWithoutReconnect() = runTest {
        begin()
        advanceTimeBy(42_100)
        full = false
        device.log(2)
        advanceTimeBy(5_001)
        assertEquals(listOf(1L, 2L), dao.allGadgetLog().map { it.seq })
        device.log(3)
        advanceTimeBy(1001)
        assertEquals(listOf(1L, 2L, 3L), dao.allGadgetLog().map { it.seq })
    }
}
