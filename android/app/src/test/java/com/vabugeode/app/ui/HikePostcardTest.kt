package com.vabugeode.app.ui

import android.graphics.Bitmap
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.ui.screens.renderHikePostcard
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HikePostcardTest {
    @Test fun demoPostcardIsMarkedAndPersonalIdentifiersDoNotAffectThePixels() {
        val ctx = RuntimeEnvironment.getApplication()
        val start = LocalDateTime.of(2026, 11, 17, 7, 42)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val demo = HikeSummary(
            VIRTUAL_ID, start / 1000, "Частное название", start, start + 13_500_000L,
            11.6, -2.0, 3.2, 0, 0, 450,
        )
        val sample = renderHikePostcard(ctx, demo, emptyList())
        assertEquals(1080, sample.width)
        assertEquals(1080, sample.height)
        val file = File("build/screenshots/journal-postcard.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { assertTrue(sample.compress(Bitmap.CompressFormat.PNG, 100, it)) }

        val real = renderHikePostcard(ctx, demo.copy(device = "one"), emptyList())
        assertFalse(sample.sameAs(real))
        val renamed = renderHikePostcard(ctx, demo.copy(device = "two", hike = 123, name = "Переименовано"), emptyList())
        assertTrue(real.sameAs(renamed))
    }
}
