package com.vabugeode.app.data

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class PictureMomentTest {
    private val zone = ZoneId.of("Europe/Berlin")
    @Test fun anExplicitOffsetConvertsBothTheClockAndTheDay() {
        val shot = pictureMoment("2026:12:29 00:31:17", "+03:00", zone)!!
        assertEquals(LocalDate.of(2026, 12, 28), shot.date)
        assertEquals("22:31:17", shot.time)
        assertEquals(Instant.parse("2026-12-28T21:31:17Z").toEpochMilli(), shot.instant)
        val again = pictureMoment("2026:10:25 02:15:00", "+01:00", zone)!!
        assertEquals(Instant.parse("2026-10-25T01:15:00Z").toEpochMilli(), again.instant)
        assertEquals("02:15:00", again.time)
    }

    @Test fun missingOffsetIsExplicitAndBrokenMetadataIsNeverCorrectedSilently() {
        val text = "2024:02:29 23:59:59"
        for (hint in listOf(null, " ", "-00:00")) {
            val value = pictureMoment(text, hint, zone)!!
            assertNull(value.instant)
            assertEquals("23:59:59", value.time)
        }
        for (bad in listOf(null, "", "2025:02:29 12:00:00", "2026:01:01 24:00:00", "0000:00:00 00:00:00", text+"Z"))
            assertNull(pictureMoment(bad, null, zone))
        assertNull(pictureMoment(text, "+25:30", zone))
        assertNull(pictureMoment(text, "+03", zone))
    }
}
