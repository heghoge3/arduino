package com.vabugeode.app.ui

import android.os.Looper
import com.vabugeode.app.data.Source
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoggingChoiceTest {
    @Test fun emulatorChoiceDoesNotConfigureTheRealDeviceOnReturn() {
        val app = RuntimeEnvironment.getApplication()
        val diag = app.getSharedPreferences("diag", 0)
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val vm = AppViewModel(app)
        val main = shadowOf(Looper.getMainLooper())
        assertNull(vm.repo.debugLog)
        assertTrue(vm.debugLog.value)
        vm.link.setSource(Source.EMULATOR)
        main.idleFor(Duration.ofMillis(100))
        vm.setDebugLog(false)
        assertFalse(vm.debugLog.value)
        assertEquals(false, vm.repo.demoDebugLog)
        assertNull(vm.repo.debugLog)
        assertFalse(diag.contains("debug"))
        vm.link.setSource(Source.GADGET)
        main.idleFor(Duration.ofMillis(100))
        assertTrue(vm.debugLog.value)
        vm.setDebugLog(true)
        vm.link.setSource(Source.EMULATOR)
        main.idleFor(Duration.ofMillis(100))
        assertFalse(vm.debugLog.value)
        assertEquals(true, vm.repo.debugLog)
        assertFalse(diag.getBoolean("debug_emulator", true))
        assertTrue(diag.getBoolean("debug", false))
    }

    @Test fun existingPreferencesRemainBoundToThePhysicalDevice() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("diag", 0).edit().putBoolean("debug", false).commit()
        val vm = AppViewModel(app)
        assertEquals(false, vm.repo.debugLog)
        assertFalse(vm.debugLog.value)
        assertNull(vm.repo.demoDebugLog)
    }
}
