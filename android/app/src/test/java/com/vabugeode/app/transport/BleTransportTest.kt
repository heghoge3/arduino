package com.vabugeode.app.transport

import android.Manifest
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Proto
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBluetoothGatt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class BleTransportTest {
    private fun enableBluetooth() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
    }

    private fun gatt(t: BleTransport): BluetoothGatt =
        BleTransport::class.java.getDeclaredField("gatt").run {
            isAccessible = true
            get(t) as BluetoothGatt
        }

    // API 33+ descriptor write is absent from the default shadow. Hold all callbacks
    // until the test delivers them, like a delayed Bluetooth stack.
    @Implements(BluetoothGatt::class)
    class DelayedGatt : ShadowBluetoothGatt() {
        val writes = mutableListOf<BluetoothGattDescriptor>()

        @Implementation(minSdk = 33)
        fun writeDescriptor(descriptor: BluetoothGattDescriptor, value: ByteArray): Int {
            writes += descriptor
            return BluetoothStatusCodes.SUCCESS
        }
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun lateMtuWrongDescriptorAndUnrelatedWritesCannotCompletePendingOperation() = runTest {
        enableBluetooth()
        val t = BleTransport(RuntimeEnvironment.getApplication(), backgroundScope, "AA:BB:CC:DD:EE:01", "test")
        t.connect()
        val g = gatt(t)
        val stack = shadowOf(g) as DelayedGatt
        val cb = stack.gattCallback
        stack.gattCallback = object : BluetoothGattCallback() {}
        val service = BluetoothGattService(Proto.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val command = BluetoothGattCharacteristic(Proto.CHAR_COMMAND,
            BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE)
        service.addCharacteristic(command)
        val descriptors = listOf(Proto.CHAR_STATUS, Proto.CHAR_EVENT).map { uuid ->
            val c = BluetoothGattCharacteristic(uuid, BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
            val d = BluetoothGattDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"),
                BluetoothGattDescriptor.PERMISSION_WRITE)
            c.addDescriptor(d)
            service.addCharacteristic(c)
            stack.allowCharacteristicNotification(c)
            d
        }
        stack.addDiscoverableService(service)
        cb.onConnectionStateChange(g, 0, BluetoothProfile.STATE_CONNECTED)
        runCurrent()
        advanceTimeBy(5_001)
        cb.onMtuChanged(g, 247, 0)
        runCurrent()
        assertTrue(stack.writes.isEmpty())
        assertEquals(LinkState.CONNECTING, t.state.value)
        cb.onServicesDiscovered(g, 0)
        runCurrent()
        assertEquals(listOf(descriptors[0]), stack.writes)
        cb.onDescriptorWrite(g, descriptors[0], 0)
        runCurrent()
        assertEquals(descriptors, stack.writes)
        cb.onDescriptorWrite(g, descriptors[0], 0)
        cb.onCharacteristicWrite(g, command, 0)
        runCurrent()
        assertEquals(LinkState.CONNECTING, t.state.value)
        cb.onDescriptorWrite(g, descriptors[1], 0)
        runCurrent()
        assertEquals(LinkState.CONNECTED, t.state.value)

        val send = async { t.send(byteArrayOf(1)) }
        runCurrent()
        cb.onCharacteristicWrite(g, descriptors[1].characteristic, 0)
        cb.onMtuChanged(g, 247, 0)
        runCurrent()
        assertFalse(send.isCompleted)
        cb.onCharacteristicWrite(g, command, 0)
        runCurrent()
        assertTrue(send.await())

        var submissions = 0
        val deletion = async { t.sendDeletion(byteArrayOf(2)) { submissions++ } }
        runCurrent()
        assertEquals(1, submissions)
        advanceTimeBy(5_001)
        assertFalse(deletion.await())
        assertEquals(1, submissions)
        assertEquals(LinkState.DISCONNECTED, t.state.value)
        assertTrue(stack.isClosed)
        cb.onCharacteristicWrite(g, command, 0)
        assertFalse(t.send(byteArrayOf(3)))
    }

    @Test fun overflowingReceiverClosesTransferInsteadOfSilentlyDroppingAnEvent() = runTest {
        enableBluetooth()
        val t = BleTransport(RuntimeEnvironment.getApplication(), backgroundScope, "AA:BB:CC:DD:EE:02", "test")
        t.connect()
        val g = gatt(t)
        val callback = shadowOf(g).gattCallback
        val event = BluetoothGattCharacteristic(Proto.CHAR_EVENT, BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
        backgroundScope.launch { t.incoming.collect { awaitCancellation() } }
        runCurrent()
        repeat(8193) { callback.onCharacteristicChanged(g, event, byteArrayOf(1)) }
        assertEquals(LinkState.DISCONNECTED, t.state.value)
        assertTrue(shadowOf(g).isClosed)
        assertTrue(t.lastError.value.orEmpty().contains("буфер"))
    }

    @Test
    fun waitsForCampBeaconAndEventuallyTimesOut() = runTest {
        enableBluetooth()
        val t = BleTransport(RuntimeEnvironment.getApplication(), backgroundScope, "90:DA:72:47:5B:E9", "test")
        t.connect()
        runCurrent()
        advanceTimeBy(60_001)
        assertEquals(LinkState.CONNECTING, t.state.value)
        advanceTimeBy(30_000)
        assertEquals(LinkState.DISCONNECTED, t.state.value)
    }

    @Test
    fun oldTimeoutAndCallbackCannotCloseNewAttempt() = runTest {
        enableBluetooth()
        val t = BleTransport(RuntimeEnvironment.getApplication(), backgroundScope, "90:DA:72:47:5B:E9", "test")
        t.connect()
        runCurrent()
        val old = gatt(t)
        val cb = shadowOf(old).gattCallback
        advanceTimeBy(60_000)
        cb.onConnectionStateChange(old, 133, BluetoothProfile.STATE_DISCONNECTED)
        t.connect()
        runCurrent()
        advanceTimeBy(30_001) // срок первой попытки истёк, новая ещё ждёт маячок
        assertEquals(LinkState.CONNECTING, t.state.value)
        cb.onConnectionStateChange(old, 133, BluetoothProfile.STATE_DISCONNECTED)
        assertEquals(LinkState.CONNECTING, t.state.value)
        t.disconnect()
        advanceTimeBy(2_001)
        assertEquals(LinkState.DISCONNECTED, t.state.value)
    }
}
