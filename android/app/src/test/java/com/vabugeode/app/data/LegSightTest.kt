package com.vabugeode.app.data

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class LegSightTest {
    private val here = GoalFix(100L, 0.0, 30.0)
    private val north = HikeGoal(1, 0.01, 30.0, GoalIcon.CIRCLE)
    private val east = HikeGoal(2, 0.0, 30.01, GoalIcon.CIRCLE)

    private fun between(a: HikeGoal, b: HikeGoal) = GoalLeg(a, b, directionBetween(a.lat, a.lon, b.lat, b.lon)!!)

    @Test fun turnsAreRelativeToTheLandmarkAndNotToNorth() {
        assertEquals(90, between(north, east).sightAngle(here))
        assertEquals(-90, between(east, north).sightAngle(here))
        val south = north.copy(lat = -north.lat)
        assertEquals(180, abs(between(north, south).sightAngle(here)!!))
        assertEquals(0, between(north, north.copy(lat = 0.02)).sightAngle(here))
    }

    @Test fun takesShortTurnAcrossNorthAndDateLine() {
        val left = north.copy(lon = 29.999)
        val right = north.copy(lon = 30.001)
        assertEquals(11, between(left, right).sightAngle(here))
        assertEquals(-11, between(right, left).sightAngle(here))
        val dateLine = here.copy(lon = 180.0)
        assertEquals(90, between(north.copy(lon = 180.0), east.copy(lon = -179.99)).sightAngle(dateLine))
    }

    @Test fun noUnstableTurnAtEitherLandmarkOrWithoutFix() {
        val close = north.copy(lat = 0.0005)
        assertNull(between(close, east).sightAngle(here))
        assertNull(between(east, close).sightAngle(here))
        assertNull(between(north, east).sightAngle(here.copy(timeMs = 0)))
        assertNull(between(north, east).sightAngle(here.copy(lat = 90.0)))
    }
}
