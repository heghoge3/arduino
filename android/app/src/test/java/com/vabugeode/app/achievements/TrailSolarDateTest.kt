package com.vabugeode.app.achievements

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TrailSolarDateTest {
    // Короткий фрагмент движения у независимо рассчитанного восхода или заката.
    private fun checkEvent(key: String, utc: String, lat: Double, lon: Double, zoneName: String) {
        val at = Instant.parse(utc)
        val zone = ZoneId.of(zoneName)
        val start = at.toEpochMilli() - 21_000
        val track = (0..45 step 3).map { seconds ->
            TrackPoint(
                start + seconds * 1000L, lat + seconds / 111195.0, lon, null, 8, 5.0, 3.6,
                false, 0, null, null, 20.0, 20.0, 50.0, 1000.0, 0.0, 4.0, 0.0, 80,
                seconds, 0.0, PositionSource.GPS, null,
            )
        }
        val facts = TrailAnalyzer.analyze(track, emptyList(), start, zone, .75, track.last().tsUtcMs)
        assertEquals(zoneName, setOf(at.atZone(zone).toLocalDate().toString()), facts.sets[key])
    }

    @Test fun physicalEventCountsOnceOnTheLocalDate() {
        for (zone in listOf("Pacific/Kiritimati", "Pacific/Honolulu")) {
            checkEvent("sunsets", "2026-12-24T04:29:30Z", 1.872, -157.427, zone)
        }
        checkEvent("sunrises", "2025-12-31T17:02:27Z", -13.829, -171.761, "Pacific/Apia")
    }

    @Test fun fractionalOffsetsAndClockChanges() {
        checkEvent("sunrises", "2026-04-04T18:07:17Z", -43.96, -176.54, "Pacific/Chatham")
        checkEvent("sunsets", "2026-04-05T05:30:01Z", -43.96, -176.54, "Pacific/Chatham")
        checkEvent("sunrises", "2026-10-03T18:58:22Z", -31.55, 159.08, "Australia/Lord_Howe")
        checkEvent("sunsets", "2026-03-08T21:26:12Z", 47.565, -52.71, "America/St_Johns")
        checkEvent("sunrises", "2026-09-21T23:55:11Z", 22.573, 88.36, "Asia/Kolkata")
    }
}
