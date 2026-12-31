package com.vabugeode.app.data

import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PastPlaceSearchTest {
    private val current = HikeGoalKey("phone", 90)
    private val hikes = listOf(PreviousHike(50, "Озёра", 1), PreviousHike(75, "На дачу", 2))
    private val spring = Mark(24, 7000L, MarkType.FOUND, "Лесной родник", 60.0, -179.999)
    private val water = spring.copy(lon = 179.1, text = "Вода")
    private val origin = GoalFix(1, 60.0, 179.999)

    @Test fun onlyEarlierHikesOnThisDeviceAndGoodPositions() = runBlocking {
        val seen = mutableListOf<HikeGoalKey>()
        val places = loadPastPlaces(current, hikes + listOf(-1L, 0L, 50L, 90L, 91L).map { PreviousHike(it, "", 1) }) {
            seen += it
            listOf(spring, water.copy(lat = null), water.copy(lat = 0.0, lon = 0.0), water.copy(lon = Double.NaN))
        }
        assertEquals(hikes.map { HikeGoalKey("phone", it.hike) }, seen)
        assertFalse(places.incomplete)
        assertEquals(2, places.places.size)
        assertEquals(hikes.reversed(), places.matches("№24", origin).map { it.place.hike })
    }

    @Test fun splitWordsAcrossHikeAndMarkIgnoreCaseAndYoAndNeverRequireGps() = runBlocking {
        val places = loadPastPlaces(current, hikes) { listOf(if (it.hike == 50L) spring else water) }
        assertEquals(spring, places.matches("  РОД   оЗеРА ", null).single().place.mark)
        assertEquals(2, places.matches("нашли #24", null).size)
        assertTrue(places.matches("дачу родник", null).isEmpty())
        assertEquals(water, places.matches("", null).first().place.mark)
        assertEquals(2, places.matches("", origin).size)
        val first = places.matches("", origin).first()
        assertEquals(spring, first.place.mark)
        assertEquals(111.2, first.metres!!, 0.1)
        for (invalid in listOf(null, origin.copy(timeMs = 0), origin.copy(lon = 181.0),
                origin.copy(lat = Double.NaN), origin.copy(lat = 0.0, lon = 0.0))) {
            assertTrue(places.matches("", invalid).all { it.metres == null })
        }
    }

    @Test fun aDamagedHikeDoesNotHideOthersAndCancellationStopsImmediately() = runBlocking {
        val places = loadPastPlaces(current, hikes) {
            if (it.hike == 50L) throw java.io.IOException()
            listOf(spring)
        }
        assertTrue(places.incomplete)
        assertEquals(spring, places.places.single().mark)
        var calls = 0
        try {
            loadPastPlaces(current, hikes) { calls++; throw CancellationException() }
            fail("cancel swallowed")
        } catch (_: CancellationException) {
            assertEquals(1, calls)
        }
    }
}
