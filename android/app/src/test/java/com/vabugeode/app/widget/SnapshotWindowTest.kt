package com.vabugeode.app.widget

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class SnapshotWindowTest {
    @Test fun twelveHoursOfStatusesWithoutPolling() {
        val posts = mutableListOf<HikeSnapshot?>()
        val window = SnapshotWindow { posts += it }
        val start = Instant.parse("2026-12-29T18:00:00Z").toEpochMilli()
        repeat(43_200) { i -> window.sample(i * .00075, i, start + i * 1000L, i * 1000L) }
        assertEquals(720, posts.size)
        repeat(10) { window.flush(43_200_000L + it) }
        assertEquals(721, posts.size)
        assertEquals(43_199, posts.last()!!.steps)
        assertEquals("29.12.26 · 23:59", posts[359]!!.date(ZoneOffset.UTC))
        assertEquals("30.12.26 · 00:00", posts[360]!!.date(ZoneOffset.UTC))
        assertEquals("30.12.26 · 05:59", posts.last()!!.date(ZoneOffset.UTC))
        println("12 hours, 43200 packets, 720 ordinary widget posts + 1 final snapshot")
        repeat(10) { window.clear() }
        window.flush(43_300_000L)
        assertEquals(722, posts.size)
        assertNull(posts.last())
    }

    @Test fun sameMinuteDoesNotHideTheLastReadingWhenTheAppCloses() {
        val posts = mutableListOf<HikeSnapshot?>()
        val window = SnapshotWindow { posts += it }
        window.sample(.01, 11, 0, 0)
        window.sample(.07, 97, 40_000, 40_000)
        assertEquals(11, posts.single()!!.steps)
        window.flush(41_000)
        assertEquals(97, posts.last()!!.steps)
        window.sample(.09, 120, -3_600_000, 42_000)
        assertEquals(120, posts.last()!!.steps)
        window.sample(-.1, 150, 100_000, 43_000)
        window.sample(Double.NaN, 160, 110_000, 44_000)
        window.sample(1.0, -1, 120_000, 45_000)
        window.flush(46_000)
        assertEquals(3, posts.size)
    }

    @Test fun unitsAreUnambiguousOnSmallAndLargeNumbers() {
        fun shot(n: Int) = HikeSnapshot(.03, n, 0)
        assertEquals("0,03", shot(0).distance)
        assertEquals("12 405", shot(12405).count)
        assertEquals("шаг", shot(1001).unit)
        for (i in listOf(2, 3, 104)) assertEquals("шага", shot(i).unit)
        for (i in listOf(0, 5, 11, 12, 113, 114, 1000)) assertEquals("шагов", shot(i).unit)
    }
}
