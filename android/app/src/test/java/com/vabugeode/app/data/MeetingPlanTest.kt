package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Test

class MeetingPlanTest {
    private fun legs(vararg metres: Double): List<GoalLeg> {
        val points = List(metres.size + 1) { HikeGoal(it + 1, 50.0, 10.0 + it / 100.0, GoalIcon.CIRCLE) }
        return metres.mapIndexed { i, d -> GoalLeg(points[i], points[i + 1], GoalDirection(d, 90)) }
    }

    @Test fun shortestWaitIsAtAnExistingPointAndVariesWithSpeed() {
        val path = legs(2000.0, 1000.0, 3000.0)
        val even = path.meetingPlan(4, 4)!!
        assertEquals(listOf(2, 3), even.options.map { it.point.id })
        assertEquals(1, even.best)
        assertEquals(0L, even.options[even.best].waitSeconds)
        assertEquals(2700L, even.options[even.best].meetingSeconds)
        val slower = path.meetingPlan(2, 4)!!
        assertEquals(0, slower.best)
        assertEquals(3600L, slower.options[0].firstSeconds)
        assertEquals(3600L, slower.options[0].secondSeconds)
        assertEquals(2700L, slower.options[1].waitSeconds)
    }

    @Test fun tiesStayAtSamePointOnReverseAndDistancesFollowTurns() {
        val path = legs(1000.0, 1000.0, 1000.0)
        val direct = path.meetingPlan(3, 3)!!
        val reverse = path.asReversed().map { GoalLeg(it.to, it.from, it.direction) }.meetingPlan(3, 3)!!
        assertEquals(1200L, direct.options[0].waitSeconds)
        assertEquals(2000.0, direct.options[0].fromEndM, 0.0)
        assertEquals(direct.options[direct.best].point, reverse.options[reverse.best].point)
    }

    @Test fun rejectsGapsBadPaceAndMissingIntermediateStops() {
        assertNull(legs(1000.0).meetingPlan(2, 4))
        assertNull(legs(25.0, 1000.0).meetingPlan(4, 3))
        assertNull(legs(100.0, 0.0).meetingPlan(4, 3))
        assertNull(legs(900.0, Double.NaN).meetingPlan(3, 3))
        assertNull(legs(900.0, -1.0).meetingPlan(3, 3))
        assertNull(legs(500.0, 500.0).meetingPlan(0, 6))
        val path = legs(1000.0, 1000.0, 1000.0)
        assertNull(listOf(path[0], path[2]).meetingPlan(3, 4))
    }
}
