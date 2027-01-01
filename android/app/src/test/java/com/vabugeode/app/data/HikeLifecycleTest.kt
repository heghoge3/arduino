package com.vabugeode.app.data

import androidx.room.Room
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import com.vabugeode.app.transport.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class HikeLifecycleTest {
    class Gadget : Transport {
        override val key="lifecycle"
        override val deviceName="test"
        override val state=MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming=MutableSharedFlow<Packet>(extraBufferCapacity=100)
        var life=HikeStateMsg(HikeStateMsg.ACTIVE,255,7,100,0,0)
        var failSave=false
        var loseReply=false
        var actions=0
        var alertMask=0
        private var statusSeq=0
        var alertAcks=0
        var trackRequests=0
        var holdLog=false
        var patch=21
        val commands = mutableListOf<Cmd>()
        var endedAt=200L
        override fun connect() { state.value=LinkState.CONNECTED }
        override fun disconnect() { state.value=LinkState.DISCONNECTED }
        suspend fun emit(m: DeviceMsg) { incoming.emit(Packet(Channel.EVENT,Codec.encode(m))) }
        suspend fun snapshot() {
            emit(InfoMsg(0,1,patch,1,10,100,90,0,life.hike,emptyList()))
            emit(life.copy(result=255))
            val hex=Regex("\"status\": \"([0-9a-f]+)\"").find(File("../../docs/protocol_vectors.json").readText())!!.groupValues[1]
            val status=Codec.decodeMsg(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) as StatusMsg
            emit(status.copy(seq=statusSeq++ and 0xffff,alerts=alertMask,flags=if(life.phase==1) Proto.F_RECORDING else 0))
        }
        override suspend fun send(data: ByteArray): Boolean {
            when (val c=Codec.decodeCmd(data).also(commands::add)) {
                is Cmd.AckAlert -> alertAcks++
                Cmd.GetInfo -> snapshot()
                is Cmd.SyncTrack -> {
                    trackRequests++
                    emit(SyncDoneMsg(Proto.CMD_SYNC_TRACK,0))
                }
                is Cmd.SyncMarks -> emit(SyncDoneMsg(Proto.CMD_SYNC_MARKS,0))
                is Cmd.SyncLog -> if (!holdLog) emit(SyncDoneMsg(Proto.CMD_SYNC_LOG,0))
                is Cmd.HikeAction -> {
                    actions++
                    val ok=!failSave && c.expectedHike==life.hike && c.revision==life.revision
                    if (ok) life=life.copy(phase=if(c.action==2) 3 else 1,
                        hike=if(c.action==1) life.hike+1 else life.hike,
                        revision=life.revision+1,endedAt=if(c.action==2) endedAt else 0,operation=c.operation)
                    if (!loseReply) {
                        snapshot() // the device sends INFO and a snapshot before the correlated result
                        emit(life.copy(result=if(ok) Proto.ACK_OK else Proto.ACK_BUSY,operation=c.operation))
                    }
                }
                else -> {}
            }
            return true
        }
    }

    @Test fun finishDuringLogKeepsOneFinishAndChecksTheTail() = runTest {
        val device = Gadget().apply { patch = 51; holdLog = true }
        val repo = ProtocolDeviceRepository(backgroundScope, device, emptyList(),
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        val commands = device.commands
        val status = commands.indexOfFirst { it is Cmd.Session && it.statusOnly && !it.live }
        val track = commands.indexOfFirst { it is Cmd.SyncTrack }
        val live = commands.indexOfFirst { it is Cmd.Session && it.live }
        val log = commands.indexOfFirst { it is Cmd.SyncLog }
        assertTrue(status >= 0 && status < track && track < live && live < log)
        for (i in 1L..8L) device.emit(LogMsg(i, 1000, 1, 0, true, 1, "test"))
        runCurrent()
        assertEquals(TransferStage.LOG, repo.transfer.value?.stage)
        assertTrue(repo.changeHike(HikeStateMsg.FINISH))
        runCurrent()
        assertEquals(1, device.actions)
        assertEquals(2, device.trackRequests)
        assertEquals(HikeStateMsg.ENDED, repo.lifecycle.value?.phase)
        device.emit(SyncDoneMsg(Proto.CMD_SYNC_LOG, 8))
        runCurrent()
        assertFalse(repo.stats.value.syncing)
        assertNull(repo.transfer.value)
        assertEquals(1, commands.filterIsInstance<Cmd.SyncLog>().size)
    }

    @Test fun receivingStatusNeverAcknowledgesDeviceAlerts() = runTest {
        val g = Gadget().apply { alertMask = Proto.AL_SD_ERROR or Proto.AL_LOW_BATT }
        val repo = ProtocolDeviceRepository(backgroundScope, g, emptyList())
        runCurrent()
        repo.connect()
        runCurrent()
        assertEquals(g.alertMask, repo.status.value!!.alerts)
        repo.foreground = false
        g.alertMask = Proto.AL_CRIT_BATT
        g.snapshot()
        runCurrent()
        repo.foreground = true
        g.snapshot()
        runCurrent()
        assertEquals(g.alertMask, repo.status.value!!.alerts)
        assertEquals(0, g.alertAcks)
    }

    @Test fun fastReconnectReconcilesLostReplyWithoutWaitingOrRepeating() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        try {
            val g = Gadget().apply { loseReply = true }
            val repo = ProtocolDeviceRepository(backgroundScope, g, emptyList(), db.dao(),
                elapsedMs = { testScheduler.currentTime })
            runCurrent()
            repo.connect()
            runCurrent()
            val finish = async { repo.changeHike(HikeStateMsg.FINISH) }
            runCurrent()
            assertTrue(repo.hikeBusy.value)
            repo.disconnect()
            runCurrent()
            assertTrue(finish.isCompleted)
            assertFalse(finish.await())
            assertTrue(repo.lifecyclePending.value)
            assertNotNull(db.dao().hikePending(g.key))
            repo.connect()
            runCurrent()
            assertEquals(HikeStateMsg.ENDED, repo.lifecycle.value!!.phase)
            assertTrue(repo.lifecycleFresh.value)
            assertFalse(repo.lifecyclePending.value)
            assertNull(db.dao().hikePending(g.key))
            assertEquals(1, g.actions)
            g.loseReply = false
            assertTrue(repo.changeHike(HikeStateMsg.START))
            assertEquals(2, g.actions)
            repo.disconnect()
            runCurrent()
        } finally { db.close() }
    }

    @Test fun finishIsConfirmedAndDoesNotCreateANewHike()=runTest {
        val g=Gadget(); val r=ProtocolDeviceRepository(backgroundScope,g,emptyList(),elapsedMs={testScheduler.currentTime})
        runCurrent(); r.connect(); runCurrent()
        assertTrue(r.changeHike(HikeStateMsg.FINISH)); runCurrent()
        assertEquals(100L,r.lifecycle.value!!.hike)
        assertEquals(HikeStateMsg.ENDED,r.lifecycle.value!!.phase)
        assertFalse(r.lifecyclePending.value)
        r.disconnect(); runCurrent(); r.connect(); runCurrent()
        assertEquals(HikeStateMsg.ENDED,r.lifecycle.value!!.phase)
        assertEquals(1,g.actions)
        assertTrue(r.changeHike(HikeStateMsg.START)); runCurrent()
        assertEquals(101L,r.lifecycle.value!!.hike)
    }

    @Test fun deviceFinishIsSavedWhileConnected() = checkDeviceFinish(offline = false)

    @Test fun deviceFinishIsSavedAfterReconnect() = checkDeviceFinish(offline = true)

    private fun checkDeviceFinish(offline: Boolean) = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        try {
            val gadget = Gadget()
            val repo = ProtocolDeviceRepository(backgroundScope, gadget, emptyList(), db.dao(),
                elapsedMs = { testScheduler.currentTime })
            runCurrent()
            repo.connect()
            runCurrent()
            val before = gadget.trackRequests
            if (offline) {
                repo.disconnect()
                runCurrent()
            }
            gadget.life = gadget.life.copy(phase = HikeStateMsg.ENDED, endedAt = 200, revision = 8, operation = 44)
            if (offline) repo.connect() else gadget.snapshot()
            runCurrent()
            assertEquals(gadget.life, repo.lifecycle.value)
            assertTrue(repo.lifecycleFresh.value)
            assertEquals(gadget.life, Codec.decodeMsg(db.dao().latestHikeState(gadget.key)!!.data))
            assertTrue(gadget.trackRequests > before)
            assertEquals(0, gadget.actions)
            repo.disconnect()
            runCurrent()
        } finally { db.close() }
    }

    @Test fun saveFailureAndStaleDialogNeverReportCompletion()=runTest {
        val g=Gadget(); val r=ProtocolDeviceRepository(backgroundScope,g,emptyList(),elapsedMs={testScheduler.currentTime})
        runCurrent(); r.connect(); runCurrent()
        val old=r.lifecycle.value
        g.failSave=true
        assertFalse(r.changeHike(HikeStateMsg.FINISH))
        assertEquals(HikeStateMsg.ACTIVE,r.lifecycle.value!!.phase)
        g.life=g.life.copy(hike=101,revision=9); g.snapshot(); runCurrent()
        val count=g.actions
        assertFalse(r.changeHike(HikeStateMsg.FINISH,old))
        assertEquals(count,g.actions)
        // Corrupted storage cannot report its former revision; the error must still be visible.
        g.emit(HikeStateMsg(HikeStateMsg.ERROR,255,1,0,0,0)); runCurrent()
        assertEquals(HikeStateMsg.ERROR,r.lifecycle.value!!.phase)
    }

    @Test fun lostReplySurvivesAppRestartAndIsReconciledWithoutResend()=runTest {
        val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor {it.run()}.setTransactionExecutor {it.run()}.build()
        try {
            val g=Gadget(); val r=ProtocolDeviceRepository(backgroundScope,g,emptyList(),db.dao(),elapsedMs={testScheduler.currentTime})
            runCurrent(); r.connect(); runCurrent(); g.loseReply=true
            assertFalse(r.changeHike(HikeStateMsg.FINISH))
            assertTrue(r.lifecyclePending.value)
            assertNotNull(db.dao().hikePending(g.key))
            assertEquals(HikeStateMsg.ENDED,g.life.phase) // committed device result; phone does not assume it
            r.disconnect(); runCurrent()
            val t=Gadget().also { it.life=g.life }
            val restored=ProtocolDeviceRepository(backgroundScope,t,emptyList(),db.dao(),elapsedMs={testScheduler.currentTime})
            runCurrent(); assertTrue(restored.lifecyclePending.value)
            restored.connect(); runCurrent()
            assertEquals(HikeStateMsg.ENDED,restored.lifecycle.value!!.phase)
            assertFalse(restored.lifecyclePending.value)
            assertNull(db.dao().hikePending(t.key)); assertEquals(0,t.actions)
            restored.disconnect(); runCurrent()
            val offline=ProtocolDeviceRepository(backgroundScope,Gadget(),emptyList(),db.dao())
            runCurrent(); assertEquals(HikeStateMsg.ENDED,offline.lifecycle.value!!.phase)
            assertFalse(offline.lifecycleFresh.value)
        } finally { db.close() }
    }

    @Test fun archivedCompletionDoesNotReplaceCurrentDeviceState()=runTest {
        val g=Gadget(); val r=ProtocolDeviceRepository(backgroundScope,g,emptyList(),elapsedMs={testScheduler.currentTime})
        runCurrent(); r.connect(); runCurrent()
        g.emit(HikeStateMsg(3,254,3,99,120,12)); runCurrent()
        assertEquals(100L,r.lifecycle.value!!.hike)
        assertEquals(HikeStateMsg.ACTIVE,r.lifecycle.value!!.phase)
    }

    @Test fun firmwareAndAndroidUseTheSameWireBytes() {
        val command=Cmd.HikeAction(2,100,7,44)
        val expected="021c0264000000070000002c000000".chunked(2).map {it.toInt(16).toByte()}.toByteArray()
        assertArrayEquals(expected,Codec.encode(command)); assertEquals(command,Codec.decodeCmd(expected))
        val message=HikeStateMsg(3,255,8,100,200,44)
        val bytes="020b03ff0800000064000000c80000002c000000".chunked(2).map {it.toInt(16).toByte()}.toByteArray()
        assertArrayEquals(bytes,Codec.encode(message)); assertEquals(message,Codec.decodeMsg(bytes))
        for (n in 2 until bytes.size) {
            try { Codec.decodeMsg(bytes.copyOf(n)); fail("accepted truncated packet") }
            catch (_:ProtocolException) {}
        }
    }
}
