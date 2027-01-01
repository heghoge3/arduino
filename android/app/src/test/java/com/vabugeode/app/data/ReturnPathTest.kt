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
@Config(sdk = [34])
class ReturnPathTest {
    private val key = HikeGoalKey("phone", 100)
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("back-route", 0)
    private val store = HikeGoals(prefs).apply { select(key) }
    private val start = Mark(START_MARK, 100000L, MarkType.TEXT, "Старт", 60.0, 30.0)
    private var time = 110000L
    private fun arrive() {
        val goal = store.plan.value.activeGoal!!
        store.accept(GoalFix(time, goal.lat, goal.lon))
        assertEquals(goal, store.plan.value.activeGoal)
        store.accept(GoalFix(time + 5000, goal.lat, goal.lon))
        time += 10000
    }
    private fun route(): HikeGoalPlan {
        val a = store.saveMark(key, 60.01, 30.01, "Мост")!!
        val b = store.saveMark(key, 60.02, 30.02, "Родник")!!
        val c = store.saveMark(key, 60.03, 30.03, "Лагерь")!!
        assertTrue(store.useMarks(key, listOf(a,b,c), true, GoalIcon.DIAMOND))
        repeat(3) { arrive() }
        return store.plan.value
    }
    @Test fun orderIsReversedAndStartComesLastAcrossRestart() {
        val before = route()
        assertTrue(before.clearPending)
        assertTrue(store.returnVia(before, start))
        val after = store.plan.value
        assertEquals(listOf("Лагерь", "Родник", "Мост", "Старт"), after.goals.map { it.name })
        assertEquals(listOf(true,false,false,false), after.goals.map { it.reached })
        assertFalse(after.clearPending)
        assertEquals(before.goals.reversed(), after.goals.dropLast(1).map { it.copy(reached = true) })
        assertEquals(before.savedMarks, after.savedMarks)
        assertEquals(after, HikeGoals(prefs).apply { select(key) }.plan.value)
        assertFalse(store.returnVia(before, start))
        for (next in listOf("Родник","Мост","Старт")) {
            assertEquals(next, store.plan.value.activeGoal?.name)
            arrive()
        }
        assertNull(store.plan.value.activeId)
        assertTrue(store.plan.value.clearPending)
        assertFalse(store.plan.value.canReturnVia(start))
    }

    @Test fun invalidStartsAndStalePreviewsLeaveEveryExistingPointUntouched() {
        val before = route()
        for (bad in listOf(start.copy(id = 9), start.copy(tsUtcMs = 101000), start.copy(lat = null),
            start.copy(lat = Double.NaN), start.copy(lat = 60.01, lon = 30.01))) {
            assertFalse(store.returnVia(before, bad))
            assertSame(before, store.plan.value)
        }
        assertFalse(before.copy(recovered = true).canReturnVia(start))
        store.deleteMark(key, start)
        assertFalse(store.returnVia(before, start))
        store.restoreMarks(key)
        store.move(key, before.goals.first().id, 1)
        assertFalse(store.returnVia(before, start))
        val changed = store.plan.value
        store.select(HikeGoalKey("other", key.hike))
        assertFalse(store.returnVia(changed, start))
        store.select(key)
        assertEquals(changed, store.plan.value)
    }

    @Test fun directReturnIsUnchangedWhenThereAreUnvisitedGoals() {
        assertFalse(store.plan.value.canReturnVia(start))
        store.add(key, 60.2, 30.3, GoalIcon.CIRCLE)
        arrive()
        assertFalse(store.plan.value.canReturnVia(start))
        store.add(key, 61.2, 31.3, GoalIcon.CIRCLE)
        val before = store.plan.value
        assertFalse(store.returnVia(before, start))
        assertSame(before, store.plan.value)
        assertTrue(store.useMarks(key, listOf(start), true, GoalIcon.CIRCLE))
        assertEquals(START_MARK, store.plan.value.activeGoal?.markId)
        assertEquals(before.goals, store.plan.value.goals.drop(1))
    }
}
