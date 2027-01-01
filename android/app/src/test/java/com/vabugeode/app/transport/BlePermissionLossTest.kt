package com.vabugeode.app.transport

import android.Manifest
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Proto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBluetoothGatt
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35], shadows = [BlePermissionLossTest.PolicyGatt::class])
@OptIn(ExperimentalCoroutinesApi::class)
class BlePermissionLossTest {
    @Implements(BluetoothGatt::class)
    class PolicyGatt : ShadowBluetoothGatt() {
        var policy = BluetoothStatusCodes.SUCCESS
        val descriptors = mutableListOf<BluetoothGattDescriptor>()
        val commands = mutableListOf<Byte>()

        @Implementation(minSdk = 33)
        fun writeDescriptor(descriptor: BluetoothGattDescriptor, value: ByteArray): Int {
            descriptors += descriptor
            return policy
        }

        @Implementation(minSdk = 33)
        override fun writeCharacteristic(c: BluetoothGattCharacteristic, value: ByteArray, type: Int): Int {
            commands += value.first()
            return policy
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private fun TestScope.subscribe(t: BleTransport): Pair<BluetoothGatt, PolicyGatt> {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        t.connect()
        val g = BleTransport::class.java.getDeclaredField("gatt").run { isAccessible = true; get(t) as BluetoothGatt }
        val stack = shadowOf(g) as PolicyGatt
        val cb = stack.gattCallback
        val service = BluetoothGattService(Proto.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(BluetoothGattCharacteristic(Proto.CHAR_COMMAND,
            BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE))
        for (uuid in listOf(Proto.CHAR_STATUS, Proto.CHAR_EVENT)) {
            val c = BluetoothGattCharacteristic(uuid, BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
            c.addDescriptor(BluetoothGattDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"),
                BluetoothGattDescriptor.PERMISSION_WRITE))
            service.addCharacteristic(c)
            stack.allowCharacteristicNotification(c)
        }
        stack.addDiscoverableService(service)
        cb.onConnectionStateChange(g, 0, BluetoothProfile.STATE_CONNECTED)
        runCurrent()
        // The default shadow may also deliver these callbacks automatically.
        cb.onMtuChanged(g, 247, 0)
        runCurrent()
        cb.onServicesDiscovered(g, 0)
        runCurrent()
        assertEquals(1, stack.descriptors.size)
        return g to stack
    }

    private fun TestScope.transport() = BleTransport(app, backgroundScope, "AA:BB:CC:DD:EE:01", "test")

    private fun TestScope.ready(t: BleTransport): Pair<BluetoothGatt, PolicyGatt> {
        val (g, stack) = subscribe(t)
        for (i in 0..1) {
            stack.gattCallback.onDescriptorWrite(g, stack.descriptors[i], 0)
            runCurrent()
        }
        assertEquals(LinkState.CONNECTED, t.state.value)
        return g to stack
    }

    @Test fun immediateSubscriptionDenialDoesNotRetryOrEnterRadioBackoff() = runTest {
        val t = transport()
        try {
            val (g, stack) = subscribe(t)
            stack.policy = BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION
            stack.gattCallback.onDescriptorWrite(g, stack.descriptors.single(), 0)
            advanceTimeBy(1_000)
            assertEquals(2, stack.descriptors.size)
            assertTrue(stack.isClosed)
            assertEquals(LinkState.DISCONNECTED, t.state.value)
            assertNull(t.retryInMs())
            assertTrue(t.lastError.value.orEmpty().contains("разрешения"))
            ready(t)
            assertNull(t.lastError.value)
        } finally { t.close() }
    }

    @Test fun deniedCommandIsNotRetriedAndOldCallbacksCannotTearDownRecovery() = runTest {
        val t = transport()
        try {
            val (g, stack) = ready(t)
            stack.policy = BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION
            assertFalse(t.send(byteArrayOf(42)))
            assertEquals(listOf(42.toByte()), stack.commands)
            assertTrue(stack.isClosed)
            assertTrue(t.lastError.value.orEmpty().contains("разрешения"))
            ready(t)
            stack.gattCallback.onConnectionStateChange(g, 133, BluetoothProfile.STATE_DISCONNECTED)
            assertEquals(LinkState.CONNECTED, t.state.value)
            assertNull(t.lastError.value)
        } finally { t.close() }
    }

    @Test fun deniedDeletionHasNoReceiptAndTheLinkIsReleased() = runTest {
        val t = transport()
        try {
            val (_, stack) = ready(t)
            stack.policy = BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION
            var accepted = 0
            assertFalse(t.sendDeletion(byteArrayOf(27)) { accepted++ })
            assertEquals(0, accepted)
            assertEquals(listOf(27.toByte()), stack.commands)
            assertTrue(stack.isClosed)
        } finally { t.close() }
    }

    @Test fun sameNumberInAsyncGattCallbackMeansUnsupportedRequestNotMissingPermission() = runTest {
        val t = transport()
        try {
            val (g, stack) = ready(t)
            val send = async { t.sendOnce(byteArrayOf(1), { true }, {}) }
            runCurrent()
            val command = g.getService(Proto.SERVICE).getCharacteristic(Proto.CHAR_COMMAND)
            assertEquals(BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION,
                BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED)
            stack.gattCallback.onCharacteristicWrite(g, command, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED)
            assertFalse(send.await())
            assertEquals(LinkState.CONNECTED, t.state.value)
            assertFalse(stack.isClosed)
            assertNull(t.lastError.value)
        } finally { t.close() }
    }
}
