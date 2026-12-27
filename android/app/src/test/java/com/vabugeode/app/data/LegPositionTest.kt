package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Test

class LegPositionTest {
    private fun leg(a: Double, b: Double, c: Double, d: Double) = GoalLeg(
        HikeGoal(1, a, b, GoalIcon.CIRCLE), HikeGoal(2, c, d, GoalIcon.DIAMOND),
        checkNotNull(directionBetween(a, b, c, d)),
    )

    @Test fun headingEastNorthIsLeftAndReversingChangesTheSide() {
        val fix = GoalFix(1, 0.001, 30.003)
        val out = leg(0.0, 30.0, 0.0, 30.01).positionOf(fix)!!
        val back = leg(0.0, 30.01, 0.0, 30.0).positionOf(fix)!!
        assertEquals(LegZone.ALONG, out.zone)
        assertEquals(-111.195, out.rightMetres, 0.01)
        assertEquals(0.3, out.fraction, 1e-8)
        assertEquals(-out.rightMetres, back.rightMetres, 1e-6)
        assertEquals(1 - out.fraction, back.fraction, 1e-8)
        assertEquals(out.endMetres, back.startMetres, 1e-5)
    }

    @Test fun crossesDateLineAndHandlesEndpoints() {
        val route = leg(0.0, 179.99, 0.0, -179.99)
        val at = route.positionOf(GoalFix(1, -0.001, -180.0))!!
        assertEquals(0.5, at.fraction, 1e-8)
        assertEquals(111.195, at.rightMetres, 0.01)
        assertEquals(LegZone.BEFORE, route.positionOf(GoalFix(1, 0.0, 179.98))?.zone)
        assertEquals(LegZone.AFTER, route.positionOf(GoalFix(1, 0.0, -179.98))?.zone)
        val end = route.positionOf(GoalFix(1, 0.0, -179.99))!!
        assertEquals(0.0, end.endMetres, 0.001)
        assertEquals(1.0, end.fraction, 1e-8)
    }

    @Test fun refusesOverlappingZonesAndMisleadingPositions() {
        val fix = GoalFix(1, 59.9, 30.0)
        assertNull(leg(59.9, 30.0, 59.90001, 30.0).positionOf(fix))
        assertNull(leg(90.0, 0.0, 65.0, 30.0).positionOf(fix))
        assertNull(leg(0.0, 1.0, 0.0, -179.0).positionOf(fix))
        val route = leg(59.9, 30.0, 59.92, 30.0)
        assertNull(route.positionOf(fix.copy(timeMs = 0)))
        assertNull(route.positionOf(fix.copy(lat = Double.NaN)))
        assertNull(route.positionOf(GoalFix(1, 0.0, 0.0)))
        assertNull(route.positionOf(GoalFix(1, -60.0, -140.0)))
    }
}
