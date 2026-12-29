package com.vabugeode.app.data

import androidx.room.Room
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.store.StoreDb
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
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
class HikeSubmissionTest {
    private class Wire(val gadget: HikeLifecycleTest.Gadget = HikeLifecycleTest.Gadget()) : Transport by gadget {
        val gate = CompletableDeferred<Unit>()
        var queueBehindFind = false
        var lostWriteCallback = false
        var busy = 0

        override suspend fun send(data: ByteArray): Boolean = transmit(data, { true }, {})

        override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit) =
            transmit(data, allowed, submitted)

        private suspend fun transmit(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
            val command = Codec.decodeCmd(data)
            if (command == Cmd.Find && queueBehindFind) gate.await()
            if (command !is Cmd.HikeAction) return gadget.send(data)
            gate.await()
            if (!allowed() || busy-- > 0) return false
            submitted()
            gadget.send(data)
            return !lostWriteCallback
        }
    }

    private val wire = Wire()
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
        .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()

    @org.junit.After fun close() = db.close()

    private fun TestScope.ready(): ProtocolDeviceRepository {
        val repo = ProtocolDeviceRepository(backgroundScope, wire, emptyList(), db.dao(),
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repo.connect()
        runCurrent()
        assertTrue(repo.lifecycleFresh.value && repo.statusFresh.value)
        return repo
    }

    private suspend fun TestScope.canTryAgain(repo: ProtocolDeviceRepository) {
        assertEquals(0, wire.gadget.actions)
        assertFalse(repo.lifecyclePending.value)
        assertFalse(repo.hikeBusy.value)
        assertNull(db.dao().hikePending(wire.key))
        wire.gate.complete(Unit)
        wire.gadget.snapshot()
        runCurrent()
        assertTrue(repo.changeHike(HikeStateMsg.FINISH))
        assertEquals(1, wire.gadget.actions)
    }

    @Test fun expiredWhileWaitingForAnotherWriteDoesNotLeaveAPhantomPendingFinish() = runTest {
        val repo = ready()
        wire.queueBehindFind = true
        repo.findDevice()
        runCurrent()
        val finish = async { repo.changeHike(HikeStateMsg.FINISH) }
        runCurrent()
        assertNotNull(db.dao().hikePending(wire.key))
        advanceTimeBy(ProtocolDeviceRepository.STATUS_FRESH_MS)
        wire.gate.complete(Unit)
        assertFalse(finish.await())
        canTryAgain(repo)
    }

    @Test fun cancellationBeforeSubmissionReleasesTheIntentAndControls() = runTest {
        val repo = ready()
        val finish = async { repo.changeHike(HikeStateMsg.FINISH) }
        runCurrent()
        assertNotNull(db.dao().hikePending(wire.key))
        finish.cancelAndJoin()
        canTryAgain(repo)
    }

    @Test fun revisionChangeWhileWaitingOnGattPreventsEvenTheFirstWrite() = runTest {
        val repo = ready()
        val finish = async { repo.changeHike(HikeStateMsg.FINISH) }
        runCurrent()
        wire.gadget.life = wire.gadget.life.copy(revision = 8)
        wire.gadget.snapshot()
        runCurrent()
        wire.gate.complete(Unit)
        assertFalse(finish.await())
        canTryAgain(repo)
    }

    @Test fun correlatedDeviceReceiptStillConfirmsIfTheGattCallbackReportsFailure() = runTest {
        val repo = ready()
        wire.lostWriteCallback = true
        wire.gate.complete(Unit)
        assertTrue(repo.changeHike(HikeStateMsg.FINISH))
        assertEquals(1, wire.gadget.actions)
        assertEquals(HikeStateMsg.ENDED, repo.lifecycle.value?.phase)
        assertFalse(repo.lifecyclePending.value)
        assertNull(db.dao().hikePending(wire.key))
    }

    @Test fun temporaryBusyBeforeSubmissionRetriesWithoutDuplicatingTheOperation() = runTest {
        val repo = ready()
        wire.gate.complete(Unit)
        wire.busy = 2
        assertTrue(repo.changeHike(HikeStateMsg.FINISH))
        assertEquals(1, wire.gadget.actions)
        assertNull(db.dao().hikePending(wire.key))
    }

    @Test fun cancellationAfterSubmissionKeepsTheIntentUntilARealSnapshot() = runTest {
        val repo = ready()
        wire.gadget.loseReply = true
        wire.gate.complete(Unit)
        val finish = async { repo.changeHike(HikeStateMsg.FINISH) }
        runCurrent()
        assertEquals(1, wire.gadget.actions)
        finish.cancelAndJoin()
        assertTrue(repo.lifecyclePending.value)
        assertNotNull(db.dao().hikePending(wire.key))
        wire.gadget.snapshot()
        runCurrent()
        assertFalse(repo.lifecyclePending.value)
        assertNull(db.dao().hikePending(wire.key))
        assertEquals(1, wire.gadget.actions)
    }
}
