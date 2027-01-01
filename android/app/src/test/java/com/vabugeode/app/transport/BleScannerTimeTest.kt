package com.vabugeode.app.transport

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.os.SystemClock
import com.vabugeode.app.protocol.BeaconMsg
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.Proto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@Suppress("DEPRECATION")
internal fun scanFrame(adapter: BluetoothAdapter, id: String, ns: Long, alerts: Int = 0, count: Int = 1): ScanResult {
    val data = Codec.encodeBeacon(BeaconMsg(1, 0, alerts, null, 73, 7, null, 0, 1, count))
    val raw = byteArrayOf((data.size + 3).toByte(), -1, Proto.COMPANY_ID.toByte(),
        (Proto.COMPANY_ID ushr 8).toByte()) + data
    val record = ScanRecord::class.java.getDeclaredMethod("parseFromBytes", ByteArray::class.java)
        .apply { isAccessible = true }.invoke(null, raw) as ScanRecord
    return ScanResult(adapter.getRemoteDevice(id), record, -65, ns)
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class BleScannerTimeTest {
    private val app = RuntimeEnvironment.getApplication()
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"

    private fun TestScope.search(only: String? = null): BleScanner {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setEnabled(true)
        return BleScanner(app, backgroundScope, address = only).also {
            it.start()
            runCurrent()
            assertTrue(it.scanning.value)
        }
    }

    @Test fun outOfOrderBatchCannotClearFreshSdWarningAndOtherDeviceKeepsItsOwnTime() = runTest {
        val scanner = search()
        try {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(25))
            val now = SystemClock.elapsedRealtimeNanos()
            val callback = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
            callback.onBatchScanResults(mutableListOf(
                scanFrame(adapter, a, now, Proto.AL_SD_ERROR, 0),
                scanFrame(adapter, b, now - 20_000_000_000, 0, 8),
                scanFrame(adapter, a, now - 10_000_000_000, 0, 255),
            ))
            assertEquals(8, scanner.found.value.getValue(b).beacon.counter)
            assertEquals(Proto.AL_SD_ERROR, scanner.found.value.getValue(a).beacon.alerts)
            // Counter wrap and reboot are legal. A later clear must still work.
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            callback.onScanResult(1, scanFrame(adapter, a, SystemClock.elapsedRealtimeNanos(), 0, 0))
            assertEquals(0, scanner.found.value.getValue(a).beacon.alerts)
        } finally { scanner.stop() }
    }

    @Test fun oneBatchPublishesOnlyLatestValidSummaryPerDevice() = runTest {
        val scanner = search()
        try {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(25))
            val now = SystemClock.elapsedRealtimeNanos()
            val changes = mutableListOf<Int>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                scanner.found.collect { all -> all[a]?.let { changes += it.beacon.alerts } }
            }
            val callback = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
            callback.onBatchScanResults(mutableListOf(
                scanFrame(adapter, a, now - 20_000_000_000, Proto.AL_SD_ERROR),
                scanFrame(adapter, a, now, 0),
                scanFrame(adapter, a, now - 10_000_000_000, Proto.AL_SD_ERROR),
            ))
            assertEquals(listOf(0), changes)
        } finally { scanner.stop() }
    }

    @Test fun expiredBackgroundResultCannotMasqueradeAsLive() = runTest {
        val scanner = search(a)
        try {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(140))
            val callback = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
            callback.onScanResult(1, scanFrame(adapter, a, SystemClock.elapsedRealtimeNanos() - 130_000_000_000))
            assertTrue(scanner.found.value.isEmpty())
            callback.onScanResult(1, scanFrame(adapter, a, SystemClock.elapsedRealtimeNanos()))
            assertTrue(a in scanner.found.value)
        } finally { scanner.stop() }
    }

    @Test fun delayedCallbackKeepsRadioTimeAndExpiresAfterTwoMinutesOfActualSilence() = runTest {
        val scanner = search()
        try {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(110))
            val callback = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
            callback.onScanResult(1, scanFrame(adapter, a, SystemClock.elapsedRealtimeNanos() - 105_000_000_000))
            callback.onScanResult(1, scanFrame(adapter, b, SystemClock.elapsedRealtimeNanos()))
            val items = scanner.found.value
            assertTrue(items.getValue(b).seenAtMs - items.getValue(a).seenAtMs in 104_990L..105_010L)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(20))
            advanceTimeBy(20_001)
            assertEquals(setOf(b), scanner.found.value.keys)
        } finally { scanner.stop() }
    }

    @Test fun absentTimestampDoesNotBreakDiscoveryAndStaleCallbacksCannotJoinNewSession() = runTest {
        val scanner = search()
        try {
            val old = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
            old.onScanResult(1, scanFrame(adapter, a, 0))
            assertTrue(a in scanner.found.value)
            scanner.stop()
            scanner.start()
            old.onScanResult(1, scanFrame(adapter, a, 0))
            assertTrue(scanner.found.value.isEmpty())
            val current = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
            current.onScanResult(1, scanFrame(adapter, b, 0))
            assertEquals(setOf(b), scanner.found.value.keys)
        } finally { scanner.stop() }
    }
}
