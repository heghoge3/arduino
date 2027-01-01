package com.vabugeode.app.data

import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.Channel
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Persist the phone plan and follow all the way through the real repository and wire codec. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TargetSyncTest {
    private val key = HikeGoalKey("A", 1000)
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("target-sync", 0)
    private val goals = HikeGoals(prefs)
    private val first = 60.0 to 30.0
    private val second = 59.0 to 31.0
    private val a = Radio("A")

    private class Radio(override val key: String) : Transport {
        override val deviceName = key
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 16)
        val writes = mutableListOf<Pair<Double, Double>?>()
        override fun connect() { state.value = LinkState.CONNECTED }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray): Boolean {
            val cmd = Codec.decodeCmd(data)
            if (cmd is Cmd.ActiveTarget) {
                assertEquals(1000L, cmd.hike)
                assertEquals(1L, cmd.revision)
                writes.add(cmd.position)
            }
            return true
        }
        fun packet(msg: DeviceMsg) {
            val channel = if (msg is StatusMsg) Channel.STATUS else Channel.EVENT
            assertTrue(incoming.tryEmit(Packet(channel, Codec.encode(msg))))
        }
        fun ready() {
            packet(InfoMsg(0, 1, 62, 1, 60, 4000, 3000, 0, 1000, emptyList()))
            packet(HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 1, 1000, 0, 0))
            packet(StatusMsg(
                1010, 2, Proto.F_RECORDING or Proto.F_SD_OK, 0, 0, 0, null, null, null, 0, 0,
                null, 0.0, 0.0, null, null, 0.0, 1013.0, null, null, 3800, 25.0, 75, 0, 10, 0.0, 12, 4.0, 1,
            ))
        }
        fun confirm() = packet(AckMsg(Proto.CMD_ACTIVE_TARGET, Proto.ACK_OK))
    }

    private fun TestScope.session(): ProtocolDeviceRepository {
        val repo = ProtocolDeviceRepository(backgroundScope, a, emptyList(), elapsedMs = { testScheduler.currentTime })
        goals.select(key)
        backgroundScope.launch { goals.followTargets(repo) }
        runCurrent(); repo.connect(); runCurrent()
        a.ready(); runCurrent()
        return repo
    }

    private fun add(position: Pair<Double, Double>) =
        goals.add(key, position.first, position.second, GoalIcon.CIRCLE)

    @Test fun rapidEditsWriteOnlyTheFinalDestinationAndNoRename() = runTest {
        session()
        add(first); add(second)
        advanceTimeBy(200)
        goals.move(key, 2, -1)
        advanceTimeBy(249)
        assertTrue(a.writes.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf(second), a.writes)
        a.confirm(); runCurrent()
        goals.rename(key, 2, "Озеро")
        goals.changeIcon(key, 2, GoalIcon.DIAMOND)
        advanceTimeBy(1000)
        assertEquals(listOf(second), a.writes)
        assertEquals(TargetState.SENT, goals.targetState.value)
    }

    @Test fun arrivalWhileWritingUsesTheMostRecentGoalAndClearsAfterFinalArrival() = runTest {
        session()
        add(first); add(second)
        advanceTimeBy(251)
        goals.accept(GoalFix(1000, 60.0, 30.0, 1))
        goals.accept(GoalFix(2000, 60.0, 30.0, 2)) // same GPS solution
        assertEquals(1, goals.plan.value.activeId)
        goals.accept(GoalFix(5000, 60.0, 30.0, 3))
        assertEquals(2, goals.plan.value.activeId)
        advanceTimeBy(300)
        assertEquals(listOf(first), a.writes)
        a.confirm(); advanceTimeBy(251)
        assertEquals(listOf(first, second), a.writes)
        a.confirm(); runCurrent()
        goals.accept(GoalFix(6000, 59.0, 31.0, 4))
        goals.accept(GoalFix(7000, 59.00001, 31.0, 5))
        advanceTimeBy(251)
        assertEquals(listOf(first, second, null), a.writes)
        assertTrue(goals.plan.value.clearPending)
        a.confirm(); runCurrent()
        assertFalse(goals.plan.value.clearPending)
        assertEquals(TargetState.NONE, goals.targetState.value)
    }

    @Test fun pendingClearNeverCrossesToAnotherDeviceWithTheSameHikeNumber() = runTest {
        val repo = session()
        add(first); advanceTimeBy(251)
        a.confirm(); runCurrent()
        goals.remove(key, 1)
        advanceTimeBy(251)
        assertEquals(listOf(first, null), a.writes)
        val b = Radio("B")
        repo.use(b); runCurrent(); repo.connect(); runCurrent()
        b.ready(); a.confirm(); advanceTimeBy(500)
        goals.select(key.copy(device = b.key))
        advanceTimeBy(500)
        assertTrue(b.writes.isEmpty())
        assertTrue(HikeGoals(prefs).apply { select(key) }.plan.value.clearPending)
        goals.select(key)
        repo.use(a); runCurrent(); repo.connect(); runCurrent()
        a.ready(); advanceTimeBy(251)
        assertEquals(listOf(first, null, null), a.writes)
        a.confirm(); runCurrent()
        assertFalse(HikeGoals(prefs).apply { select(key) }.plan.value.clearPending)
    }

    @Test fun anOldAckCannotReplaceTheWaitingHintOrConfirmANewSelection() = runTest {
        val repo = session()
        add(first); add(second)
        advanceTimeBy(251)
        assertEquals(listOf(first), a.writes)
        goals.navigateTo(key, 2)
        repo.foreground = false; runCurrent()
        assertEquals(TargetState.WAITING, goals.targetState.value)
        a.confirm(); runCurrent()
        assertEquals(TargetState.WAITING, goals.targetState.value)
        repo.foreground = true; advanceTimeBy(251)
        assertEquals(listOf(first, second), a.writes)
        assertEquals(TargetState.SENDING, goals.targetState.value)
        a.confirm(); runCurrent()
        assertEquals(TargetState.SENT, goals.targetState.value)
    }

    @Test fun hidingTheAppDuringDebounceSendsOnlyTheLastSelectionOnReturn() = runTest {
        val repo = session()
        add(first); advanceTimeBy(200)
        repo.foreground = false
        add(second); goals.navigateTo(key, 2)
        advanceTimeBy(800)
        assertTrue(a.writes.isEmpty())
        repo.foreground = true
        advanceTimeBy(251)
        assertEquals(listOf(second), a.writes)
        a.confirm(); runCurrent()
        repo.foreground = false; runCurrent()
        repo.foreground = true; advanceTimeBy(300)
        assertEquals(listOf(second), a.writes)
    }

    private val partial = """[null,{"id":2,"lat":59,"lon":31,"icon":"CIRCLE"}]"""

    @Test fun recoveredRouteWaitsForAnExplicitChoiceEvenAfterAnEditAndRestart() = runTest {
        prefs.edit().putString(key.preferenceKey, partial).commit()
        session()
        advanceTimeBy(251)
        assertTrue(a.writes.isEmpty())
        assertNull(goals.plan.value.activeId)
        assertEquals(TargetState.NONE, goals.targetState.value)
        goals.rename(key, 2, "Озеро")
        goals.select(null)
        goals.select(key)
        goals.navigateTo(key, 77)
        advanceTimeBy(500)
        assertTrue(goals.plan.value.recovered)
        assertTrue(a.writes.isEmpty())
        goals.navigateTo(key, 2) // already first in the readable part
        advanceTimeBy(251)
        assertEquals(listOf(second), a.writes)
        a.confirm(); runCurrent()
        assertEquals(TargetState.SENT, goals.targetState.value)
        val restored = HikeGoals(prefs).apply { select(key) }.plan.value
        assertFalse(restored.recovered)
        assertEquals(2, restored.activeId)
        assertEquals("Озеро", restored.goals.single().name)
        assertEquals(partial, prefs.getString(key.recoveryKey, null))
    }

    @Test fun fixesAtTheLastReadablePointCannotClearTheDeviceDestination() = runTest {
        prefs.edit().putString(key.preferenceKey, partial).putBoolean("clear/" + key.preferenceKey, true).commit()
        session()
        goals.accept(GoalFix(1000, 59.0, 31.0, 1))
        goals.accept(GoalFix(2000, 59.00001, 31.0, 2))
        advanceTimeBy(251)
        assertTrue(a.writes.isEmpty())
        assertFalse(goals.plan.value.goals.single().reached)
        assertFalse(goals.plan.value.clearPending)
    }

    @Test fun removingTheLastReadablePointCannotCancelTheInstrumentTarget() = runTest {
        prefs.edit().putString(key.preferenceKey, partial).commit()
        session()
        goals.remove(key, 2)
        advanceTimeBy(251)
        assertTrue(a.writes.isEmpty())
        assertFalse(goals.plan.value.clearPending)
        assertTrue(HikeGoals(prefs).apply { select(key) }.plan.value.recovered)
        goals.forget(key)
        assertTrue(prefs.all.keys.none { it.endsWith(key.preferenceKey) })
    }

    @Test fun explicitChoiceFromMarksResumesTheRecoveredRouteAtTheChosenMark() = runTest {
        prefs.edit().putString(key.preferenceKey, partial).commit()
        session()
        val point = goals.saveMark(key, first.first, first.second, "Выход")!!
        assertTrue(goals.useMarks(key, listOf(point), true, GoalIcon.CIRCLE))
        advanceTimeBy(251)
        assertEquals(listOf(first), a.writes)
        assertEquals(point.id, goals.plan.value.goals.first().markId)
        assertFalse(goals.plan.value.recovered)
        assertEquals(2, goals.plan.value.goals.size)
        a.confirm(); runCurrent()
        assertEquals(TargetState.SENT, goals.targetState.value)
    }
}
