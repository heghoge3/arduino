package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReplayPinTest {
    private val a = TrackPoint(100_000, 61.0, 30.0, null, 9, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 1.0, 80, 0, 0.0, PositionSource.GPS, null)
    private val b = a.copy(tsUtcMs = 130_000, lat = 61.0002)
    private val track = listOf(a, b)
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("replay", 0)
    private val key = HikeGoalKey("phone", 100)

    @Test fun snapToRealTimeOnly() {
        for (t in 100_000L..130_000L step 137) {
            assertSame(if (t <= 115_000) a else b, track.replayFix(t, 100_000, 130_000))
        }
        assertSame(b, track.replayFix(130_000, 100_000, 130_000))
        assertNull(track.replayFix(130_001, 100_000, 140_000))
        assertNull(track.replayFix(99_999, 90_000, 140_000))
        assertNull(track.replayFix(120_000, 105_000, 140_000))
        assertNull(track.replayFix(120_000, 100_000, 125_000))
        assertNull(listOf(a,a,b).replayFix(100_000, 100_000, 130_000))
        assertNull(listOf(a,b,b).replayFix(115_000, 100_000, 130_000))
    }

    @Test fun noBridgeAcrossGapOrBadFix() {
        for (bad in listOf(b.copy(spoof = true), b.copy(uncertain = true), b.copy(src = PositionSource.PAUSE),
            b.copy(src = PositionSource.PDR), b.copy(src = PositionSource.START), b.copy(lat = Double.NaN),
            b.copy(lat = 0.0, lon = 0.0), b.copy(measurementGap = true), b.copy(sats = 3), b.copy(hdop = 5.1))) {
            val input = listOf(a, bad)
            assertNull(input.replayFix(101_000, 100_000, 130_000))
            assertNull(input.replayFix(130_000, 100_000, 130_000))
        }
        for (next in listOf(b.copy(breakBefore = true), b.copy(lat = 62.0), b.copy(tsUtcMs = 130_001))) {
            assertNull(listOf(a, next).replayFix(101_000, 100_000, 140_000))
        }
    }

    @Test fun editArchiveWithoutChangingCurrentRouteOrItsPendingTarget() {
        val store = HikeGoals(prefs)
        store.select(key)
        val old = store.saveMark(key, 60.0, 20.0, "old")!!
        store.useMarks(key, listOf(old), true, GoalIcon.CIRCLE)
        store.deleteMark(key, old)
        store.select(HikeGoalKey("other", 100))
        store.add(store.plan.value.key!!, 37.0, 31.0, GoalIcon.CIRCLE)
        val active = store.plan.value
        val before = store.markEdits.value
        val pin = store.saveReplayMark(key, a, "  На   мосту ")!!
        assertNotEquals(old.id, pin.id)
        assertSame(active, store.plan.value)
        assertEquals(100_000L, pin.tsUtcMs)
        assertEquals("На мосту", pin.text)
        assertNull(store.saveReplayMark(key, a, "ещё раз"))
        assertNull(store.saveReplayMark(key, b.copy(uncertain = true), "сомнение"))
        assertEquals(before + 1, store.markEdits.value)
        assertEquals(listOf(pin), HikeGoals(prefs).savedMarks(key))
        store.deleteMark(key, pin, archive = true)
        assertSame(active, store.plan.value)
        assertTrue(HikeGoals(prefs).savedMarks(key).isEmpty())
    }

    @Test fun updateSelectedArchiveAndProtectUnreadableGoalReferences() {
        val store = HikeGoals(prefs)
        store.select(key)
        val pin = store.saveReplayMark(key, a, "Маяк")!!
        assertEquals(listOf(pin), store.plan.value.savedMarks)
        assertNull(store.plan.value.activeGoal)
        store.select(null)
        prefs.edit().putString(key.preferenceKey, "broken").apply()
        assertNull(store.saveReplayMark(key, b, "Дорога"))
        assertEquals(listOf(pin), store.savedMarks(key))
    }
}
