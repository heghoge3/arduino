package com.vabugeode.app.demo

import androidx.room.Room
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.store.StoreDb
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.transport.VirtualTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmulatorIsolationTest {
    @Test fun activeEmulatorRecordsOnlyUnderVirtualKeyAcrossSourceChanges() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        try {
            val dao = db.dao()
            val device = DemoDevice(backgroundScope, uptimeMs = { testScheduler.currentTime })
            val emulator = VirtualTransport(backgroundScope, device)
            val radio = object : Transport {
                override val key = "test-real"
                override val deviceName = "radio"
                override val state = MutableStateFlow(LinkState.DISCONNECTED)
                override val incoming = MutableSharedFlow<Packet>()
                override fun connect() { state.value = LinkState.CONNECTED }
                override fun disconnect() { state.value = LinkState.DISCONNECTED }
                override suspend fun send(data: ByteArray) = true
            }
            val repo = ProtocolDeviceRepository(backgroundScope, emulator, emptyList(), dao, elapsedMs = { testScheduler.currentTime })
            repo.connect()
            advanceTimeBy(5_000)
            runCurrent()
            assertTrue(repo.changeHike(HikeStateMsg.START))
            advanceTimeBy(7_000)
            runCurrent()
            val hike = device.lifecycle.value.hike
            val before = dao.points(VIRTUAL_ID, hike).size
            assertTrue(before > 0)
            device.setSelected(false)
            repo.use(radio)
            repo.connect()
            advanceTimeBy(30_000)
            runCurrent()
            val hidden = dao.points(VIRTUAL_ID, hike).size
            assertTrue(device.pointCount > hidden)
            assertTrue(dao.points(radio.key, hike).isEmpty())
            assertTrue(dao.marks(radio.key, hike).isEmpty())
            assertNull(dao.latestHikeState(radio.key))
            assertNull(repo.hikeStartMs.value)
            device.setSelected(true)
            repo.use(emulator)
            repo.connect()
            advanceTimeBy(15_000)
            runCurrent()
            val after = dao.points(VIRTUAL_ID, hike).size
            assertTrue(after > hidden)
            assertTrue(dao.points(radio.key, hike).isEmpty())
            assertNull(dao.latestHikeState(radio.key))
        } finally {
            db.close()
        }
    }
}
