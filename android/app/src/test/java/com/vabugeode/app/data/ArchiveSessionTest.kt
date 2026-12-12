package com.vabugeode.app.data

import androidx.room.Room
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.transport.VirtualTransport
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.zip.CRC32

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class ArchiveSessionTest {
    private lateinit var db: StoreDb
    private val dao get() = db.dao()
    private val device = "polimer"
    private val hike = 1790000000L
    private var kind = 1
    private var broken = false
    private var loseAck = false
    private var verified = 0
    private var deleted = 0
    private var arrivals = 0
    private val starts = mutableListOf<Int>()
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    @After fun close() = db.close()

    private suspend fun sync() {
        lateinit var session: ArchiveSession
        fun emit(bytes: ByteArray) = session.receive(ArchiveWire.reply(bytes)!!)
        session = ArchiveSession(dao, device, send={ bytes ->
            val r = ArchiveWire.parseRequest(bytes)!!
            when (r.op) {
                1 -> emit(if (r.hike == 0L && kind != 0) ArchiveWire.entry(r.token, hike, kind, hike+3600, 7, 33, 1)
                    else ArchiveWire.entry(r.token, 0, 0))
                2 -> {
                    val start = r.arg.toInt()
                    starts += start
                    val count = minOf(32, 34-start)
                    val crc = CRC32()
                    repeat(count) {
                        val index = start+it
                        val raw = Codec.encode(if (index==33) MarkMsg(5,hike+1,0,null,null,"точка")
                            else PointMsg(hike+index,null,null,0,false,0,null,null,20.0,20.0,50.0,1000.0,
                                null,null,3200,3,0,null,0,0.0,0.0))
                        crc.update(raw)
                        emit(ArchiveWire.record(r.token,hike,index,raw))
                    }
                    emit(ArchiveWire.end(r.token,hike,start,count,if (broken && start>0) 0 else crc.value))
                }
                4 -> {
                    assertEquals(33,dao.points(device,hike).size)
                    assertEquals(1,dao.marks(device,hike).size)
                    assertTrue(dao.archive(device,hike)!!.complete)
                    verified++
                    if (loseAck) return@ArchiveSession false
                    emit(ArchiveWire.status(4,r.token,hike,0))
                }
                5 -> {
                    assertEquals(7L,r.arg)
                    deleted++
                    emit(ArchiveWire.status(5,r.token,hike,0))
                }
            }
            true
        },progress={},deleted={ dao.confirmDeletion(device,it) },imported={ arrivals++ })
        session.run(null)
    }

    @Test fun brokenPageResumesAndAckLossDoesNotRepeatImport() = runTest {
        broken=true
        sync()
        assertTrue(dao.points(device,hike).isEmpty())
        assertEquals(32,dao.stagedCount(device,hike))
        assertEquals(0,verified)
        broken=false
        loseAck=true
        sync()
        assertEquals(1,arrivals)
        assertFalse(dao.archive(device,hike)!!.acknowledged)
        loseAck=false
        val before=starts.size
        sync()
        assertTrue(dao.archive(device,hike)!!.acknowledged)
        assertEquals(1,starts.count { it==0 })
        assertEquals(before,starts.size)
        assertEquals(1,arrivals)
    }

    @Test fun missingOrEvictedIsSafeAndExplicitDeletionPropagates() = runTest {
        sync()
        dao.includeAchievementHike(device,hike)
        for (state in listOf(0,3)) {
            kind=state
            sync()
            assertEquals(33,dao.points(device,hike).size)
        }
        kind=2
        sync()
        assertTrue(dao.points(device,hike).isEmpty())
        assertFalse(dao.isAchievementHike(device,hike))
        assertTrue(dao.deletedForBackup(device,hike))
        kind=1
        sync()
        assertEquals(1,arrivals)
    }

    @Test fun cancelAndDeleteAfterEvictionAreDeviceScoped() = runTest {
        sync()
        kind=3
        val row=DeletionRow(device,hike,false,false)
        dao.queueDeletion(row)
        dao.queueDeletion(row.copy(device="other"))
        dao.cancelDeletion(device,hike)
        sync()
        assertEquals(0,deleted)
        dao.queueDeletion(row)
        sync()
        assertEquals(1,deleted)
        assertTrue(dao.deletion(device,hike)!!.deleted)
        assertFalse(dao.deletion("other",hike)!!.deleted)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun offlineFinishImportsBehindNewActiveHikeThenDeletesOnReconnect() = runTest {
        val dev = DemoDevice(backgroundScope)
        dev.restart(historyMin=12, live=false)
        assertTrue(dev.shutdown(finish=true))
        val old = dev.lifecycle.value
        val expected = dev.recorded().first.map { it.timeUtc }.distinct().sorted()
        dev.reboot()
        assertEquals(Proto.ACK_OK,dev.handle(Cmd.HikeAction(HikeStateMsg.START,old.hike,old.revision,old.revision)))
        val active = dev.lifecycle.value
        val transport = VirtualTransport(backgroundScope,dev)
        val repo = ProtocolDeviceRepository(backgroundScope,transport,emptyList(),dao)
        repo.connect()
        advanceTimeBy(8000)
        assertEquals(active.hike,repo.lifecycle.value?.hike)
        assertEquals(expected,dao.points(transport.key,old.hike).map { it.ts })
        assertTrue(dao.archive(transport.key,old.hike)?.acknowledged==true)
        repo.disconnect()
        advanceTimeBy(1000)
        dao.queueDeletion(DeletionRow(transport.key,old.hike,false,false))
        repo.connect()
        advanceTimeBy(8000)
        assertTrue(dao.deletion(transport.key,old.hike)?.deleted==true)
        assertTrue(dao.points(transport.key,old.hike).isEmpty())
        assertNull(dev.archivedEnd(old.hike))
        assertEquals(active.hike,repo.lifecycle.value?.hike)
    }
}
