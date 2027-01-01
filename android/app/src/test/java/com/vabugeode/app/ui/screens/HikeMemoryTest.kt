package com.vabugeode.app.ui.screens

import androidx.compose.ui.graphics.Color
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.ui.components.ChartSeries
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class HikeMemoryTest {
    private val t = Instant.parse("2025-12-31T23:59:32Z").toEpochMilli()
    private val hike = HikeSummary(
        "unit", t / 1_000, null, t, t + 60_000, .32, 2.0, 4.0, 0, 0, 4,
        HikeStateMsg.ENDED, t + 60_000,
    )

    @Test fun live_identity_lies_with_device_and_start_not_newest() {
        val active = hike.copy(phase = HikeStateMsg.ACTIVE, completedAtMs = null)
        val rows = listOf(active.copy(device = "other"), active.copy(hike = active.hike + 1), active)
        assertSame(active, currentMemorySeed(rows, "unit", t))
        assertNull(currentMemorySeed(rows, "unit", null))
        assertNull(currentMemorySeed(listOf(hike), "unit", t))
        assertNull(currentMemorySeed(listOf(active.copy(remoteDeleted = true)), "unit", t))
        assertNull(currentMemorySeed(listOf(active.copy(device = "restored:x")), "restored:x", t))
        assertNull(currentMemorySeed(listOf(hike.copy(phase = null)), "unit", t))
        for (phase in listOf(null, HikeStateMsg.RECOVERY)) {
            val row = active.copy(phase = phase)
            assertSame(row, currentMemorySeed(listOf(row), "unit", t))
        }
    }

    @Test fun confirmed_start_without_samples_can_only_show_as_an_unmeasured_seed() {
        val active = hike.copy(phase = HikeStateMsg.ACTIVE, completedAtMs = null, points = 0, km = 0.0)
        assertSame(active, currentMemorySeed(listOf(active), "unit", t))
        assertNull(active.archiveDistance())
        assertTrue(memoryEntries(listOf(active), emptySet(), "unit|${active.hike}", ZoneOffset.UTC,
            t + 60_000, calendar = true).isEmpty())
    }

    @Test fun recording_needs_fresh_confirmed_data_and_a_healthy_storage_state() {
        val active = HikeStateMsg.ACTIVE
        assertEquals(SeedStatus.RECORDING, seedStatus(active, true, true, false, true))
        assertEquals(SeedStatus.STALE, seedStatus(active, true, false, false, true))
        assertEquals(SeedStatus.STALE, seedStatus(active, null, true, false, true))
        assertEquals(SeedStatus.UNCERTAIN, seedStatus(active, true, true, true, true))
        assertEquals(SeedStatus.PAUSED, seedStatus(active, false, true, false, true))
        assertEquals(SeedStatus.UNCERTAIN, seedStatus(active, false, true, false, false))
        assertEquals(SeedStatus.INTERRUPTED, seedStatus(HikeStateMsg.RECOVERY, true, true, false, true))
    }

    @Test fun early_recordings_unfold_without_predicting_a_finish() {
        val zero = seedExposure(0L, 0.0)
        assertEquals(zero, seedExposure(-1L, Double.NaN))
        val points = listOf(zero, seedExposure(15_000, 0.0), seedExposure(15_000, 0.2),
            seedExposure(600_000, 0.2), seedExposure(86_400_000, 120.0))
        assertTrue(points.zipWithNext().all { (a, b) -> a < b })
        assertTrue(points.first() > .25f && points.last() < .92f)
    }

    @Test fun exclude_pending_unconfirmed_future_and_demo_from_real_results() {
        val demo = hike.copy(device = VIRTUAL_ID)
        val deleted = hike.copy(hike = hike.hike - 1)
        val unknown = hike.copy(hike = hike.hike - 2, phase = null)
        val bad = hike.copy(hike = hike.hike - 3, completedAtMs = t + 70_000)
        val rows = listOf(hike, demo, deleted, unknown, bad)
        val entries = memoryEntries(rows, setOf("unit|${deleted.hike}"), null, ZoneOffset.ofHours(3), t + 60_000)
        assertEquals(listOf(hike), entries.map { it.hike })
        assertEquals(LocalDate.of(2026, 1, 1), entries.single().date)
        assertEquals(2026 to ArchiveSeason.WINTER, entries.single().season)
        val old = demo.copy(phase = null, completedAtMs = null)
        assertTrue(memoryEntries(listOf(old), emptySet(), "$VIRTUAL_ID|${old.hike}", ZoneOffset.UTC, t + 60_000).isEmpty())
        val dec = memoryEntries(listOf(demo), emptySet(), null, ZoneOffset.UTC, t + 60_000)
        assertEquals(2025 to ArchiveSeason.WINTER, dec.single().season)
    }

    @Test fun a_finish_without_points_appears_in_the_calendar_but_not_in_records() {
        val finished = hike.copy(points = 0, km = 0.0)
        val rows = listOf(finished, hike.copy(device = VIRTUAL_ID))
        val date = memoryEntries(rows, emptySet(), null, ZoneOffset.UTC, t + 60_000, calendar = true)
        assertEquals(listOf(finished), date.map { it.hike })
        assertNull(date.single().hike.archiveDistance())
        assertTrue(memoryEntries(rows, emptySet(), null, ZoneOffset.UTC, t + 60_000).isEmpty())
        assertTrue(memoryEntries(rows, setOf("unit|${finished.hike}"), null,
            ZoneOffset.UTC, t + 60_000, calendar = true).isEmpty())
        assertEquals(0.0, finished.copy(points = 2).archiveDistance()!!, 0.0)
    }

    @Test fun sensor_ribbon_does_not_invent_values_across_breaks() {
        val series = ChartSeries(listOf(0L to 1.0, 1_000L to 2.0, 2_000L to 3.0, 3_000L to 4.0), Color.White, "")
        val reading = HikeMeasurement(HikeMeasurementKind.TEMPERATURE, listOf(series), listOf(2_000L), null, "", null)
        val band = checkNotNull(memoryBand(reading, 0L, 3_000L, 3))
        assertNotNull(band.colors[0])
        assertNull(band.colors[1])
        assertNotEquals(band.colors[0], band.colors[2])
        assertNull(memoryBand(reading.copy(kind = HikeMeasurementKind.BATTERY), 0, 3_000))
        assertNull(memoryBand(reading, 3_000, 3_000))
        assertNull(memoryBand(reading, 4_000, 5_000))
    }

    @Test fun a_sensor_without_any_coverage_leaves_the_plain_slider() {
        val series = ChartSeries(listOf(0L to 1.0, 900_000L to 2.0), Color.White, "")
        val reading = HikeMeasurement(HikeMeasurementKind.ALTITUDE, listOf(series), emptyList(), null, "", null)
        assertNull(memoryBand(reading, 0L, 900_000L))
        val constant = series.copy(points = listOf(0L to 900.0, 5_000L to 900.0))
        val band = checkNotNull(memoryBand(reading.copy(series = listOf(constant)), 0L, 5_000L))
        assertTrue(band.colors.all { it != null })
        assertEquals(1, band.colors.distinct().size)
        assertEquals(900.0, band.low, 0.0)
    }

    @Test fun tie_and_missing_locations_do_not_trap_chapter_navigation() {
        val moments = listOf(HikeMoment(4, "Финиш", "", MomentKind.FINISH),
            HikeMoment(2, "Отдых", "", MomentKind.CAMP, hasPosition = false),
            HikeMoment(1, "Старт", "", MomentKind.START),
            HikeMoment(4, "Лёд", "", MomentKind.COLD),
            HikeMoment(3, "Закат", "", MomentKind.SUNSET))
        assertEquals(listOf(MomentKind.START, MomentKind.SUNSET, MomentKind.FINISH), memoryChapters(moments).map { it.kind })
    }
}
