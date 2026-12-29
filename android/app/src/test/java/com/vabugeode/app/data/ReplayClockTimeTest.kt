package com.vabugeode.app.data

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class ReplayClockTimeTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val date = LocalDate.of(2026, 12, 29)
    private fun ts(text: String) = Instant.parse(text).toEpochMilli()
    private fun normal(text: String) = replayTimes(date, text, ts("2026-12-29T05:10:22.010Z"),
        ts("2026-12-29T17:55:27Z"), zone)

    @Test fun acceptsTimesFromTheNumberPadOrClipboardAndPreservesPartialMinutes() {
        for (text in listOf("8:15", "08:15", " 08:15 ", "8.15", "815", "0815", "8:15:00", "081500"))
            assertEquals(text, ts("2026-12-29T07:15:00Z"), normal(text).choices.single())
        assertEquals(ts("2026-12-29T07:15:29Z"), normal("81529").choices.single())
        assertEquals(ts("2026-12-29T05:10:22.010Z"), normal("0610").choices.single())
        assertEquals(ts("2026-12-29T05:10:22.010Z"), normal("06:10:22").choices.single())
        assertEquals(ts("2026-12-29T17:55:27Z"), normal("18:55:27").choices.single())
        for (value in listOf("06:09", "06:10:21", "18:55:28", "1856"))
            assertEquals(ClockProblem.OUTSIDE, normal(value).problem)
    }

    @Test fun invalidHoursDoNotRollOverToAnotherDay() {
        for (value in listOf("", "8", "08", "8:1", "8:1:0", "24:00", "9:60", "08:15:60", "8pm", "-100", "1234567"))
            assertEquals(value, ClockProblem.INPUT, normal(value).problem)
    }

    @Test fun daylightSavingTimeCanSkipAnHourOrAllowTwoExplicitChoices() {
        val missing = replayTimes(LocalDate.of(2026,3,29), "02:30", 0, Long.MAX_VALUE, zone)
        assertEquals(ClockProblem.SKIPPED, missing.problem)
        val repeated = LocalDate.of(2026,10,25)
        val first = ts("2026-10-25T00:30:00Z")
        val second = ts("2026-10-25T01:30:00Z")
        assertEquals(listOf(first, second), replayTimes(repeated, "02:30", 0, Long.MAX_VALUE, zone).choices)
        assertEquals(listOf(second), replayTimes(repeated, "02:30", first+60_000, second, zone).choices)
    }
}
