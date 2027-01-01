package com.vabugeode.app.data

import com.vabugeode.app.model.*
import com.vabugeode.app.protocol.Proto
import org.junit.Assert.*
import org.junit.Test

class GoalNavigationTest {
    private val status = DeviceStatus(
        1000, PowerMode.MOVING, true,
        GpsState(GpsFix.FIX_3D, 5, 6, 1.0, 3.5, 0.0, null, emptyList(), false, 0),
        EnvState(0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        PowerState(4.0, 50.0, 90, false, 2.0, 48.0), 0, 0.0, 0.0,
        PositionSource.GPS, 0.0, 0.0,
    )
    private fun goal(lat: Double, lon: Double) = HikeGoal(1, lat, lon, GoalIcon.CIRCLE)

    @Test fun onlySatelliteFixesWithNoActiveWarningAreUsable() {
        val zero = GoalFix(1000, 0.0, 0.0)
        assertEquals(zero, status.navigationFix())
        assertEquals(zero, status.copy(gps = status.gps.copy(fix = GpsFix.FIX_2D)).navigationFix())
        PositionSource.entries.filterNot { it == PositionSource.GPS }.forEach {
            assertNull(status.copy(positionSource = it).navigationFix())
        }
        listOf(status.copy(timeUtcMs = 0), status.copy(lat = Double.NaN), status.copy(lon = -181.0),
            status.copy(lat = null), status.copy(alerts = Proto.AL_SPOOF),
            status.copy(gps = status.gps.copy(spoof = true)),
            status.copy(gps = status.gps.copy(uncertain = true)),
            status.copy(gps = status.gps.copy(fix = GpsFix.SEARCHING)),
            status.copy(gps = status.gps.copy(fix = GpsFix.OFF)),
        ).forEach { assertNull(it.navigationFix()) }
    }

    @Test fun trueBearingAndDistanceFollowShortPathAcrossDateLine() {
        val fix = GoalFix(1, 0.0, 179.999)
        val east = fix.directionTo(goal(0.0, -179.999))!!
        assertEquals(222.39, east.metres, 0.1)
        assertEquals(90, east.trueBearing)
        assertEquals(270, fix.directionTo(goal(0.0, 179.90))!!.trueBearing)
        assertEquals(0, fix.directionTo(goal(1.0, fix.lon))!!.trueBearing)
        assertEquals(180, fix.directionTo(goal(-1.0, fix.lon))!!.trueBearing)
    }

    @Test fun noMisleadingDirectionWhenBearingIsUndefinedOrUnstable() {
        val fix = GoalFix(1, 0.0, 0.0)
        assertNull(fix.directionTo(goal(0.0, 0.0001))!!.trueBearing)
        assertNull(fix.directionTo(goal(0.0, 180.0))!!.trueBearing)
        assertNull(fix.copy(lat = 90.0).directionTo(goal(0.0, 0.0))!!.trueBearing)
        assertNull(fix.directionTo(goal(0.0, Double.NaN)))
        assertNull(fix.copy(timeMs = 0).directionTo(goal(0.0, 0.0)))
    }
}
