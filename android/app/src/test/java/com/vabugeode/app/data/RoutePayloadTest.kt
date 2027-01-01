package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class RoutePayloadTest {
    private val key = HikeGoalKey("phone", 105)
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("route-rows", 0)
    private fun store() = HikeGoals(prefs).apply { select(key) }
    private val first = """{"id":1,"lat":60,"lon":30,"icon":"CIRCLE","reached":true}"""
    private val second = """{"id":2,"lat":59.1,"lon":31,"icon":"DIAMOND"}"""

    @Test fun neverCoerceASkippedPointIntoAnUnreachedGoal() {
        for (row in listOf(
            first.replace("true", "1"), first.replace("true", "null"),
            first.replace("1,", "1.5,"), first.replace("60", "\"60\""),
            first.dropLast(1) + ""","mark":2147483648}""",
            first.dropLast(1) + ""","mark":-1.6}""",
        )) {
            val payload = "[$row,$second]"
            prefs.edit().clear().putString(key.preferenceKey, payload).commit()
            val plan = store().plan.value
            assertTrue(row, plan.recovered)
            assertEquals(row, listOf(2), plan.goals.map { it.id })
            assertEquals(payload, prefs.getString(key.recoveryKey, null))
        }
    }

    @Test fun trailingDataCannotTurnAnInvalidGoalListIntoAClear() {
        val payload = "[][$second]"
        prefs.edit().putString(key.preferenceKey, payload).putBoolean("clear/" + key.preferenceKey, true).commit()
        val plan = store().plan.value
        assertFalse(plan.clearPending)
        assertTrue(plan.recovered)
        assertEquals(payload, prefs.getString(key.recoveryKey, null))
    }

    @Test fun keepLegacyNumbersBooleansAndNegativePlannedIds() {
        val payload = "  [$first," + second.dropLast(1) + ""","mark":-2147483648}]""" + "\n"
        prefs.edit().putString(key.preferenceKey, payload).commit()
        val plan = store().plan.value
        assertFalse(plan.recovered)
        assertTrue(plan.goals.first().reached)
        assertEquals(2, plan.activeId)
        assertEquals(START_MARK, plan.goals.last().markId)
    }

    @Test fun aFractionalPinMustNotClaimAnotherPinsIdOrNavigationCoordinates() {
        val payload = """[{"id":-1.8,"lat":10,"lon":33},
            {"id":-1,"lat":60,"lon":30},{"id":-2,"lat":"1","lon":2},
            {"id":-3,"lat":60,"lon":30,"time":-2}]"""
        prefs.edit().putString(key.markKey, payload).commit()
        val saved = store().plan.value.savedMarks
        assertEquals(1, saved.size)
        assertEquals(60.0, saved.single().lat!!, 0.0)
        assertEquals(payload, prefs.getString("recovery/" + key.markKey, null))
    }

    @Test fun wrongPreferenceTypesCannotCrashSelectionOrLoseOriginalsOnEdit() {
        prefs.edit().putInt(key.preferenceKey, 23).putStringSet(key.markKey, setOf("pin")).commit()
        val goals = store()
        assertTrue(goals.plan.value.recovered)
        assertTrue(goals.plan.value.goals.isEmpty())
        assertTrue(goals.plan.value.savedMarks.isEmpty())
        val pin = goals.saveMark(key, 60.0, 30.0, "Стоянка")!!
        assertTrue(goals.useMarks(key, listOf(pin), true, GoalIcon.CIRCLE))
        assertEquals(23, prefs.getInt(key.recoveryKey, 0))
        assertEquals(setOf("pin"), prefs.getStringSet("recovery/" + key.markKey, null))
        assertEquals(pin, store().plan.value.savedMarks.single())
        goals.forget(key)
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun corruptFlagsCannotCancelNavigationOrCrashTheMarkList() {
        prefs.edit().putString(key.preferenceKey, "[]")
            .putString("clear/" + key.preferenceKey, "true")
            .putLong("hidden/" + key.preferenceKey, 15).commit()
        val goals = store()
        assertFalse(goals.plan.value.clearPending)
        assertTrue(goals.hidden(key).isEmpty())
        goals.restoreMarks(key)
        assertEquals(15L, prefs.getLong("recovery/hidden/" + key.preferenceKey, 0))
        assertEquals("true", prefs.getString("recovery/clear/" + key.preferenceKey, null))
        goals.forget(key)
        assertTrue(prefs.all.isEmpty())
    }
}
