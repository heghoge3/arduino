package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Test

class TurnCardTest {
    private fun point(i: Int, lat: Double, lon: Double) = HikeGoal(i, lat, lon, GoalIcon.CIRCLE)
    private fun read(points: List<HikeGoal>, reverse: Boolean = false): Int? {
        val legs = HikeGoalPlan(goals = points).legs(reverse) ?: return null
        return legs[0].turnAtEnd(legs[1])
    }

    @Test fun acrossDateLineAndInReverseOrder() {
        val points = listOf(point(8, 0.0, 179.99), point(4, 0.0, -179.99), point(1, 0.01, -179.99))
        assertEquals(-90, read(points))
        assertEquals(90, read(points, true))
        assertEquals(0, read(points.take(2) + point(1, 0.0, -179.97)))
        assertEquals(180, read(points.take(2) + points.first().copy(id = 1)))
    }

    @Test fun highLatitudeArrivingCourseUsesTheVertex() {
        val points = listOf(point(1, 70.0, -45.0), point(2, 70.0, 45.0), point(3, 71.0, 45.0))
        assertEquals(-133, read(points))
        assertEquals(133, read(points, true))
    }

    @Test fun suppressNearAmbiguousAndDisconnectedLegs() {
        val first = point(1, 0.0, 0.0)
        val middle = point(2, 0.01, 0.0)
        for (end in listOf(middle.copy(id=3), point(3, 0.0101, 0.0), point(3, 0.01, 180.0),
            point(3, Double.NaN, 12.0))) assertNull(read(listOf(first, middle, end)))
        assertNull(read(listOf(point(1, 89.5, 1.0), point(2, 90.0, 2.0), point(3, 89.0, 3.0))))
        val leg = HikeGoalPlan(goals=listOf(first, middle)).legs(false)!!.single()
        assertNull(leg.turnAtEnd(leg))
    }
}
