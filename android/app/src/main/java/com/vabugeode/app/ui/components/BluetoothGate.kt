package com.vabugeode.app.ui.components

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.vabugeode.app.ui.theme.Palette

private fun Context.granted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

private fun locationGranted(ctx: Context): Boolean =
    ctx.granted(Manifest.permission.ACCESS_FINE_LOCATION) ||
        (Build.VERSION.SDK_INT >= 31 || Build.VERSION.SDK_INT < 29) &&
        ctx.granted(Manifest.permission.ACCESS_COARSE_LOCATION)

fun hasBlePermissions(ctx: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 31) {
        ctx.granted(Manifest.permission.BLUETOOTH_SCAN) && ctx.granted(Manifest.permission.BLUETOOTH_CONNECT)
    } else locationGranted(ctx)

internal data class AppPermissions(val bluetooth: Boolean, val location: Boolean, val notifications: Boolean)

private fun readPermissions(ctx: Context) = AppPermissions(
    bluetooth = Build.VERSION.SDK_INT < 31 || hasBlePermissions(ctx),
    location = locationGranted(ctx),
    notifications = Build.VERSION.SDK_INT < 33 || ctx.granted(Manifest.permission.POST_NOTIFICATIONS),
)

internal val LocalAppPermissions = compositionLocalOf<AppPermissions?> { null }

internal fun AppPermissions.requests(sdk: Int): List<String> = buildList {
    if (sdk >= 31 && !bluetooth) {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_CONNECT)
    }
    if (!location) {
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    if (sdk >= 33 && !notifications) add(Manifest.permission.POST_NOTIFICATIONS)
}

@Composable
internal fun rememberAppPermissions(onGranted: () -> Unit): AppPermissions {
    val ctx = LocalContext.current
    var current by remember(ctx) { mutableStateOf(readPermissions(ctx)) }
    val restart by rememberUpdatedState(onGranted)
    fun refresh() {
        val next = readPermissions(ctx)
        val couldScan = current.bluetooth && (Build.VERSION.SDK_INT >= 31 || current.location)
        val canScan = next.bluetooth && (Build.VERSION.SDK_INT >= 31 || next.location)
        current = next
        if (!couldScan && canScan && bluetoothOn(ctx)) restart()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    LaunchedEffect(ctx) {
        val prefs = ctx.getSharedPreferences("app-permissions", Context.MODE_PRIVATE)
        if (prefs.getBoolean("initial-request", false)) return@LaunchedEffect
        prefs.edit().putBoolean("initial-request", true).apply()
        // Only permissions required for discovery belong in the first system prompt.
        val missing = current.requests(Build.VERSION.SDK_INT).filter {
            if (Build.VERSION.SDK_INT >= 31) it == Manifest.permission.BLUETOOTH_SCAN || it == Manifest.permission.BLUETOOTH_CONNECT
            else true
        }
        if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
    }
    return current
}

@Composable
internal fun PermissionWarning() {
    val ctx = LocalContext.current
    val state = LocalAppPermissions.current ?: readPermissions(ctx)
    if (state.bluetooth && state.location && state.notifications) return
    val required = !state.bluetooth || (Build.VERSION.SDK_INT < 31 && !state.location)
    Panel(accent = if (required) Palette.Warn else Palette.Outline, fill = Palette.Surface) {
        SectionLabel(if (required) "Нужны разрешения" else "Дополнительные функции", color = if (required) Palette.Warn else Palette.Geo)
        Spacer(Modifier.height(6.dp))
        val style = MaterialTheme.typography.bodyMedium
        if (!state.bluetooth) Text("Устройства поблизости — поиск и подключение по Bluetooth.", style = style, color = Palette.Text)
        if (!state.location) Text(
            if (Build.VERSION.SDK_INT < 31) "Геолокация — поиск устройства и позиция телефона."
            else "Геолокация — позиция телефона и сверка GPS.",
            style = style, color = Palette.Text,
        )
        if (!state.notifications) Text("Уведомления — тревоги от устройства.", style = style, color = Palette.Text)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) },
            shape = RoundedCornerShape(2.dp),
        ) { Text("Открыть настройки") }
    }
}

fun bluetoothOn(ctx: Context): Boolean {
    if(Build.VERSION.SDK_INT>=31 && ContextCompat.checkSelfPermission(ctx,Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED) return false
    return try { ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled==true }
    catch (_:SecurityException) {false}
}

/**
 * Показывает связь после выдачи разрешений и включения Bluetooth.
 * Восстановление разрешений доступно на вкладке гаджета.
 */
@Composable
fun BluetoothGate(onReady: () -> Unit, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val permissions = LocalAppPermissions.current ?: readPermissions(ctx)
    val granted = permissions.bluetooth && (Build.VERSION.SDK_INT >= 31 || permissions.location)
    if (!granted) return
    var enabled by remember { mutableStateOf(bluetoothOn(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { enabled = bluetoothOn(ctx) }
    val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        enabled = bluetoothOn(ctx)
        if (enabled) onReady()
    }
    when {
        !enabled -> Panel(accent = Palette.Warn) {
            SectionLabel("Bluetooth выключен", color = Palette.Warn)
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { btLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                shape = RoundedCornerShape(2.dp),
            ) { Text("Включить Bluetooth") }
        }
        else -> content()
    }
}
