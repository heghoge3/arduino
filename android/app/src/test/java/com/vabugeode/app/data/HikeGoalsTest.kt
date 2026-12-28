package com.vabugeode.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HikeGoalsTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("hike-goals-test", 0)
    private val key = HikeGoalKey("device", 123)

    @Test fun clearSurvivesDisconnectOnlyAfterTheLastActiveGoalIsRemoved() {
        val store = HikeGoals(prefs)
        val session = key.copy(hike = 812)
        store.select(session)
        assertFalse(store.plan.value.clearPending)
        store.add(session, 59.0, 30.0, GoalIcon.CIRCLE)
        store.remove(session, 1)
        val restored = HikeGoals(prefs)
        restored.select(session)
        assertTrue(restored.plan.value.clearPending)
        restored.cleared(key)
        assertTrue(restored.plan.value.clearPending)
        restored.cleared(session)
        assertFalse(restored.plan.value.clearPending)
    }

    @Test
    fun planPersistsOrderIconAndProgressForOnlyItsHike() {
        val store = HikeGoals(prefs)
        store.select(key)
        store.add(key, 60.1, 30.5, GoalIcon.CIRCLE)
        store.add(key, 60.2, 30.6, GoalIcon.CIRCLE)
        store.move(key, 2, -1)
        store.changeIcon(key, 2, GoalIcon.DIAMOND)
        assertEquals(2, store.plan.value.activeId)
        store.accept(GoalFix(1_000, 60.2, 30.6))
        store.accept(GoalFix(2_000, 60.20001, 30.6))
        assertEquals(1, store.plan.value.activeId)

        val restored = HikeGoals(prefs)
        restored.select(key)
        assertEquals(listOf(2, 1), restored.plan.value.goals.map { it.id })
        assertEquals(GoalIcon.DIAMOND, restored.plan.value.goals.first().icon)
        assertTrue(restored.plan.value.goals.first().reached)
        restored.select(key.copy(hike = 124))
        assertTrue(restored.plan.value.goals.isEmpty())
        restored.select(key.copy(device = "other"))
        assertTrue(restored.plan.value.goals.isEmpty())
        restored.select(key)
        assertEquals(1, restored.plan.value.activeId)
    }

    @Test
    fun olderFixAndReplayCannotConfirmArrival() {
        val store = HikeGoals(prefs)
        store.select(key)
        store.add(key, 60.1, 30.5, GoalIcon.CIRCLE)

        val first = GoalFix(2_000, 60.1, 30.5)
        store.accept(first)
        store.accept(first.copy(timeMs = 1_000))
        store.accept(first)
        assertFalse(store.plan.value.goals.single().reached)
        store.accept(first.copy(timeMs = 3_000, lat = 60.10001))
        assertTrue(store.plan.value.goals.single().reached)
    }

    @Test
    fun arrivalNeedsDistinctConsecutiveFixesAndAdvancesOneGoalAtATime() {
        val store = HikeGoals(prefs)
        store.select(key)
        store.add(key, 60.1, 30.5, GoalIcon.CIRCLE)
        store.add(key, 60.1, 30.5, GoalIcon.DIAMOND)

        val first = GoalFix(1_000, 60.1, 30.5)
        store.accept(first)
        store.accept(first)
        store.accept(null)
        store.accept(first.copy(timeMs = 2_000))
        store.accept(first.copy(timeMs = 3_000, lat = 60.11))
        store.accept(first.copy(timeMs = 4_000))
        assertFalse(store.plan.value.goals.first().reached)
        store.accept(first.copy(timeMs = 5_000, lat = 60.10001))
        assertEquals(2, store.plan.value.activeId)
        store.accept(first.copy(timeMs = 5_000, lat = 60.10001))
        store.accept(first.copy(timeMs = 6_000))
        assertEquals(2, store.plan.value.activeId)
        store.accept(first.copy(timeMs = 7_000, lat = 60.10001))
        assertNull(store.plan.value.activeId)
    }

    @Test fun badCoordinatesAndLongGapsBreakTheArrivalSequence() {
        val store = HikeGoals(prefs)
        store.select(key)
        store.add(key, 0.0, 0.0, GoalIcon.CIRCLE)
        val first = GoalFix(1000, 0.0, 0.0)
        store.accept(first)
        store.accept(first.copy(timeMs = 2000, lat = Double.NaN))
        store.accept(first.copy(timeMs = 3000))
        store.accept(first.copy(timeMs = 33001))
        assertEquals(1, store.plan.value.activeId)
        store.accept(first.copy(timeMs = 63001))
        assertNull(store.plan.value.activeId)
    }

    @Test fun renameRevisitAndReadLegacyRowsWithoutChangingOtherHikes() {
        prefs.edit().putString(key.preferenceKey, """[{"id":7,"lat":60,"lon":30,"icon":"CIRCLE","reached":true}]""").commit()
        val store = HikeGoals(prefs)
        store.select(key)
        assertEquals("", store.plan.value.goals.single().name)
        store.add(key, 1.0, 2.0, GoalIcon.DIAMOND, "Лагерь")
        store.rename(key, 7, "   Старая   мельница  ")
        store.rename(key.copy(hike = 2), 7, "Чужая")
        assertEquals(8, store.plan.value.activeId)
        store.navigateTo(key, 7)
        val restored = HikeGoals(prefs)
        restored.select(key)
        assertEquals(7, restored.plan.value.activeId)
        assertEquals(listOf("Старая мельница", "Лагерь"), restored.plan.value.goals.map { it.name })
        assertEquals(47, goalName("я".repeat(47) + "🌲").length)
    }

    @Test fun oneRepeatedSolutionCannotConfirmArrivalBeforeItsGpsLifetimeExpires() {
        val store = HikeGoals(prefs)
        store.select(key)
        store.add(key, 1.0, 2.0, GoalIcon.CIRCLE)
        for (i in 1..4) store.accept(GoalFix(1000L * i, 1.0, 2.0, sequence = i))
        assertEquals(1, store.plan.value.activeId)
        store.accept(GoalFix(5000, 1.0, 2.0, sequence = 5))
        assertNull(store.plan.value.activeId)
    }

    @Test fun correctClockAndSequenceWrapNeedTwoNewFixesNotAnOldPacket() {
        val store = HikeGoals(prefs)
        store.select(key.copy(hike = 2000))
        store.add(key.copy(hike = 2000), 1.0, 2.0, GoalIcon.CIRCLE)
        store.accept(GoalFix(2_000_000, 1.0, 2.0, sequence = 65534))
        store.accept(GoalFix(1_000_000, 1.00001, 2.0, sequence = 65535))
        store.accept(GoalFix(1_001_000, 1.0, 2.0, sequence = 65534))
        assertEquals(1, store.plan.value.activeId)
        store.accept(GoalFix(1_001_000, 1.0, 2.0, sequence = 0))
        assertNull(store.plan.value.activeId)
    }

    @Test fun brokenRowsNeverWipeValidGoalsOrTheOriginalBytes() {
        val raw = """[{"id":2,"lat":60,"lon":30,"icon":"DIAMOND"},null,
            {"id":5,"lat":61,"lon":31,"icon":"FUTURE"},
            {"id":7,"lat":120,"lon":25,"icon":"CIRCLE"},
            {"id":2,"lat":50,"lon":25,"icon":"CIRCLE"}]"""
        prefs.edit().putString(key.preferenceKey, raw).commit()
        val store = HikeGoals(prefs)
        store.select(key)
        assertTrue(store.plan.value.recovered)
        assertEquals(listOf(2, 5), store.plan.value.goals.map { it.id })
        assertEquals(GoalIcon.CIRCLE, store.plan.value.goals.last().icon)
        store.add(key, 1.0, 2.0, GoalIcon.CIRCLE)
        assertEquals(raw, prefs.getString(key.recoveryKey, null))
        assertEquals(listOf(2, 5, 6), store.plan.value.goals.map { it.id })
        store.forget(key)
        assertFalse(prefs.contains(key.recoveryKey))
        assertFalse(prefs.contains(key.preferenceKey))
    }

    @Test fun preserveMalformedFileAcrossTheFirstNewEdit() {
        prefs.edit().putString(key.preferenceKey, "broken").commit()
        val store = HikeGoals(prefs)
        store.select(key)
        store.add(key, 1.0, 2.0, GoalIcon.CIRCLE)
        assertEquals("broken", prefs.getString(key.recoveryKey, null))
        assertEquals(1, store.plan.value.goals.size)
    }
}
