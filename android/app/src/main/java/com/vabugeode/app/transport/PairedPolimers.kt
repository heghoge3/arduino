package com.vabugeode.app.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import com.vabugeode.app.protocol.Proto

/** A system bond is a connection candidate, not evidence of a recent beacon. */
internal data class PairedPolimer(val address: String, val name: String)

internal fun isPolimerName(name: String?): Boolean =
    name?.trim()?.let { it.equals("vabuGEOde", true) || it.equals("ПОЛИМЕР", true) ||
        it.equals("POLIMER", true) } == true

/** null means the system list could not be read. An empty list authorizes normal discovery. */
@SuppressLint("MissingPermission")
internal fun pairedPolimers(context: Context): List<PairedPolimer>? {
    if (!hasScanAccess(context)) return null
    return try {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!adapter.isEnabled) return null
        (adapter.bondedDevices ?: return null).mapNotNull { device ->
            if (device.type == BluetoothDevice.DEVICE_TYPE_CLASSIC) return@mapNotNull null
            val name = device.name
            // Cached service identity also works when the user has renamed the device.
            if (!isPolimerName(name) && device.uuids?.any { it.uuid == Proto.SERVICE } != true)
                return@mapNotNull null
            PairedPolimer(device.address, name?.trim()?.takeIf(::isPolimerName) ?: "ПОЛИМЕР")
        }.sortedBy { it.address }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}
