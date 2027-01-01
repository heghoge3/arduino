package com.vabugeode.app.ui

import com.vabugeode.app.data.HikeImprint
import com.vabugeode.app.ui.screens.ImprintMelody
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ImprintMelodyTest {
    internal fun sample(kind: Int): HikeImprint {
        val period = listOf(150_000L, 75_000L, 210_000L)[kind]
        val sectors = List(64) { index ->
            val i = index / 4
            val t = i / 15.0
            val stop = if (kind == 1 && i in 6..9) period else 0L
            val pace = when (kind) {
                0 -> 111.0
                1 -> 64.0
                else -> 132.0
            }
            val elevation = when (kind) {
                0 -> 210 * sin(PI * t)
                1 -> 6 * cos(PI * t)
                else -> 24 * sin(4 * PI * t) + 70 * t
            }
            HikeImprint.Sector(
                index * period, (index + 1) * period, period, period - stop, stop,
                if (stop > 0) 0.0 else (pace + 13.0 * sin(t * PI * 3)) * period / 60_000,
                elevation, listOf(14.0, -6.0, 27.0)[kind] - .015 * elevation,
                if (kind == 1) -11.0 else 41.0,
            )
        }
        return HikeImprint(listOf(13.5, 2.4, 22.8)[kind], sectors, 0.0, 0.0, emptyList())
    }

    private fun assertSound(pcm: ShortArray) {
        val rate = ImprintMelody.SAMPLE_RATE
        assertTrue(pcm.size in 4 * rate..7 * rate)
        assertEquals(0, pcm.first().toInt())
        assertEquals(0, pcm.last().toInt())
        assertTrue((0 until rate / 4).any { abs(pcm[it].toInt()) > 1000 })
        assertTrue(pcm.maxOf { abs(it.toInt()) } in 10000..22000)
        assertTrue(abs(pcm.average()) < 50)
        val rms = sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size)
        assertTrue(rms in 550.0..7000.0)
        val edge = (1..pcm.lastIndex).maxOf { abs(pcm[it] - pcm[it - 1]) }
        assertTrue("Abrupt transition $edge", edge < 6000)
    }

    @Test fun repeatedPrintIsStableAndDistinctWalksProduceDistinctPhrases() {
        val sounds = (0..2).map {
            val imprint = sample(it)
            val pcm = ImprintMelody.render(imprint)
            assertSound(pcm)
            assertArrayEquals(pcm, ImprintMelody.render(imprint.copy()))
            pcm
        }
        assertEquals(3, sounds.map { it.contentHashCode() }.distinct().size)
    }

    @Test fun changingOnlyOnePhysicalFeatureChangesTheMusic() {
        val original = sample(0)
        val melody = ImprintMelody.render(original)
        fun checkChange(transform: (HikeImprint.Sector) -> HikeImprint.Sector) {
            val next = ImprintMelody.render(original.copy(sectors = original.sectors.map(transform)))
            assertSound(next)
            assertFalse(melody.contentEquals(next))
        }
        checkChange { it.copy(steps = it.steps / 2) }
        checkChange { it.copy(elevation = it.elevation?.unaryMinus()) }
        checkChange { it.copy(temperature = -2.0) }
        checkChange { it.copy(light = -12.0) }
        checkChange { it.copy(light = 7.0) }
        checkChange { it.copy(movingMs = 0, restingMs = it.duration, steps = 0.0) }
        checkChange { if (it.fromMs in 3_000_000..6_500_000) it.copy(observedMs = 0) else it }
    }

    @Test fun aSingleObservedSectorWorksWithoutGpsOrEnvironmentalMeasurements() {
        val original = sample(1)
        val solo = original.sectors.first().copy(
            steps = 0.0, movingMs = 0, restingMs = original.sectors.first().duration, temperature = null, elevation = null, light = null,
        )
        assertSound(ImprintMelody.render(original.copy(km = 0.0, sectors = listOf(solo))))
        assertTrue(ImprintMelody.render(original.copy(sectors = emptyList())).isEmpty())
        assertTrue(ImprintMelody.render(original.copy(sectors = listOf(solo.copy(observedMs = 0)))).isEmpty())
        val invalid = solo.copy(steps = Double.NaN, light = Double.NaN,
            temperature = Double.NEGATIVE_INFINITY, elevation = Double.POSITIVE_INFINITY)
        val sparse = List(72) { if (it == 71) invalid else invalid.copy(observedMs = 0) }
        assertSound(ImprintMelody.render(original.copy(sectors = sparse)))
    }

    @Test fun cancellationIsObservedWithinRendering() {
        var calls = 0
        assertThrows(InterruptedException::class.java) {
            ImprintMelody.render(sample(0)) { if (++calls == 3) throw InterruptedException() }
        }
        assertEquals(3, calls)
    }
}
