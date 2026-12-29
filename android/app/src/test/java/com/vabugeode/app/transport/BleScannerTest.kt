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

    @Suppress("DEPRECATION")
    @Config(sdk = [34, 35])
    @Test fun queuedResultAfterNearbyDeviceRevocationCannotReachTheDeviceListOrTriggerPairing() = runTest {
        val app = RuntimeEnvironment.getApplication()
        val adapter = app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        shadowOf(adapter).setEnabled(true)
        val scan = Manifest.permission.BLUETOOTH_SCAN
        val connect = Manifest.permission.BLUETOOTH_CONNECT
        val payload = com.vabugeode.app.protocol.Codec.encodeBeacon(
            com.vabugeode.app.protocol.BeaconMsg(1, 0, 0, null, 86, 7, null, 0, 1, 0))
        val raw = byteArrayOf((payload.size + 3).toByte(), -1, -1, -1) + payload
        val record = android.bluetooth.le.ScanRecord::class.java
            .getDeclaredMethod("parseFromBytes", ByteArray::class.java)
            .apply { isAccessible = true }.invoke(null, raw) as android.bluetooth.le.ScanRecord
        val address = "AA:BB:CC:DD:EE:01"
        val scanner = BleScanner(app, backgroundScope)
        try {
            for (revoked in listOf(scan, connect)) {
                shadowOf(app).grantPermissions(scan, connect)
                scanner.start()
                val radio = shadowOf(adapter.bluetoothLeScanner)
                val old = radio.scanCallbacks.single()
                val frame = android.bluetooth.le.ScanResult(adapter.getRemoteDevice(address), record, -65, 0)
                shadowOf(app).denyPermissions(revoked)
                old.onScanResult(1, frame)
                assertTrue(scanner.found.value.isEmpty())
                assertFalse(scanner.scanning.value)
                assertTrue(scanner.error.value.orEmpty().contains("разрешения"))
                assertTrue(radio.scanCallbacks.isEmpty())
                shadowOf(app).grantPermissions(revoked)
                scanner.start()
                old.onScanResult(1, frame)
                assertTrue(scanner.found.value.isEmpty())
                radio.scanCallbacks.single().onScanResult(1, frame)
                assertEquals(86, scanner.found.value.getValue(address).beacon.battPct)
                scanner.stop()
            }
        } finally { scanner.stop() }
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
