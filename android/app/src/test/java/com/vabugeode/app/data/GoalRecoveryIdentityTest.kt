package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class GoalRecoveryIdentityTest {
    private val key = HikeGoalKey("device", 7)
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("goal-recovery-id", 0)
    private fun open() = HikeGoals(prefs).apply { select(key) }
    private fun payload(json: String): HikeGoals {
        prefs.edit().putString(key.preferenceKey, json).putBoolean("clear/" + key.preferenceKey, true).commit()
        return open()
    }

    @Test fun noReadablePointOrOnlyPassedPointsAllowANewExplicitDestinationWithoutClearing() {
        for (raw in listOf("[null]", """[null,{"id":11,"lat":30,"lon":31,"icon":"CIRCLE","reached":true}]""")) {
            val store = payload(raw)
            assertTrue(store.plan.value.recovered)
            assertNull(store.plan.value.activeGoal)
            assertFalse(store.plan.value.clearPending)
            val next = store.saveMark(key, 50.0, 20.0, "Вернуться к мосту")!!
            assertTrue(open().plan.value.recovered)
            assertTrue(store.useMarks(key, listOf(next), true, GoalIcon.CIRCLE))
            val restored = open().plan.value
            assertEquals(next.id, restored.activeGoal?.markId)
            assertFalse(restored.recovered)
            assertFalse(restored.clearPending)
            assertEquals(raw, prefs.getString(key.recoveryKey, null))
            store.forget(key)
        }
    }

    @Test fun aSparseRecoveredListWithTheLastValidIdCanStillAcceptSeveralNewMarks() {
        val raw = """[{"id":2147483645,"lat":50,"lon":20,"icon":"CIRCLE","reached":true},
            {"id":1,"lat":49,"lon":21,"icon":"CIRCLE"},null]"""
        val store = payload(raw)
        val a = store.saveMark(key, 51.0, 20.0, "Вода")!!
        val b = store.saveMark(key, 52.0, 20.0, "Мост")!!
        val c = store.saveMark(key, 53.0, 20.0, "Залив")!!
        assertTrue(store.useMarks(key, listOf(a, b, c), true, GoalIcon.CIRCLE))
        val after = open().plan.value
        assertEquals(5, after.goals.size)
        assertEquals(5, after.goals.map { it.id }.toSet().size)
        assertEquals(a.id, after.activeGoal?.markId)
        assertEquals(listOf("Вода", "Мост", "Залив"), after.goals.take(3).map { it.name })
        assertFalse(after.recovered)
        assertEquals(raw, prefs.getString(key.recoveryKey, null))
    }

    @Test fun addingAfterTheLastValidIdNeverWritesAnUnreadablePoint() {
        val store = payload("""[{"id":2147483646,"lat":50,"lon":20,"icon":"CIRCLE"}]""")
        store.add(key, 61.0, 30.0, GoalIcon.DIAMOND)
        assertEquals(store.plan.value, open().plan.value)
        assertEquals(2, open().plan.value.goals.size)
    }
}
