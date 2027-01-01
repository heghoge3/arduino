package com.vabugeode.app.data

import java.time.ZoneOffset
import kotlin.math.roundToLong
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class FastFiveTest {
    private fun review(data: List<ActivitySample>, live: Boolean = true) = HikeReview(
        0L, data.maxOfOrNull { it.endMs } ?: 0L, data, emptyList(),
        AltitudeReview(emptyList(), null, null), ZoneOffset.UTC, fromTrack = live,
    )

    @Test fun bestStartOrFinishCanBeInsideASample() {
        val slowFirst = listOf(ActivitySample(0,2000,2000.0), ActivitySample(2000,6000,4000.0))
        assertEquals(FastFive(0,5000),review(slowFirst).fastFive())
        assertEquals(FastFive(1500,7000),review(slowFirst.map { it.copy(startMs = if (it.startMs == 0L) 0 else 3000,
            endMs = it.endMs + 1000) }).fastFive())
        assertEquals(FastFive(0,5500),review(listOf(
            ActivitySample(0,4000,4000.0),ActivitySample(4000,7000,2000.0))).fastFive())
    }

    @Test fun interiorRestCountsButLeadingAndTrailingRestsDoNot() {
        val data = listOf(ActivitySample(0,10,0.0), ActivitySample(10,110,2500.0),
            ActivitySample(110,135,0.0), ActivitySample(135,300,2500.0), ActivitySample(300,400,0.0))
        assertEquals(FastFive(10,300),review(data).fastFive())
        assertNull(review(data.filterIndexed { i,_ -> i != 2 }).fastFive())
        assertNull(review(data,false).fastFive())
        assertNull(review(emptyList()).fastFive())
        assertNull(review(data + ActivitySample(300,401,4.0)).fastFive())
        assertNull(review(data + ActivitySample(400,401,Double.NaN)).fastFive())
        assertNull(review(data + ActivitySample(400,401,-1.0)).fastFive())
        assertEquals(FastFive(1000,1200),review(data.take(2)+ActivitySample(1000,1200,5000.0)).fastFive())
    }

    @Test fun noRoundedUpDistanceAndLongStepSeries() {
        assertNull(review(listOf(ActivitySample(0,5000,4999.999))).fastFive())
        val walk = List(6250) { i -> ActivitySample(i * 500L,(i + 1) * 500L,0.8) }
        assertEquals(FastFive(0,3125000),review(walk).fastFive())
    }

    // Independent quadratic oracle: try every pair of positive samples in each
    // continuous stretch, cutting excess distance from one endpoint at a time.
    private fun brute(rows: List<ActivitySample>): FastFive? {
        val candidates = mutableListOf<FastFive>()
        for ((i, first) in rows.withIndex()) {
            if (first.meters <= 0.0) continue
            var distance = 0.0
            for (j in i..rows.lastIndex) {
                if (j > i && rows[j-1].endMs != rows[j].startMs) break
                val last = rows[j]
                distance += last.meters
                val more = distance - 5000
                if (more < 0.0 || last.meters <= 0.0) continue
                if (more < first.meters) candidates += FastFive(first.startMs +
                    (more / first.meters * (first.endMs-first.startMs)).roundToLong(),last.endMs)
                if (more < last.meters) candidates += FastFive(first.startMs,last.endMs -
                    (more / last.meters * (last.endMs-last.startMs)).roundToLong())
            }
        }
        return candidates.minWithOrNull(compareBy({ it.elapsedMs },{ it.startMs }))
    }

    @Test fun matchesBruteForceWithPausesGapsAndFractionalEnds() {
        val r = Random(31)
        repeat(2000) {
            var t = 0L
            val rows = List(r.nextInt(1,60)) {
                if (r.nextInt(12) == 1) t += 8000
                val start = t
                t += r.nextLong(1000,600000)
                ActivitySample(start,t,if (r.nextInt(6) == 0) 0.0 else r.nextInt(50,3500).toDouble())
            }
            assertEquals("trial $it",brute(rows),review(rows).fastFive())
        }
    }
}
