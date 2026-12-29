package com.vabugeode.app.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.vabugeode.app.log.AppLog
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.Proto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun hasScanAccess(context: Context): Boolean {
    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    return if (Build.VERSION.SDK_INT >= 31) {
        granted(Manifest.permission.BLUETOOTH_SCAN) && granted(Manifest.permission.BLUETOOTH_CONNECT)
    } else granted(Manifest.permission.ACCESS_FINE_LOCATION) ||
        (Build.VERSION.SDK_INT < 29 && granted(Manifest.permission.ACCESS_COARSE_LOCATION))
}

/** Фильтр по заголовку маячка, для фонового поиска ещё и по адресу выбранного прибора. */
@SuppressLint("MissingPermission")
class BleScanner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val scanMode: Int = ScanSettings.SCAN_MODE_LOW_LATENCY,
    private val address: String? = null,
) : GadgetScanner {
    override val found = MutableStateFlow<Map<String, FoundGadget>>(emptyMap())
    override val scanning = MutableStateFlow(false)
    override val error = MutableStateFlow<String?>(null)

    private var cleaner: Job? = null
    private var callback: ScanCallback? = null
    private var observingAdapter = false
    private val adapterEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!observingAdapter || intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                    stopScan()
                    error.value = "Bluetooth выключен"
                }
                BluetoothAdapter.STATE_ON -> start()
            }
        }
    }

    private fun newCallback() = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (callback !== this) return
            try {
                val data = result.scanRecord?.getManufacturerSpecificData(Proto.COMPANY_ID) ?: return
                val beacon = Codec.decodeBeacon(data) ?: return
                // A result already queued by Android can arrive after access was revoked.
                if (!ensureScanAccess()) return
                val id = result.device.address
                if (address != null && id != address) return
                // Android may deliver a batch late or out of order. The beacon counter wraps
                // and restarts, so compare the radio timestamps separately for each address.
                val now = SystemClock.elapsedRealtimeNanos()
                val received = result.timestampNanos.takeIf { it in 1..now } ?: now
                val age = now - received
                if (age >= MAX_AGE_NS || received <= (found.value[id]?.seenElapsedNanos ?: -1L)) return
                val name = result.scanRecord?.deviceName ?: "vabuGEOde"
                val seenAtMs = System.currentTimeMillis() - age / 1_000_000L
                found.value = found.value + (id to FoundGadget(id, name, result.rssi, beacon, seenAtMs, received))
            } catch (_: SecurityException) {
                stop()
                error.value = NO_ACCESS
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            if (callback !== this) return
            // Publish the newest valid frame first so a resolved fault in this batch stays quiet.
            results.sortedByDescending { it.timestampNanos }.forEach { onScanResult(0, it) }
        }

        override fun onScanFailed(errorCode: Int) {
            if (callback !== this) return
            AppLog.e("SCAN", "поиск не запустился, код $errorCode")
            stopScan()
            error.value = "Поиск не запустился (код $errorCode)"
        }
    }

    private fun ensureScanAccess(): Boolean {
        if (hasScanAccess(context)) return true
        stop()
        error.value = NO_ACCESS
        return false
    }

    override fun start() {
        if (!ensureScanAccess()) return
        if (scanning.value) return
        try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter != null && !observingAdapter) {
                // Системное защищённое событие приходит от Bluetooth-процесса.
                ContextCompat.registerReceiver(context, adapterEvents, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED)
                observingAdapter = true
            }
            if (adapter == null || !adapter.isEnabled) {
                error.value = if (adapter == null) "В телефоне нет Bluetooth" else "Bluetooth выключен"
                return
            }
            val scanner = adapter.bluetoothLeScanner ?: run {
                error.value = "Bluetooth не готов"
                return
            }
            val filter = ScanFilter.Builder()
                .setManufacturerData(
                    Proto.COMPANY_ID,
                    byteArrayOf(Proto.VERSION.toByte(), Proto.BEACON_TAG.toByte()),
                    byteArrayOf(-1, -1),
                )
                .apply { if (address != null) setDeviceAddress(address) }
                .build()
            val settings = ScanSettings.Builder().setScanMode(scanMode).build()
            val current = newCallback()
            callback = current
            error.value = null
            scanner.startScan(listOf(filter), settings, current)
            if (callback !== current) return
        } catch (_: SecurityException) {
            stop()
            error.value = NO_ACCESS
            return
        } catch (_: IllegalStateException) {
            reset()
            error.value = "Bluetooth не готов"
            return
        } catch (_: IllegalArgumentException) {
            reset()
            error.value = "Не удалось настроить поиск Bluetooth"
            return
        }
        scanning.value = true
        AppLog.d("SCAN", "поиск запущен, режим $scanMode")
        // В фоне слушаем один адрес. Давность маячка уже проверяет служба.
        if (address != null) return
        cleaner = scope.launch {
            while (isActive) {
                delay(10_000)
                val cutoff = SystemClock.elapsedRealtimeNanos() - MAX_AGE_NS
                found.value = found.value.filterValues { (it.seenElapsedNanos ?: 0L) > cutoff }
            }
        }
    }

    private fun reset() {
        callback = null
        cleaner?.cancel()
        cleaner = null
        scanning.value = false
        found.value = emptyMap()
    }

    override fun stop() {
        if (observingAdapter) {
            observingAdapter = false
            context.unregisterReceiver(adapterEvents)
        }
        stopScan()
    }

    private fun stopScan() {
        val old = callback ?: return
        reset()
        try {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(old)
        } catch (_: SecurityException) {
        } catch (_: IllegalStateException) {
            // Bluetooth выключили во время поиска
        }
    }

    private companion object {
        const val MAX_AGE_NS = 120_000_000_000L
        const val NO_ACCESS = "Нет разрешения на поиск Bluetooth"
    }
}
