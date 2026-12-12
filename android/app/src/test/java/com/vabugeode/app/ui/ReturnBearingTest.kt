package com.vabugeode.app.ui

import com.vabugeode.app.data.toTrackPoint
import com.vabugeode.app.model.*
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.ui.screens.returnAnchor
import com.vabugeode.app.ui.screens.returnBearing
import org.junit.Assert.*
import org.junit.Test

class ReturnBearingTest {
    private val point = PointMsg(
        100, 0.0, 0.0, 1, false, 0, null, null, 12.0, 12.0, 50.0, 1000.0,
        70.0, 70.0, 4000, 80, 8, 1.0, 100, 0.0, 4.0,
    ).toTrackPoint()
    private val status = DeviceStatus(
        timeUtcMs = 200_000L, mode = PowerMode.MOVING, recording = true,
        gps = GpsState(GpsFix.FIX_3D, 9, 10, 1.2, 4.0, 0.0, null, emptyList(), false, 0),
        env = EnvState(8.0, 8.0, 62.0, 1012.0, 0.0, 0.0),
        power = PowerState(3.9, 12.0, 80, false, 0.0, 50.0),
        steps = 20, headingDeg = 315.0, distanceKm = 0.1,
        positionSource = PositionSource.GPS, lat = 0.0, lon = 0.0,
    )

    @Test fun startMustBelongToThisHikeAndHaveTrustedCoordinates() {
        val invalid = listOf(
            point.copy(tsUtcMs = 99_999), point.copy(lat = Double.NaN), point.copy(lon = 181.0),
            point.copy(uncertain = true), point.copy(spoof = true), point.copy(src = PositionSource.PDR),
            point.copy(hdop = 99.9),
        )
        assertNull(returnAnchor(invalid, 100_000))
        assertEquals(point, returnAnchor(invalid + point, 100_000))
        val explicit = point.copy(src = PositionSource.START, hdop = 99.9)
        assertEquals(explicit, returnAnchor(listOf(explicit, point), 100_000))
    }

    @Test fun bearingUsesTrueNorthAndShortestArcAcrossDateLine() {
        val north = requireNotNull(returnBearing(point.copy(lat = 0.01), status, true))
        assertEquals(0, north.degrees)
        assertEquals(1112.0, north.meters, 1.0)
        val east = requireNotNull(returnBearing(point.copy(lon = -179.99), status.copy(lon = 179.99), true))
        assertEquals(90, east.degrees)
        assertEquals(2224.0, east.meters, 1.0)
        assertEquals(270, returnBearing(point.copy(lon = -0.01), status, true)?.degrees)
        assertNull(requireNotNull(returnBearing(point.copy(lat = 0.0001), status, true)).degrees)
        assertNull(requireNotNull(returnBearing(point.copy(lon = 180.0), status, true)).degrees)
    }

    @Test fun noDirectionDuringPauseLossOfFixOrStaleConnection() {
        assertNull(returnBearing(point, status, false))
        for (invalid in listOf(
            status.copy(recording = false), status.copy(timeUtcMs = 50_000), status.copy(lat = null),
            status.copy(positionSource = PositionSource.PDR), status.copy(lon = Double.NaN),
            status.copy(gps = status.gps.copy(fix = GpsFix.OFF)),
            status.copy(gps = status.gps.copy(hdop = 10.0)),
            status.copy(gps = status.gps.copy(uncertain = true)),
            status.copy(gps = status.gps.copy(spoof = true)),
        )) assertNull(returnBearing(point, invalid, true))
    }
}
