package com.vabugeode.app.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.demo.EmulatorRestMode
import com.vabugeode.app.protocol.HikeStateMsg
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SimulatorSettingsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("emulator-v2", 0)

    private fun boot(check: (DemoDevice) -> Unit) {
        // The simulator is initialized even when pairing a real device.
        app.getSharedPreferences("link", 0).edit().putString("source", "GADGET").commit()
        val store = ViewModelStore()
        try {
            val provider = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))
            check(provider[AppViewModel::class.java].demo)
        } finally {
            store.clear()
        }
    }

    @Test fun unreadableCheckpointCannotReplaceItselfWithAnEmptyHike() {
        prefs.edit().putInt("checkpoint", 7).commit()
        boot {
            assertEquals(HikeStateMsg.ERROR, it.lifecycle.value.phase)
            assertFalse(it.checkpoint())
        }
        assertEquals(7, prefs.getInt("checkpoint", 0))
    }

    @Test fun malformedEncodingStillEntersRecoveryWithoutOverwritingIt() {
        prefs.edit().putString("checkpoint", "***").commit()
        boot { assertEquals(HikeStateMsg.ERROR, it.lifecycle.value.phase) }
        assertEquals("***", prefs.getString("checkpoint", ""))
    }

    @Test fun invalidWalkingSpeedKeepsTheManualRestMode() {
        prefs.edit().putInt("walking-kmh", 0).putString("rest-mode", "REST").commit()
        boot {
            assertEquals(DemoDevice.DEFAULT_WALKING_KMH, it.walkingSpeedKmh.value, .0001)
            assertEquals(EmulatorRestMode.REST, it.restMode.value)
        }
        assertEquals(0, prefs.getInt("walking-kmh", -1))
    }

    @Test fun invalidRestModeKeepsTheManualSpeed() {
        prefs.edit().putBoolean("rest-mode", false).putFloat("walking-kmh", 5.25f).commit()
        boot {
            assertEquals(EmulatorRestMode.SCENARIO, it.restMode.value)
            assertEquals(5.25, it.walkingSpeedKmh.value, .0001)
        }
        assertFalse(prefs.getBoolean("rest-mode", true))
    }

    @Test fun missingCheckpointIsAFreshBoot() {
        boot { assertEquals(HikeStateMsg.IDLE, it.lifecycle.value.phase) }
        assertTrue(prefs.getString("checkpoint", null).orEmpty().isNotBlank())
    }

    @Test fun anUnknownSeedFlagCannotRepopulateAnArchive() {
        assertTrue(shouldSeedDemo(null))
        assertTrue(shouldSeedDemo(false))
        assertFalse(shouldSeedDemo(true))
        assertFalse(shouldSeedDemo("false"))
        assertFalse(shouldSeedDemo(0))
    }
}
