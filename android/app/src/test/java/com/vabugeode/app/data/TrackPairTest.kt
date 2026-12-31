package com.vabugeode.app.data

import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class TrackPairTest {
    private val interval = 1L..500_000L
    private fun p(n: Int, lon: Double, lat: Double = 60.0) = TrackPoint(
        n * 10000L, lat, lon, null, 9, 1.0, 5.0, false, 0, null, null, 7.0, 7.0, 30.0, 992.0,
        15.0, 4.1, 150.0, 90, 14*n, 0.0, PositionSource.GPS, null,
    )
    private val ref = listOf(p(1,30.0),p(2,30.001),p(3,30.002))
    private fun pair(b: List<TrackPoint>) = trackPair(ref,interval,b,interval)

    @Test fun nearbyPathsRetainTheirSeparationAndDirection() {
        val map = pair(ref.map { it.copy(lat = it.lat + .00025) })!!
        assertFalse(map.aligned)
        assertEquals(111.2, map.width.toDouble(), .1)
        assertEquals(-27.8, map.now.top.toDouble(), .1)
        assertTrue(map.now.lines.first().last().x > 110)
        assertFalse(pair(ref)!!.aligned)
    }

    @Test fun differentPlacesKeepTheSameScaleAfterRecentering() {
        val map = pair(listOf(p(1,170.0,0.0),p(2,170.001,0.0)))!!
        assertTrue(map.aligned)
        assertEquals(0f,map.now.left,0.01f)
        assertEquals(111.2,map.now.right.toDouble(),.1)
        assertEquals(map.now.span,map.before.span,.01f)
    }

    @Test fun noGhostLineOverAMissingOrSuspectFix() {
        val mid = p(3,30.002)
        for (bad in listOf(mid.copy(uncertain=true),mid.copy(spoof=true),mid.copy(sats=3),
            mid.copy(hdop=8.0),mid.copy(src=PositionSource.PDR),mid.copy(measurementGap=true),
            mid.copy(lat=Double.NaN),mid.copy(lon=181.0),mid.copy(src=PositionSource.PAUSE),
            mid.copy(lat=55.0))) {
            val result = pair(ref.take(2)+bad+p(4,30.003)+p(5,30.004))!!
            assertEquals(listOf(2,2),result.now.lines.map { it.size })
        }
        val tail = listOf(p(4,30.003),p(5,30.004))
        assertEquals(2,pair(ref+mid+tail)!!.now.lines.size)
        assertEquals(2,pair(ref+tail.map { it.copy(tsUtcMs = it.tsUtcMs+130_000) })!!.now.lines.size)
        assertEquals(2,pair(ref+p(4,30.003).copy(breakBefore=true)+p(5,30.004))!!.now.lines.size)
        assertEquals(2,pair(ref+tail.map { it.copy(steps=1) })!!.now.lines.size)
    }

    @Test fun singleFixStationaryOutOfTimeAndAntipodalJumpGiveNoPlot() {
        assertNull(pair(emptyList()))
        assertNull(pair(ref.take(1)))
        assertNull(pair(ref.map { it.copy(lon=30.0) }))
        assertNull(trackPair(ref,interval,ref,1L..10000L))
        assertNull(pair(ref + p(4,-150.0,-60.0) + p(5,-150.001,-60.0)))
    }

    @Test fun shortArcsAlsoStayShortOnTheOtherSideOfTheDateLine() {
        val east = listOf(p(1,179.999), p(2,-179.999))
        val map = trackPair(east,interval,east,interval)!!
        assertFalse(map.aligned)
        assertEquals(111.2,map.width.toDouble(),.1)
        val r = Random(31)
        repeat(2000) {
            val lat=r.nextDouble(-89.5,89.5)
            val lon=r.nextDouble(-180.0,180.0)
            val a=p(1,lon,lat)
            val b=p(2,longitudeDelta(0.0,lon+.0004),lat+.0006)
            val draw=pair(listOf(a,b))!!.now.lines.single()
            assertTrue(draw.last().y < draw.first().y)
            val length=hypot((draw[1].x-draw[0].x).toDouble(),(draw[1].y-draw[0].y).toDouble())
            assertEquals(distanceM(a.lat,a.lon,b.lat,b.lon),length,.04)
        }
    }
}
