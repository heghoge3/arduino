package com.vabugeode.app.achievements

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class TrailGpsEvidenceTest {
    private val start = Instant.parse("2026-06-20T01:00:00Z").toEpochMilli()

    private fun fix(second: Int, lon: Double, lat: Double = 60.0) = TrackPoint(
        start + second * 1000L, lat, lon, 100.0, 8, 1.0, 4.0, false, 0, null, null,
        20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80, second, 0.0, PositionSource.GPS, null,
    )

    private fun facts(vararg fixes: TrackPoint) =
        TrailAnalyzer.analyze(fixes.toList(), emptyList(), start, ZoneOffset.UTC, nowMs = start + 300_000)

    @Test fun rejectedJumpCannotBeTheStartOfTheNextGpsSegment() {
        val result = facts(fix(0, 29.9995), fix(1, 30.0005), fix(61, 29.9996))
        assertEquals(0.0, result.values["cross30"] ?: 0.0, 0.0)
        assertEquals(0.0, result.values["gpsRunKm"] ?: 0.0, 0.0)
        assertEquals(.04575, result.values.getValue("km"), .000001)
        assertEquals(.04575, result.values.getValue("offlineKm"), .000001)
    }

    @Test fun disputedSignalDoesNotEarnGeographyButAcceptedAdvisoryFlagsAreAllowed() {
        val a = fix(0, 29.9995)
        val b = fix(60, 30.0005)
        val disputed = facts(a.copy(uncertain = true), b.copy(uncertain = true))
        assertTrue(disputed.sets["cells"].isNullOrEmpty())
        assertNull(disputed.values["xWhiteNight"])
        assertEquals(.045, disputed.values.getValue("km"), .000001)
        val accepted = facts(a, b.copy(gpsPolicy = 2, spoofMask = 1))
        assertEquals(1.0, accepted.values.getValue("cross30"), 0.0)
    }

    @Test fun aRecordedBreakPreventsHiddenCrossingsToo() {
        val a = fix(0, -.0002, -.0002)
        val b = fix(60, .0002, .0002)
        for (key in listOf("xGreenwich", "xEquator")) {
            assertNull(facts(a, b.copy(breakBefore = true)).values[key])
            assertEquals(1.0, facts(a, b).values.getValue(key), 0.0)
        }
    }

    @Test fun dateLineIsNeitherThirtyEastNorAReversalOfTravel() {
        for (direction in listOf(1, -1)) {
            val result = facts(fix(0, 179.9995 * direction, 0.0), fix(60, -179.9995 * direction, 0.0))
            assertNull(result.values["cross30"])
            assertNull(result.values["xGreenwich"])
            val key = if (direction == 1) "dir2" else "dir6"
            assertEquals(.1112, result.values.getValue(key), .0001)
        }
    }
}
