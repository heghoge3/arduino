package com.vabugeode.app.ui

import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.astro.SunSchedule.Event
import com.vabugeode.app.astro.SunSchedule.Kind
import com.vabugeode.app.ui.components.chartTwilightEnd
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ChartTwilightTest {
    private val day = 86_400_000L

    @Test fun neverBridgeWhiteNightsOrPolarTwilight() {
        for ((date, lat, lon) in listOf(
            Triple("2026-06-08", 64.146, -21.942),
            Triple("2026-12-11", 68.97, 33.07),
        )) {
            val t0 = Instant.parse(date + "T00:00:00Z").toEpochMilli()
            val s = SunSchedule.compute(t0, t0 + 49 * day, lat, lon)
            var gradients = 0
            for ((index, event) in s.events.withIndex()) {
                val end = chartTwilightEnd(s, index) ?: continue
                assertTrue(end.timeMs - event.timeMs in 1 until day)
                assertEquals(s.events[index + 1], end)
                gradients++
            }
            assertTrue(gradients > 0)
        }
    }

    @Test fun adjacentNormalGradientsStayIntact() {
        val s = SunSchedule(Kind.entries.mapIndexed { i, k -> Event(i * 3_600_000L, k) })
        assertEquals(Kind.SUNRISE, chartTwilightEnd(s, 0)?.kind)
        assertNull(chartTwilightEnd(s, 1))
        assertEquals(Kind.DUSK, chartTwilightEnd(s, 2)?.kind)
        assertNull(chartTwilightEnd(s, 3))
    }

    @Test fun oneLookAheadPerEventEvenOnLongHikes() {
        var reads = 0
        val events = object : AbstractList<Event>() {
            override val size = 1_000
            override fun get(index: Int): Event {
                reads++
                return Event(index * 3_600_000L, Kind.entries[index % 4])
            }
        }
        val s = SunSchedule(events)
        assertEquals(500, events.indices.count { chartTwilightEnd(s, it) != null })
        assertTrue(reads <= 2 * events.size)
    }
}
