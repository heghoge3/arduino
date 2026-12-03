package com.vabugeode.app.transport
import android.Manifest
import com.vabugeode.app.ui.components.AppPermissions
import com.vabugeode.app.ui.components.requests
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class BleScannerTest {
    @Test fun firstLaunchWithoutBluetoothPermissionDoesNotTouchProtectedAdapter()=runTest {
        val app=RuntimeEnvironment.getApplication()
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN)
        val scanner=BleScanner(app,backgroundScope)
        scanner.start()
        assertFalse(com.vabugeode.app.ui.components.bluetoothOn(app))
        assertFalse(scanner.scanning.value)
        assertTrue(scanner.error.value!!.contains("разрешения"))
    }
    @Test fun approximateLocationAndNearbyDevicesAreEnoughOnAndroid14() {
        val app=RuntimeEnvironment.getApplication()
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)
        assertTrue(com.vabugeode.app.ui.components.hasBlePermissions(app))
    }

    @Test fun nearbyDevicesWorkWithoutPhoneLocationOnAndroid14() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        assertTrue(com.vabugeode.app.ui.components.hasBlePermissions(app))
    }

    @Test fun startupRequestsOnlyMissingPermissionsSupportedByAndroid() {
        val missing = AppPermissions(bluetooth = false, location = false, notifications = false)
        assertEquals(
            listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            missing.requests(30),
        )
        assertEquals(5, missing.requests(34).size)
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), AppPermissions(true, true, false).requests(34))
    }
}
