package com.vabugeode.app.ui.screens

import android.content.ClipDescription
import android.content.ClipboardManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoordinateClipboardTest {
    @Test fun flagIsOnTheActualClipAndPositionCanStillBePasted() {
        val app = RuntimeEnvironment.getApplication()
        val point = "1.25, 2.5"
        copyPrivateCoordinates(app, point)
        val clipboard = checkNotNull(app.getSystemService(ClipboardManager::class.java))
        val copied = checkNotNull(clipboard.primaryClip)
        assertEquals(point, copied.getItemAt(0).text.toString())
        assertTrue(copied.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
    }
}
