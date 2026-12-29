package com.vabugeode.app.data

import com.vabugeode.app.model.*
import org.junit.Assert.*
import org.junit.Test

class GoalNearNavigationTest {
    private val status = DeviceStatus(
        1000, PowerMode.MOVING, true,
        GpsState(GpsFix.FIX_3D, 6, 8, 1.5, 3.5, 0.0, null, emptyList(), false, 0),
        EnvState(0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        PowerState(4.0, 50.0, 90, false, 2.0, 48.0), 0, 0.0, 0.0,
        PositionSource.GPS, 50.0, 20.0,
    )
    private val destination = HikeGoal(1, 49.99988, 20.00015, GoalIcon.CIRCLE)

    @Test fun onlyAStrongLiveFixCanSuggestANearbyOctant() {
        val near = status.navigationFix()!!.directionTo(destination)!!
        assertEquals(3, near.nearbyOctant)
        assertNull(near.trueBearing)
        for (gps in listOf(
            status.gps.copy(fix = GpsFix.FIX_2D),
            status.gps.copy(satsUsed = 5),
            status.gps.copy(hdop = 1.6),
            status.gps.copy(hdop = Double.NaN),
            status.gps.copy(hdop = 0.0),
        )) {
            val lessCertain = status.copy(gps = gps).navigationFix()!!.directionTo(destination)!!
            assertNull(lessCertain.nearbyOctant)
            assertNull(lessCertain.trueBearing)
            assertEquals(near.metres, lessCertain.metres, 0.0)
        }
        assertNull(directionBetween(50.0, 20.0, destination.lat, destination.lon)!!.nearbyOctant)
        assertNull(status.copy(gps = status.gps.copy(uncertain = true)).navigationFix())
    }

    @Test fun onlyTheTenToTwentyFiveMetreBandCanShowTheCoarseDirection() {
        val here = status.navigationFix()!!
        fun north(lat: Double) = here.directionTo(destination.copy(lat = lat, lon = here.lon))!!
        assertNull(north(50.0000899).nearbyOctant) // 9.997 m
        assertEquals(0, north(50.0000900).nearbyOctant)
        assertEquals(0, north(50.0002248).nearbyOctant)
        assertNull(north(50.0002249).nearbyOctant)
        assertEquals(0, north(50.0002249).trueBearing)
        val pole = here.copy(lat = 90.0).directionTo(destination.copy(lat = 89.99985))!!
        assertNull(pole.nearbyOctant)
        assertNull(pole.trueBearing)
    }
}
