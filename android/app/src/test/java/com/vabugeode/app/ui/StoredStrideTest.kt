package com.vabugeode.app.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.vabugeode.app.protocol.Cmd
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StoredStrideTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("pdr", 0)

    private fun read(): Cmd.PdrSettings {
        val store = ViewModelStore()
        return try {
            val provider = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))
            provider[AppViewModel::class.java].pdrSettings.value
        } finally {
            store.clear()
        }
    }

    @Test fun anInvalidStrideCannotReplaceTheDeviceChoiceOrStopStartup() {
        prefs.edit().putString("stride", "legacy").putBoolean("inverted", true).commit()
        assertEquals(Cmd.PdrSettings(75, 0, false), read())
        assertEquals("legacy", prefs.getString("stride", null))
    }

    @Test fun outOfRangeDoesNotBecomeAReal150cmOverride() {
        prefs.edit().putInt("stride", 65535).putInt("heading", 90).putBoolean("inverted", true).commit()
        assertEquals(Cmd.PdrSettings(75, 0, false), read())
        assertEquals(65535, prefs.getInt("stride", 0))
    }

    @Test fun absentStrideDoesNotRestoreJustHalfOfTheMount() {
        prefs.edit().putInt("heading", 90).putBoolean("inverted", true).commit()
        assertEquals(Cmd.PdrSettings(75, 0, false), read())
    }

    @Test fun validLegacyMountStillLoads() {
        prefs.edit().putInt("stride", 82).putInt("heading", -800).putBoolean("inverted", true).commit()
        assertEquals(Cmd.PdrSettings(82, -800, true), read())
    }

    @Test fun goodStrideSurvivesInvalidHeadingWithoutInventingAnOrientation() {
        prefs.edit().putInt("stride", 90).putInt("heading", 1801).putBoolean("inverted", true).commit()
        assertEquals(Cmd.PdrSettings(90, 0, false), read())
    }

    @Test fun unknownStrideOnlyFlagNeverForcesAnOldMount() {
        prefs.edit().putInt("stride", 86).putInt("heading", 300).putBoolean("inverted", true)
            .putString("strideOnly", "yes").commit()
        assertEquals(Cmd.PdrSettings(86, 0, false), read())
        assertEquals("yes", prefs.getString("strideOnly", null))
    }

    @Test fun newFormatIgnoresLeftoverMountKeys() {
        prefs.edit().putInt("stride", 92).putInt("heading", -1200).putBoolean("inverted", true)
            .putBoolean("strideOnly", true).commit()
        assertEquals(Cmd.PdrSettings(92, 0, false), read())
    }
}
