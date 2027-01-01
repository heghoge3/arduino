package com.vabugeode.app.data

import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class DeletedSourceTest {
    private val key = HikeGoalKey("real", 777)
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("deleted-source", 0)
    private fun open() = HikeGoals(prefs).apply { select(key) }
    private val start = Mark(START_MARK, 777_000, MarkType.TEXT, "Старт", 50.03, 20.05)
    private val fork = Mark(42, 780_000, MarkType.TEXT, "Развилка", 49.999, 20.001)

    @Test fun delayedMixedSelectionCannotReinstateAHiddenSourceOrSwitchTheTarget() {
        for (pin in listOf(start, fork)) {
            val store = open()
            val active = store.saveMark(key, 51.0, 20.0, "Ручей")!!
            val pending = store.saveMark(key, 50.0, 21.0, "Мост")!!
            assertTrue(store.useMarks(key, listOf(active), true, GoalIcon.CIRCLE))
            store.deleteMark(key, pin)
            val before = store.plan.value
            assertFalse(store.useMarks(key, listOf(pending, pin), true, GoalIcon.DIAMOND))
            assertEquals(before, store.plan.value)
            val after = open()
            assertFalse(after.useMarks(key, listOf(pin), true, GoalIcon.CIRCLE))
            assertEquals(before, after.plan.value)
            after.restoreMarks(key)
            assertTrue(after.useMarks(key, listOf(pin), true, GoalIcon.CIRCLE))
            assertEquals(pin.id, after.plan.value.activeGoal?.markId)
            after.forget(key)
        }
    }

    @Test fun deletingActiveSourceDoesNotWithdrawAnApprovedGoalOrBlockAnotherRecord() {
        val store = open()
        assertTrue(store.useMarks(key, listOf(fork), true, GoalIcon.CIRCLE))
        val approved = store.plan.value.activeGoal
        store.deleteMark(key, fork)
        assertEquals(approved, store.plan.value.activeGoal)
        assertEquals(approved, open().plan.value.activeGoal)
        assertFalse(store.plan.value.clearPending)
        val later = fork.copy(tsUtcMs = 800_000)
        assertTrue(store.useMarks(key, listOf(later), true, GoalIcon.CIRCLE))
        assertEquals(1, store.plan.value.goals.size)
    }

    @Test fun equalCoordinatesDoNotMergeTwoDifferentMarksOrShareAnArrivalFix() {
        val store = open()
        val second = store.saveMark(key, fork.lat!!, fork.lon!!, "Источник")!!
        assertTrue(store.useMarks(key, listOf(fork, second), true, GoalIcon.CIRCLE))
        store.deleteMark(key, second)
        val after = open()
        assertEquals(listOf(42, second.id), after.plan.value.goals.map { it.markId })
        val a = GoalFix(1_000, checkNotNull(fork.lat), checkNotNull(fork.lon))
        val b = a.copy(timeMs = 2_000, lat = a.lat + .00001)
        after.accept(a)
        after.accept(b)
        assertEquals("Источник", after.plan.value.activeGoal?.name)
        after.accept(b)
        after.accept(a.copy(timeMs = 3_000))
        assertEquals("Источник", after.plan.value.activeGoal?.name)
        after.accept(b.copy(timeMs = 4_000))
        assertTrue(after.plan.value.goals.all { it.reached })
        assertTrue(after.plan.value.clearPending)
    }
}
