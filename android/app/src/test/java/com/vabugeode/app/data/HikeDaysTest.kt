package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class HikeDaysTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val none = HikeReplay(emptyList(), emptyList())
    private fun review(start: Long, end: Long, vararg samples: ActivitySample, zone: ZoneId = ZoneOffset.UTC) =
        HikeReview(start, end, samples.toList(), emptyList(), AltitudeReview(emptyList(), null, null), zone, true)

    @Test fun noPanelForOneDayOrImpossibleDuration() {
        for (end in listOf(0L, 4000L, day, Long.MAX_VALUE)) {
            assertFalse(review(0, end).spansDays())
            assertTrue(review(0, end).dailyBreakdown(emptyList(), none).isEmpty())
        }
        assertFalse(review(-1, 2000).spansDays())
        assertFalse(review(day, day - 1).spansDays())
        assertTrue(review(day - 1, day + 1).spansDays())
    }

    @Test fun sharesMidnightDistanceButNeverCountsSignalLossAsARest() {
        val days = review(day - hour, day + 2 * hour,
            ActivitySample(day - hour, day + hour, 5000.0),
            ActivitySample(day + hour, day + hour + 60000, 0.0),
        ).dailyBreakdown(emptyList(), none)
        assertEquals(2, days.size)
        assertEquals(HikeActivity(hour, 0, 2500.0), days[0].activity)
        assertEquals(HikeActivity(hour, 60000, 2500.0), days[1].activity)
        assertEquals(0L, days[0].missingMs)
        assertEquals(hour - 60000, days[1].missingMs)
    }

    @Test fun showsUnknownDaySeparatelyFromWeather() {
        val d = review(1, day * 2 + 5).dailyBreakdown(listOf(
            0L to 50.0, day - 1 to 25.0, day to -3.0, day + 5 to Double.NaN,
            day + 1 to 6.0, day * 2 + 6 to 99.0, day * 2 + 5 to 2.0,
        ).reversed(), none)
        assertEquals(listOf(25.0,-3.0,2.0), d.map { it.lowC })
        assertEquals(listOf(25.0,6.0,2.0), d.map { it.highC })
        assertEquals(day, d[1].missingMs)
        assertTrue(d.all { it.activity.knownMs == 0L && it.gpsTimeMs == null })
    }

    @Test fun midnightFinishDoesNotLeakTomorrowsTemperatureOrGenerateAnEmptyDay() {
        val d = review(0, day * 2).dailyBreakdown(listOf(day * 2 to 30.0), none)
        assertEquals(2, d.size)
        assertTrue(d.all { it.lowC == null })
    }

    @Test fun opensFirstVisibleGpsSegmentInsideEachDay() {
        fun fix(t: Long) = ReplayPoint(t, 51.0, 14.0)
        val route = HikeReplay(listOf(
            ReplayLine(listOf(fix(10),fix(20)),PositionSource.PDR),
            ReplayLine(listOf(fix(70)),PositionSource.GPS),
            ReplayLine(listOf(fix(80),ReplayPoint(81,0.0,0.0),ReplayPoint(82,Double.NaN,3.0)),PositionSource.GPS),
            ReplayLine(listOf(fix(90),fix(110),fix(day),fix(2 * day + 99)),PositionSource.GPS),
            ReplayLine(listOf(fix(95),fix(96)),PositionSource.GPS),
        ),emptyList())
        val d = review(0,day * 2 + 12).dailyBreakdown(emptyList(),route)
        assertEquals(listOf(96L,day,null),d.map { it.gpsTimeMs })
    }

    @Test fun datesFollowPhoneTimeZoneIncludingClockChangesAndSkippedDates() {
        fun block(zone: String, date: String, nights: Long): List<HikeDay> {
            val tz = ZoneId.of(zone)
            val a = LocalDate.parse(date)
            fun epoch(n: Long) = a.plusDays(n).atStartOfDay(tz).toInstant().toEpochMilli()
            return review(epoch(0),epoch(nights),zone = tz).dailyBreakdown(emptyList(),none)
        }
        assertEquals(listOf(24L,23L,24L), block("Europe/Berlin","2026-03-28",3).map { it.missingMs / hour })
        assertEquals(listOf(24L,25L,24L), block("Europe/Berlin","2026-10-24",3).map { it.missingMs / hour })
        assertEquals(listOf(29,31), block("Pacific/Apia","2011-12-29",3).map { it.date.dayOfMonth })
        val tz = ZoneId.of("Asia/Kathmandu")
        val d = review(18 * hour,19 * hour,zone = tz).dailyBreakdown(emptyList(),none)
        assertEquals(30L * 60000, d.first().missingMs) // Nepal in January 1970 was at +05:30.
        val jan = LocalDate.of(2026,1,1).toEpochDay() * day
        val modern = review(jan + 18 * hour, jan + 19 * hour, zone = tz).dailyBreakdown(emptyList(),none)
        assertEquals(15L * 60000, modern.first().missingMs)
    }

    @Test fun randomSplitTotalsAgreeWithTheHike() {
        val random = Random(31)
        repeat(1000) {
            var t = 0L
            val samples = List(48) {
                val start = t + random.nextInt(0, 60000)
                t = start + random.nextInt(1, 12_000_000)
                ActivitySample(start,t,if (random.nextBoolean()) 0.0 else random.nextDouble() * 440)
            }
            val r = review(0, t + day, *samples.toTypedArray())
            val days = r.dailyBreakdown(emptyList(),none)
            assertEquals(r.activity.meters, days.sumOf { it.activity.meters }, 1e-6)
            assertEquals(r.activity.movingMs, days.sumOf { it.activity.movingMs })
            assertEquals(r.activity.stoppedMs, days.sumOf { it.activity.stoppedMs })
            assertEquals(r.durationMs - r.activity.knownMs, days.sumOf { it.missingMs })
        }
    }
}
