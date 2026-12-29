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
class GoalSourceAliasTest {
    private val key = HikeGoalKey("device", 7)
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("goal-source-alias", 0)
    private fun open() = HikeGoals(prefs).apply { select(key) }
    private val raw = """[{"id":11,"lat":50,"lon":20,"icon":"CIRCLE","mark":42,"name":"Мост"},
        {"id":25,"lat":51,"lon":21,"icon":"CIRCLE","mark":42,"name":"Родник"}]"""
    private val pin = Mark(42, 8_000, MarkType.TEXT, "Маяк", 52.0, 22.0)

    @Test fun conflictingReferencesCannotAutomaticallySendAnAmbiguousDestination() {
        prefs.edit().putString(key.preferenceKey, raw).commit()
        val store = open()
        val read = store.plan.value
        assertTrue(read.recovered)
        assertNull(read.activeGoal)
        assertFalse(read.clearPending)
        assertEquals(listOf(11, 25), read.goals.map { it.id })
        store.rename(key, 25, "Вода")
        assertTrue(open().plan.value.recovered)
        assertEquals(raw, prefs.getString(key.recoveryKey, null))
        store.navigateTo(key, 25)
        assertEquals(51.0, open().plan.value.activeGoal!!.lat, 0.0)
    }

    @Test fun explicitlySelectingARealPinDoesNotSilentlyDeletePointsWithConflictingLinks() {
        prefs.edit().putString(key.preferenceKey, raw).commit()
        val store = open()
        assertTrue(store.useMarks(key, listOf(pin), true, GoalIcon.CIRCLE))
        val after = open().plan.value
        assertEquals(listOf("Маяк", "Мост", "Родник"), after.goals.map { it.name })
        assertEquals(listOf(52.0, 50.0, 51.0), after.goals.map { it.lat })
        assertFalse(after.recovered)
        assertEquals(pin.id, after.activeGoal?.markId)
        assertEquals(raw, prefs.getString(key.recoveryKey, null))
    }
}
