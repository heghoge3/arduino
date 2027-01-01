package com.vabugeode.app.ui

import android.os.Looper
import com.vabugeode.app.data.Source
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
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
class EmulatorPowerLifecycleTest {
    @Test fun changingSourceInTheRealViewModelSuspendsOnlyTheHiddenIdleEmulator() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val vm = AppViewModel(app)
        val main = shadowOf(Looper.getMainLooper())
        assertEquals(Source.GADGET, vm.link.source.value)
        assertEquals(HikeStateMsg.IDLE, vm.demo.lifecycle.value.phase)
        val start = vm.demo.statusMsg(0).timeUtc
        val prefs = app.getSharedPreferences("emulator-v2", 0)
        val saved = prefs.getString("checkpoint", null)
        assertNotNull(saved)
        vm.link.setForeground(true)
        main.idleFor(Duration.ofSeconds(60))
        assertEquals(start, vm.demo.statusMsg(0).timeUtc)
        assertEquals(saved, prefs.getString("checkpoint", null))
        vm.link.setForeground(false)
        main.idleFor(Duration.ofSeconds(60))
        assertEquals(start, vm.demo.statusMsg(0).timeUtc)
        vm.link.setForeground(true)
        vm.link.setSource(Source.EMULATOR)
        main.idleFor(Duration.ofSeconds(3))
        assertEquals(VIRTUAL_ID, vm.repo.currentTransport.key)
        val seen = vm.demo.statusMsg(0).timeUtc
        assertTrue(seen >= start + 120L * vm.demo.speed.value)
        assertNotEquals(saved, prefs.getString("checkpoint", null))
        vm.link.setSource(Source.GADGET)
        main.idleFor(Duration.ofSeconds(10))
        assertEquals(seen, vm.demo.statusMsg(0).timeUtc)
        vm.link.setForeground(false)
    }
}
