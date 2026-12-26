package com.vabugeode.app.transport
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Looper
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
    @Test fun bluetoothPowerCycleRestartsOnlyAnActiveSearch() = runTest {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        val adapter = app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        fun power(on: Boolean) {
            shadowOf(adapter).setEnabled(on)
            val state = if (on) BluetoothAdapter.STATE_ON else BluetoothAdapter.STATE_OFF
            app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, state))
            shadowOf(Looper.getMainLooper()).idle()
        }
        power(true)
        val scanner = BleScanner(app, backgroundScope)
        scanner.start()
        assertTrue(scanner.scanning.value)
        power(false)
        assertFalse(scanner.scanning.value)
        assertNotNull(scanner.error.value)
        power(true)
        assertTrue(scanner.scanning.value)
        assertNull(scanner.error.value)
        scanner.stop()
        power(false)
        power(true)
        assertFalse(scanner.scanning.value)
    }

    @Test fun lateFailureCannotCancelNewScan() = runTest {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        val adapter = app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        shadowOf(adapter).setEnabled(true)
        val scanner = BleScanner(app, backgroundScope)
        scanner.start()
        val old = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
        scanner.stop()
        scanner.start()
        old.onScanFailed(2)
        assertTrue(scanner.scanning.value)
        assertNull(scanner.error.value)
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)
        scanner.start()
        assertFalse(scanner.scanning.value)
        assertNotNull(scanner.error.value)
    }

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
