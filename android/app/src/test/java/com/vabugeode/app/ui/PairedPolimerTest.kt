package com.vabugeode.app.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.ParcelUuid
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.App
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.protocol.BeaconMsg
import com.vabugeode.app.transport.BleScanner
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.ui.components.AppPermissions
import com.vabugeode.app.ui.screens.FirstConnectionScreen
import kotlinx.coroutines.CompletableDeferred
import com.vabugeode.app.transport.pairedPolimers
import com.vabugeode.app.ui.theme.VabuTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class PairedPolimerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication()
    private val adapter: BluetoothAdapter get() = app.getSystemService(BluetoothManager::class.java)!!.adapter

    private fun device(suffix: String, name: String, type: Int = BluetoothDevice.DEVICE_TYPE_LE): BluetoothDevice {
        return adapter.getRemoteDevice("AA:BB:CC:DD:$suffix").also {
            shadowOf(it).setType(type)
            shadowOf(it).setName(name)
            shadowOf(it).setBondState(BluetoothDevice.BOND_BONDED)
        }
    }

    private fun setup(vararg devices: BluetoothDevice) {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        shadowOf(adapter).setBondedDevices(devices.toSet())
    }

    private fun start(): AppViewModel {
        app.getSharedPreferences("link", 0).edit().clear().commit()
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { App(vm) } }
        step()
        compose.onNodeWithText("Включите ПОЛИМЕР").assertIsDisplayed()
        compose.onNodeWithContentDescription("Перейти к подключению").performClick()
        return vm
    }

    private fun step() {
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(150)
    }

    private fun await(text: String) {
        compose.waitUntil(10000) {
            step()
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(1600)
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val folder = File("build/screenshots").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun onlyKnownBondsWithAccess() {
        val known = device("01:01", "vabuGEOde")
        val renamed = device("02:02", "Custom")
        shadowOf(renamed).setUuids(arrayOf(ParcelUuid(Proto.SERVICE)))
        setup(known, renamed, device("03:03", "Headset"), device("04:04", "POLIMER PLUS"),
            device("05:05", "POLIMER", BluetoothDevice.DEVICE_TYPE_CLASSIC))
        assertEquals(listOf(known.address, renamed.address), pairedPolimers(app)?.map { it.address })
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        assertNull(pairedPolimers(app))
    }

    @Test fun savedDeviceRequiresATapButNotAnAdvertisement() {
        val known = device("12:34", "vabuGEOde")
        setup(known)
        val vm = start()
        await("Прибор уже сопряжён")
        assertNull(vm.link.selectedId.value)
        compose.onNodeWithText(known.address, substring = true).assertDoesNotExist()
        val choose = compose.onNodeWithText("Подключить · 12:34").assertIsDisplayed()
        capture("paired-found")
        choose.performClick()
        compose.waitUntil(5000) { step(); vm.link.selectedId.value == known.address }
        assertNull(vm.link.lastBeacon.value)
        assertTrue(vm.link.firstConnectionPending.value)
        step()
        capture("paired-connecting")
        compose.onNodeWithText("Отмена").assertIsDisplayed().performClick()
        await("Прибор уже сопряжён")
        assertNull(vm.link.selectedId.value)
        assertEquals(known.address, pairedPolimers(app)?.single()?.address)
    }

    @Test fun removedBondCannotBeSelectedFromOldList() {
        setup(device("12:34", "ПОЛИМЕР"))
        val vm = start()
        await("Прибор уже сопряжён")
        shadowOf(adapter).setBondedDevices(emptySet())
        compose.onNodeWithText("Подключить · 12:34").performClick()
        await("Откройте меню")
        assertNull(vm.link.selectedId.value)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowLargeTextSupportsMultipleChoicesAndOrdinaryPairing() {
        RuntimeEnvironment.setFontScale(1.8f)
        setup(device("12:34", "vabuGEOde"), device("56:78", "ПОЛИМЕР"))
        val vm = start()
        await("Выберите ПОЛИМЕР")
        assertNull(vm.link.selectedId.value)
        compose.onNodeWithText("Подключить · 12:34").assertIsDisplayed()
        capture("paired-large")
        compose.onNodeWithText("Подключить · 56:78").assertExists()
        compose.onRoot().performTouchInput { swipeUp(startY = height * .92f, endY = height * .62f) }
        compose.mainClock.advanceTimeBy(1200)
        compose.onNodeWithText("Подключить · 56:78").assertIsDisplayed()
        val other = compose.onNodeWithText("Искать другой прибор").assertIsDisplayed()
        capture("paired-large-end")
        other.performClick()
        await("Откройте меню")
        assertNull(vm.link.selectedId.value)
    }

    @org.robolectric.annotation.Implements(BluetoothAdapter::class)
    class DeniedBonds : org.robolectric.shadows.ShadowBluetoothAdapter() {
        var attempts = 0

        @org.robolectric.annotation.Implementation
        override fun getBondedDevices(): Set<BluetoothDevice> {
            attempts++
            throw IllegalStateException("Bluetooth service restarted during bond lookup")
        }
    }

    @Test
    @Config(shadows = [DeniedBonds::class])
    fun failureToReadBondedDevicesDoesNotCountAsAConfirmedEmptyList() {
        setup(device("12:34", "ПОЛИМЕР"))
        val vm = start()
        await("Откройте меню")
        assertTrue((shadowOf(adapter) as DeniedBonds).attempts > 0)
        val nearby = "AA:BB:CC:DD:56:78"
        val beacon = BeaconMsg(1, Proto.B_WINDOW, 0, 21.7, 10, 0, null, 0, 0, 0)
        val scanner = vm.link.scanner.value as BleScanner
        scanner.found.value = mapOf(nearby to FoundGadget(nearby, "vabuGEOde", -50, beacon, System.currentTimeMillis()))
        repeat(12) { step() }
        assertNull(vm.link.selectedId.value)
        compose.onNodeWithText("ПОЛИМЕР · 56:78").assertIsDisplayed().performClick()
        assertEquals(nearby, vm.link.selectedId.value)
    }

    private fun delayedBondLookup(hasBond: Boolean) {
        if (hasBond) setup(device("12:34", "vabuGEOde")) else setup()
        app.getSharedPreferences("link", 0).edit().clear().commit()
        val vm = AppViewModel(app)
        val gate = CompletableDeferred<Unit>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                FirstConnectionScreen(
                    vm, AppPermissions(bluetooth = true, location = false, notifications = false),
                    onStartPairing = {}, onArchive = {},
                    readPaired = { gate.await(); pairedPolimers(it) },
                    onFinished = {},
                )
            }
        }
        step()
        compose.onNodeWithContentDescription("Перейти к подключению").performClick()
        val other = "AA:BB:CC:DD:56:78"
        val beacon = BeaconMsg(1, Proto.B_WINDOW, 0, 21.7, 10, 0, null, 0, 0, 0)
        val scanner = vm.link.scanner.value as BleScanner
        scanner.found.value = mapOf(other to FoundGadget(other, "vabuGEOde", -50, beacon, System.currentTimeMillis()))
        repeat(10) { step() }
        assertNull("Auto-selection started before Android finished reading bonds", vm.link.selectedId.value)
        gate.complete(Unit)
        repeat(10) { step() }
        if (hasBond) {
            compose.onNodeWithText("Подключить · 12:34").assertIsDisplayed()
            assertNull(vm.link.selectedId.value)
            compose.onNodeWithText("Искать другой прибор").performClick()
            repeat(10) { step() }
        }
        assertEquals(other, vm.link.selectedId.value)
    }

    @Test fun delayedKnownDeviceTakesPriorityOverANearbyBeacon() = delayedBondLookup(true)
    @Test fun delayedEmptyBondListStillAllowsNormalAutoPairing() = delayedBondLookup(false)

    private val other = "AA:BB:CC:DD:56:78"

    private fun advertise(vm: AppViewModel) {
        val beacon = BeaconMsg(1, Proto.B_WINDOW, 0, 21.7, 10, 0, null, 0, 0, 0)
        val scanner = vm.link.scanner.value as BleScanner
        scanner.found.value = mapOf(other to FoundGadget(other, "vabuGEOde", -50, beacon, System.currentTimeMillis()))
    }

    private fun firstVisit(
        owner: androidx.lifecycle.LifecycleOwner,
        read: suspend (android.content.Context) -> List<com.vabugeode.app.transport.PairedPolimer>?,
    ): AppViewModel {
        app.getSharedPreferences("link", 0).edit().clear().commit()
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                VabuTheme {
                    FirstConnectionScreen(
                        vm, AppPermissions(bluetooth = true, location = false, notifications = false),
                        onStartPairing = {}, onArchive = {}, readPaired = read, onFinished = {},
                    )
                }
            }
        }
        step()
        compose.onNodeWithContentDescription("Перейти к подключению").performClick()
        repeat(3) { step() }
        return vm
    }

    @Test fun missingChosenBondMustNotSilentlyChooseAnotherNearbyPolimer() {
        setup(device("12:34", "ПОЛИМЕР"))
        val vm = firstVisit(compose.activity) { pairedPolimers(it) }
        advertise(vm)
        shadowOf(adapter).setBondedDevices(emptySet())
        compose.onNodeWithText("Подключить · 12:34").performClick()
        repeat(12) { step() }
        assertNull(vm.link.selectedId.value)
        capture("paired-bond-missing")
        compose.onNodeWithText("ПОЛИМЕР · 56:78").assertIsDisplayed().performClick()
        assertEquals(other, vm.link.selectedId.value)
    }

    private fun lateBondResult(pause: Boolean) {
        val known = device("12:34", "ПОЛИМЕР")
        setup(known)
        val gate = CompletableDeferred<Unit>()
        var rereading = false
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
        }
        owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
        val vm = firstVisit(owner) {
            val result = pairedPolimers(it)
            if (rereading) gate.await()
            result
        }
        rereading = true
        compose.onNodeWithText("Подключить · 12:34").performClick()
        repeat(2) { step() }
        assertNull(vm.link.selectedId.value)
        if (pause) owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.CREATED
        else shadowOf(adapter).setState(BluetoothAdapter.STATE_OFF)
        gate.complete(Unit)
        ShadowLooper.idleMainLooper()
        repeat(3) { step() }
        assertNull(vm.link.selectedId.value)
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.CREATED
        step()
        owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
        repeat(4) { step() }
        compose.onNodeWithText("Подключить · 12:34").assertIsDisplayed().performClick()
        repeat(3) { step() }
        assertEquals(known.address, vm.link.selectedId.value)
    }

    @Test fun pausedBeforePairedLookupResumesRequiresAnotherTap() = lateBondResult(true)
    @Test fun bluetoothOffBeforePairedLookupResumesRequiresAnotherTap() = lateBondResult(false)

    @Test fun lostScanPermissionCannotSaveACachedFirstChoice() {
        setup()
        val vm = firstVisit(compose.activity) { pairedPolimers(it) }
        advertise(vm)
        repeat(2) { step() }
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)
        repeat(10) { step() }
        assertNull(vm.link.selectedId.value)
    }

    @Test fun switchingToTheLocalArchiveDuringDiscoveryMustNotConnect() {
        setup()
        val vm = firstVisit(compose.activity) { pairedPolimers(it) }
        advertise(vm)
        repeat(2) { step() }
        vm.link.setLocalArchive(true)
        repeat(10) { step() }
        assertNull(vm.link.selectedId.value)
    }
}
