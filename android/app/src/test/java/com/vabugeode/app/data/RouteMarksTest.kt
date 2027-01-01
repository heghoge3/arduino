package com.vabugeode.app.data

import com.vabugeode.app.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouteMarksTest {
    private val key = HikeGoalKey("phone", 100)
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("route-picker", 0)
    private fun store() = HikeGoals(prefs).apply { select(key) }
    private fun point(t: Long, lat: Double = 60.0) = TrackPoint(
        t * 1000, lat, 30.0, null, 9, 1.0, 0.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 1.0, 80, 0, 0.0, PositionSource.GPS, null,
    )

    @Test fun noLocationInventedForStart() {
        val bad = listOf(point(99), point(100).copy(spoof = true), point(101).copy(uncertain = true),
            point(102).copy(src = PositionSource.PDR), point(103).copy(src = PositionSource.START),
            point(104).copy(lat = 0.0, lon = 0.0), point(105, Double.NaN))
        val mark = startMark(100_000, bad)
        assertFalse(mark.canNavigate)
        assertEquals(100_000L, mark.tsUtcMs)
        assertEquals(START_MARK, mark.id)
        assertFalse(store().useMarks(key, listOf(mark), true, GoalIcon.CIRCLE))
        val track = bad + point(169, 61.0) + point(180, 62.0)
        assertFalse(startMark(100_000, track).canNavigate)
        assertFalse(startMark(100_000, bad + point(120).copy(steps = 15)).canNavigate)
        assertFalse(startMark(100_000, bad + point(120).copy(sats = 3)).canNavigate)
        val delayed = startMark(100_000, bad + point(119, 61.0))
        assertEquals(61.0, delayed.lat!!, 0.0)
        assertTrue(delayed.text.contains("GPS через"))
        assertFalse(startMark(100_000, track, 130_000).canNavigate)
        val explicit = point(100).copy(src = PositionSource.START)
        assertEquals("Старт", startMark(100_000, listOf(explicit)).text)
        assertTrue(startMark(100_000, listOf(explicit)).canNavigate)
    }

    @Test fun savingPinsDoesNotChangeTheRouteAndBatchOrderSurvivesRestart() {
        val model = store()
        val a = model.saveMark(key, 60.0, 32.0, " Мост ")!!
        val b = model.saveMark(key, 61.0, 30.0, "Утёс")!!
        val start = startMark(100_000, listOf(point(100)))
        val device = Mark(1, 150_000, MarkType.TEXT, "Вода", 57.2, 30.0)
        assertNull(model.plan.value.activeId)
        assertEquals(listOf(a,b), store().plan.value.savedMarks)
        assertTrue(model.useMarks(key, listOf(b,device,a,start), false, GoalIcon.DIAMOND))
        assertEquals(listOf("Утёс","Вода","Мост","Старт"), store().plan.value.goals.map { it.name })
        model.move(key, 2, -1)
        assertEquals(2, store().plan.value.activeId)
        assertTrue(model.useMarks(key, listOf(start), true, GoalIcon.CIRCLE))
        assertEquals(4, store().plan.value.activeId)
        assertEquals(4, store().plan.value.goals.size)
        model.remove(key, 4)
        assertEquals(2, store().plan.value.activeId)
        assertTrue(model.useMarks(key, listOf(start), false, GoalIcon.CIRCLE))
        assertEquals(START_MARK, store().plan.value.goals.last().markId)
    }

    @Test fun invalidBatchAndStaleHikeNeverPartiallyApply() {
        val m = store()
        val other = key.copy(hike = 101)
        val a = m.saveMark(key, 60.0, 31.0, "А")!!
        assertNull(m.saveMark(key, 0.0, 0.0, ""))
        assertFalse(m.useMarks(key, listOf(a,a), true, GoalIcon.CIRCLE))
        assertFalse(m.useMarks(key, listOf(a, a.copy(lat = null, id = 4)), true, GoalIcon.CIRCLE))
        assertFalse(m.useMarks(key, listOf(startMark(101_000, listOf(point(101)))), true, GoalIcon.CIRCLE))
        m.select(other)
        assertNull(m.saveMark(key, 60.0, 31.0, "Б"))
        assertFalse(m.useMarks(key, listOf(a), true, GoalIcon.CIRCLE))
        assertTrue(m.plan.value.savedMarks.isEmpty())
        m.select(key)
        assertNull(m.plan.value.activeId)
        m.deleteMark(key, a)
        assertFalse(m.useMarks(key, listOf(a), true, GoalIcon.CIRCLE))
        assertTrue(store().plan.value.savedMarks.isEmpty())
    }

    @Test fun hidingDeviceRecordSurvivesSyncOnlyInThatHikeAndCanBeReversed() {
        val m = store()
        val point = com.vabugeode.app.model.Mark(2, key.hike * 1000 + 3000,
            com.vabugeode.app.model.MarkType.TEXT, "Лагерь", 60.0, 30.0)
        m.deleteMark(key, point)
        assertTrue(point.recordKey in store().hidden(key))
        assertTrue(m.hidden(key.copy(device = "other")).isEmpty())
        assertFalse(point.copy(tsUtcMs = point.tsUtcMs + 1000).recordKey in m.hidden(key))
        m.restoreMarks(key)
        assertTrue(store().hidden(key).isEmpty())
        val local = m.saveMark(key, 60.0, 30.0, "Стоянка", key.hike * 1000 + 9000)!!
        m.select(null)
        m.deleteMark(key, local, archive = true)
        assertTrue(store().savedMarks(key).isEmpty())
    }

    @Test fun removalDoesNotLeaveBrokenRouteOrReuseLinkedId() {
        val m = store()
        val a = m.saveMark(key, 60.0, 31.0, "А")!!
        m.useMarks(key, listOf(a), true, GoalIcon.CIRCLE)
        m.deleteMark(key, a)
        val b = m.saveMark(key, 61.0, 31.0, "Б")!!
        assertNotEquals(a.id, b.id)
        assertEquals("А", store().plan.value.goals.single().name)
        m.forget(key)
        assertTrue(store().plan.value.savedMarks.isEmpty())
        assertNull(store().plan.value.activeId)
    }

    @Test fun delayedFirstPacketWithStepsCannotStandInForTheActualStart() {
        val firstReceived = point(150).copy(steps = 84)
        val start = startMark(100_000, listOf(firstReceived))
        assertFalse(start.canNavigate)
        assertFalse(store().useMarks(key, listOf(start), true, GoalIcon.CIRCLE))
        val trueBeginning = point(100, 59.9)
        val complete = startMark(100_000, listOf(trueBeginning, firstReceived))
        assertEquals(59.9, complete.lat!!, 0.0)
        assertTrue(store().useMarks(key, listOf(complete), true, GoalIcon.CIRCLE))
    }

    @Test fun aPauseBeforeGpsLockCannotMoveTheStartToTheOtherSideOfATransfer() {
        val lost = point(100).copy(src = PositionSource.NONE)
        val pause = point(110).copy(src = PositionSource.PAUSE)
        val away = point(130, 61.0)
        assertFalse(startMark(100_000, listOf(lost, pause, away)).canNavigate)
        assertFalse(startMark(100_000, listOf(lost, away.copy(measurementGap = true), point(140))).canNavigate)
        assertTrue(startMark(100_000, listOf(lost, point(130))).canNavigate)
    }

    @Test fun demoHistoryRetainsItsRealStartInsteadOfUsingTheFirstWalkingSample() = kotlinx.coroutines.test.runTest {
        val demo = com.vabugeode.app.demo.DemoDevice(backgroundScope, autoStart = false)
        demo.restart(historyMin = 1, live = false)
        val (track, pins) = demo.recorded()
        val actual = pins.first().toMark()
        val start = demo.hikeStartUtcSec * 1000
        val route = track.map { it.toTrackPoint() }
        assertTrue(route.first().steps > 0)
        assertFalse(startMark(start, route).canNavigate)
        val mark = startMark(start, route, demoStart = actual)
        assertTrue(mark.canNavigate)
        assertEquals(actual.lat, mark.lat)
        assertEquals(actual.lon, mark.lon)
        assertFalse(startMark(start, route, demoStart = actual.copy(tsUtcMs = start + 1000)).canNavigate)
        assertFalse(startMark(start, route, demoStart = actual.copy(id = 2)).canNavigate)
    }
}
