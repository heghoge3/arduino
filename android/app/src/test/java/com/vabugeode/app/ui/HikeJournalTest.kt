package com.vabugeode.app.ui

import android.net.Uri
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.ui.screens.HikeNote
import com.vabugeode.app.ui.screens.JournalPhoto
import com.vabugeode.app.ui.screens.journalPixels
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HikeJournalTest {
    private val hike = HikeSummary("one", 123, null, 123000, 156000, 0.1, 7.0, 9.0, 0, 0, 3)

    @Test fun notesRemainPrivateToEachDeviceAndRecording() {
        val ctx = RuntimeEnvironment.getApplication()
        val entry = HikeNote(ctx, hike)
        val text = "Сосновый бор\nРодник у тропы"
        entry.save(text)
        assertEquals(text, HikeNote(ctx, hike.copy(name = "Новое название")).read())
        assertEquals("", HikeNote(ctx, hike.copy(device = "two")).read())
        assertEquals("", HikeNote(ctx, hike.copy(hike = 124)).read())
        assertThrows(IllegalArgumentException::class.java) { entry.save("  ") }
        assertThrows(IllegalArgumentException::class.java) { entry.save("0".repeat(HikeNote.LIMIT + 1)) }
        assertEquals(text, entry.read())
        entry.remove()
        assertEquals("", HikeNote(ctx, hike).read())
    }

    @Test fun noPersonalAttachmentsInDemoAndNoFileOrRemoteUrls() {
        val ctx = RuntimeEnvironment.getApplication()
        val demo = hike.copy(device = VIRTUAL_ID)
        assertThrows(IllegalArgumentException::class.java) { HikeNote(ctx, demo) }
        assertThrows(IllegalArgumentException::class.java) { JournalPhoto(ctx, demo) }
        val photo = JournalPhoto(ctx, hike)
        assertFalse(photo.replace(Uri.parse("file:///private.jpg")))
        assertFalse(photo.replace(Uri.parse("https://example.org/a.jpg")))
        assertNull(photo.read())
    }

    @Test fun illustrationIsStableAndRespondsToRecordedConditions() {
        val heights = List(25) { it * 5.0 }
        val first = journalPixels(123, 12, false, heights)
        assertArrayEquals(first, journalPixels(123, 12, false, heights))
        assertTrue(first.all { it ushr 24 == 255 })
        assertFalse(first.contentEquals(journalPixels(123, 0, false, heights)))
        assertFalse(first.contentEquals(journalPixels(123, 12, true, heights)))
        assertFalse(first.contentEquals(journalPixels(123, 12, false, heights.reversed())))
        assertFalse(first.contentEquals(journalPixels(456, 12, false, heights)))
        assertTrue(journalPixels(123, 19, true, listOf(null, Double.NaN)).all { it ushr 24 == 255 })
    }
}
