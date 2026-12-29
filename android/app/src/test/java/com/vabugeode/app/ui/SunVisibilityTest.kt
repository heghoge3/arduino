package com.vabugeode.app.ui

import androidx.lifecycle.viewModelScope
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.model.*
import com.vabugeode.app.transport.NoTransport
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SunVisibilityTest {
    private val now = Instant.parse("2026-11-27T08:32:00Z").toEpochMilli()
    private val status = DeviceStatus(
        now, PowerMode.CAMP, true,
        GpsState(GpsFix.OFF, 0, 0, Double.NaN, 0.0, 0.0, null, emptyList(), false, 0),
        EnvState(10.0, 10.0, 50.0, 1000.0, 80.0, 0.0),
        PowerState(3.9, 5.0, 70, false, 10.0, 5.0),
        0, 0.0, 0.0, PositionSource.NONE, 59.93, 30.31, timeSynced = true,
    )

    private fun await(condition: () -> Boolean) {
        var attempts = 1600
        while (!condition() && attempts-- > 0) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
        assertTrue(condition())
    }

    @Test fun shareAcrossScreensDropStaleResultsAndResumeAtNewPosition() {
        val app = RuntimeEnvironment.getApplication()
        check(app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01").commit())
        val vm = AppViewModel(app)
        try {
            vm.repo.use(NoTransport)
            ShadowLooper.idleMainLooper()
            vm.repo.status.value = status
            val a = vm.viewModelScope.launch { vm.sun.collect {} }
            val b = vm.viewModelScope.launch { vm.sun.collect {} }
            await { vm.sun.value != null }
            val initial = vm.sun.value!!
            a.cancel()
            ShadowLooper.idleMainLooper(6, TimeUnit.SECONDS)
            assertSame(initial, vm.sun.value)
            b.cancel()
            ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
            assertSame(initial, vm.sun.value)
            ShadowLooper.idleMainLooper(4, TimeUnit.SECONDS)
            await { vm.sun.value == null }
            val later = now + 86_400_000L
            vm.repo.status.value = status.copy(timeUtcMs = later, lat = 35.681, lon = 139.76)
            ShadowLooper.idleMainLooper(6, TimeUnit.SECONDS)
            assertNull(vm.sun.value)
            val seen = mutableListOf<SunSchedule?>()
            vm.viewModelScope.launch { vm.sun.collect { seen += it } }
            await { seen.any { it != null } }
            val first = seen.filterNotNull().first()
            assertNotEquals(initial, first)
            val sunset = first.next(SunSchedule.Kind.SUNSET, later)!!
            assertTrue(sunset.timeMs - later in 1 until 86_400_000L)
            vm.repo.status.value = status.copy(lat = null)
            await { vm.sun.value == null }
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
