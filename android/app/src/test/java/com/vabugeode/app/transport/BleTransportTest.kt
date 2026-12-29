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
import com.vabugeode.app.data.PhoneLocation
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.InfoMsg
import com.vabugeode.app.protocol.Proto
import java.util.UUID
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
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
        var refusal = BluetoothStatusCodes.SUCCESS
        val commands = mutableListOf<ByteArray>()

        @Implementation(minSdk = 33)
        override fun writeCharacteristic(c: BluetoothGattCharacteristic, value: ByteArray, type: Int): Int {
            commands += value.copyOf()
            return super.writeCharacteristic(c, value, type)
        }

        @Implementation(minSdk = 33)
        fun writeDescriptor(descriptor: BluetoothGattDescriptor, value: ByteArray): Int {
            writes += descriptor
            return refusal
        }
    }

    private data class Setup(
        val t: BleTransport, val g: BluetoothGatt, val stack: DelayedGatt,
        val cb: BluetoothGattCallback, val command: BluetoothGattCharacteristic,
        val descriptors: List<BluetoothGattDescriptor>,
    )

    private fun TestScope.startSetup(): Setup {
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
        return Setup(t, g, stack, cb, command, descriptors)
    }

    private fun TestScope.startSubscriptions(): Setup = startSetup().apply {
        cb.onMtuChanged(g, 247, 0)
        runCurrent()
        cb.onServicesDiscovered(g, 0)
        runCurrent()
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun abandonedGattClosesWhenOwnerIsClearedBeforeDisconnectCallback() = runTest {
        val (t, g, stack, cb, _, d) = startSubscriptions()
        for (descriptor in d) {
            cb.onDescriptorWrite(g, descriptor, 0)
            runCurrent()
        }
        assertEquals(LinkState.CONNECTED, t.state.value)
        // The user changed devices, then closed the screen. onCleared only sees the new one.
        t.disconnect()
        backgroundScope.cancel()
        runCurrent()
        assertTrue(stack.isClosed)
        assertEquals(LinkState.DISCONNECTED, t.state.value)
        cb.onConnectionStateChange(g, 133, BluetoothProfile.STATE_DISCONNECTED)
        assertNull(t.retryInMs())
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun missingDisconnectCallbackUsesOneTimeoutAndLeavesNextAttemptAlone() = runTest {
        val (t, g, stack, cb, _, d) = startSubscriptions()
        for (descriptor in d) {
            cb.onDescriptorWrite(g, descriptor, 0)
            runCurrent()
        }
        t.disconnect()
        advanceTimeBy(1_000)
        t.disconnect()
        advanceTimeBy(999)
        assertFalse(stack.isClosed)
        advanceTimeBy(2)
        assertTrue(stack.isClosed)
        t.connect()
        cb.onConnectionStateChange(g, 133, BluetoothProfile.STATE_DISCONNECTED)
        advanceTimeBy(3_000)
        assertEquals(LinkState.CONNECTING, t.state.value)
        t.close()
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun temporaryEncryptionFailureRetriesOnlyFailedSubscription() = runTest {
        val (t, g, stack, cb, _, d) = startSubscriptions()
        cb.onDescriptorWrite(g, d[0], 0)
        runCurrent()
        cb.onDescriptorWrite(g, d[1], BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION)
        runCurrent()
        assertEquals(LinkState.CONNECTING, t.state.value)
        assertFalse(t.send(byteArrayOf(1)))
        advanceTimeBy(249)
        assertEquals(d, stack.writes)
        advanceTimeBy(2)
        assertEquals(d + d[1], stack.writes)
        cb.onDescriptorWrite(g, d[1], 0)
        runCurrent()
        assertEquals(LinkState.CONNECTED, t.state.value)
        assertNull(t.retryInMs())
        t.close()
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun refusedDescriptorWriteHasBoundedRetriesThenClosesAndBacksOff() = runTest {
        val (t, g, stack, cb, _, d) = startSubscriptions()
        stack.refusal = BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY
        cb.onDescriptorWrite(g, d[0], 0)
        runCurrent()
        advanceTimeBy(751)
        assertEquals(listOf(d[0], d[1], d[1], d[1]), stack.writes)
        assertTrue(stack.isClosed)
        assertEquals(LinkState.DISCONNECTED, t.state.value)
        assertTrue(t.retryInMs()!! in 1..1000L)
        t.connect()
        val next = gatt(t)
        cb.onDescriptorWrite(g, d[1], 0)
        runCurrent()
        assertEquals(LinkState.CONNECTING, t.state.value)
        shadowOf(next).gattCallback.onConnectionStateChange(next, 8, BluetoothProfile.STATE_DISCONNECTED)
        assertTrue(shadowOf(next).isClosed)
        assertTrue(t.retryInMs()!! in 1001..2000L)
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun disconnectDuringSubscriptionDelayCannotRetryOnNewConnection() = runTest {
        val (t, g, stack, cb, _, d) = startSubscriptions()
        cb.onDescriptorWrite(g, d[0], BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION)
        runCurrent()
        cb.onConnectionStateChange(g, 8, BluetoothProfile.STATE_DISCONNECTED)
        assertTrue(t.retryInMs()!! > 0)
        t.connect()
        advanceTimeBy(1000)
        assertEquals(listOf(d[0]), stack.writes)
        assertTrue(stack.isClosed)
        assertEquals(LinkState.CONNECTING, t.state.value)
        t.close()
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun cancelWhileWaitingForEncryptionStopsRetriesWithoutStartingRecovery() = runTest {
        val (t, g, stack, cb, _, d) = startSubscriptions()
        cb.onDescriptorWrite(g, d[0], BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION)
        runCurrent()
        t.disconnect()
        assertTrue(stack.isClosed)
        assertEquals(LinkState.DISCONNECTED, t.state.value)
        cb.onDescriptorWrite(g, d[0], 0)
        advanceTimeBy(3000)
        assertEquals(listOf(d[0]), stack.writes)
        assertNull(t.retryInMs())
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun missingResponseAnd133NeverRepeatDescriptorOnOldGatt() = runTest {
        for (error in listOf(null, 133)) {
            val (t, g, stack, cb, _, d) = startSubscriptions()
            if (error != null) cb.onDescriptorWrite(g, d[0], error)
            advanceTimeBy(6000)
            assertEquals(listOf(d[0]), stack.writes)
            assertTrue(stack.isClosed)
            assertNotNull(t.retryInMs())
            cb.onDescriptorWrite(g, d[0], 0)
            assertEquals(LinkState.DISCONNECTED, t.state.value)
        }
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun lateMtuWrongDescriptorAndUnrelatedWritesCannotCompletePendingOperation() = runTest {
        val (t, g, stack, cb, command, descriptors) = startSetup()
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

    @Config(shadows = [DelayedGatt::class], sdk = [34, 35])
    @Test fun explicitDisconnectReleasesAnInFlightWriteWithoutSubmittingAQueuedMark() = runTest {
        val (t, g, stack, cb, command, descriptors) = startSubscriptions()
        descriptors.forEach { cb.onDescriptorWrite(g, it, 0); runCurrent() }
        val first = async { t.send(byteArrayOf(1)) }
        runCurrent()
        var submissions = 0
        val queued = async { t.sendOnce(byteArrayOf(2), { true }) { submissions++ } }
        runCurrent()
        t.disconnect()
        runCurrent()
        assertTrue(first.isCompleted)
        assertFalse(first.await())
        assertTrue(queued.isCompleted)
        assertFalse(queued.await())
        cb.onCharacteristicWrite(g, command, 0)
        runCurrent()
        assertEquals(0, submissions)
        assertFalse(stack.isClosed)
        cb.onConnectionStateChange(g, 0, BluetoothProfile.STATE_DISCONNECTED)
        assertTrue(stack.isClosed)
    }

    @Config(shadows = [DelayedGatt::class], sdk = [34, 35])
    @Test fun noNewDeletionOrOneShotCommandCanStartWhileWaitingForDisconnectCallback() = runTest {
        val (t, g, _, cb, _, descriptors) = startSubscriptions()
        descriptors.forEach { cb.onDescriptorWrite(g, it, 0); runCurrent() }
        t.disconnect()
        var submissions = 0
        val deletion = async { t.sendDeletion(byteArrayOf(1)) { submissions++ } }
        val mark = async { t.sendOnce(byteArrayOf(2), { true }) { submissions++ } }
        runCurrent()
        assertEquals(0, submissions)
        assertTrue(deletion.isCompleted)
        assertTrue(mark.isCompleted)
        assertFalse(deletion.await())
        assertFalse(mark.await())
        advanceTimeBy(2_001)
        assertEquals(LinkState.DISCONNECTED, t.state.value)
    }

    @Config(shadows = [DelayedGatt::class], sdk = [34, 35])
    @Test fun lateNotificationsAreIgnoredAndRequestedDisconnectDoesNotTriggerBackoff() = runTest {
        val (t, g, stack, cb, _, descriptors) = startSubscriptions()
        descriptors.forEach { cb.onDescriptorWrite(g, it, 0); runCurrent() }
        val packets = mutableListOf<Packet>()
        backgroundScope.launch { t.incoming.collect { packets.add(it) } }
        runCurrent()
        cb.onCharacteristicChanged(g, descriptors[0].characteristic, byteArrayOf(1))
        runCurrent()
        assertEquals(1, packets.size)
        t.disconnect()
        cb.onCharacteristicChanged(g, descriptors[0].characteristic, byteArrayOf(2))
        cb.onCharacteristicChanged(g, descriptors[1].characteristic, byteArrayOf(3))
        runCurrent()
        assertEquals(1, packets.size)
        cb.onConnectionStateChange(g, 133, BluetoothProfile.STATE_DISCONNECTED)
        assertTrue(stack.isClosed)
        assertNull(t.retryInMs())
        t.connect()
        cb.onConnectionStateChange(g, 0, BluetoothProfile.STATE_DISCONNECTED)
        assertEquals(LinkState.CONNECTING, t.state.value)
        t.close()
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun androidErrorDuringRequestedDisconnectDoesNotDelayTheNextConnection() = runTest {
        val (t, g, _, cb, _, descriptors) = startSubscriptions()
        descriptors.forEach { cb.onDescriptorWrite(g, it, 0); runCurrent() }
        t.disconnect()
        cb.onConnectionStateChange(g, 133, BluetoothProfile.STATE_DISCONNECTED)
        assertEquals(LinkState.DISCONNECTED, t.state.value)
        assertNull(t.retryInMs())
    }

    @Config(shadows = [DelayedGatt::class])
    @Test fun markRechecksInsideGattQueueAndNeverRetriesAnAcceptedWrite() = runTest {
        val (t, g, _, cb, command, descriptors) = startSubscriptions()
        descriptors.forEach { cb.onDescriptorWrite(g, it, 0); runCurrent() }
        val first = async { t.send(byteArrayOf(1)) }
        var allowed = true
        var submissions = 0
        val queued = async { t.sendOnce(byteArrayOf(2), { allowed }) { submissions++ } }
        runCurrent()
        allowed = false
        cb.onCharacteristicWrite(g, command, 0)
        runCurrent()
        assertTrue(first.await())
        assertFalse(queued.await())
        assertEquals(0, submissions)
        val mark = async { t.sendOnce(byteArrayOf(3), { true }) { submissions++ } }
        runCurrent()
        cb.onCharacteristicWrite(g, command, BluetoothGatt.GATT_FAILURE)
        advanceTimeBy(1_000)
        assertTrue(mark.isCompleted)
        assertFalse(mark.await())
        assertEquals(1, submissions)
        t.close()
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

    private fun TestScope.beginPhoneEvidence(initialAge: Long): Pair<Setup, ProtocolDeviceRepository> {
        val setup = startSubscriptions()
        val (t, g, stack, cb, command, descriptors) = setup
        descriptors.forEach { cb.onDescriptorWrite(g, it, 0); runCurrent() }
        val repo = ProtocolDeviceRepository(backgroundScope, t, emptyList(),
            elapsedMs = { testScheduler.currentTime })
        runCurrent()
        repeat(8) { cb.onCharacteristicWrite(g, command, 0); runCurrent() }
        assertTrue(stack.commands.any { Codec.decodeCmd(it) == Cmd.GetInfo })
        repo.phonePosition = { PhoneLocation.Fix(59.934, 30.335, 30, initialAge, 1) }
        val info = InfoMsg(0, 1, 25, 1, 10, 100, 90, 0, null, emptyList())
        cb.onCharacteristicChanged(g, descriptors[1].characteristic, Codec.encode(info))
        runCurrent()
        // The OTA capability query has a separate codec. Acknowledge it before the position write.
        repeat(8) {
            if (stack.positions().isEmpty()) {
                cb.onCharacteristicWrite(g, command, 0)
                runCurrent()
            }
        }
        assertEquals(initialAge, stack.positions().single().ageMs)
        return setup to repo
    }

    private fun DelayedGatt.positions() = commands.mapNotNull {
        runCatching { Codec.decodeCmd(it) }.getOrNull() as? Cmd.PhoneEvidence
    }

    @Config(shadows = [DelayedGatt::class], sdk = [34, 35])
    @Test fun retryAfterCongestionIncludesTheDelayInsideGatt() = runTest {
        val (setup, _) = beginPhoneEvidence(1_200)
        val (t, g, stack, cb, command) = setup
        cb.onCharacteristicWrite(g, command, BluetoothGatt.GATT_CONNECTION_CONGESTED)
        runCurrent()
        advanceTimeBy(151)
        runCurrent()
        assertEquals(listOf(1_200L, 1_350L), stack.positions().map { it.ageMs })
        t.close()
    }

    @Config(shadows = [DelayedGatt::class], sdk = [34, 35])
    @Test fun retryCannotResendARecentlyExpiredFixAfterPairing() = runTest {
        val (setup, _) = beginPhoneEvidence(29_800)
        val (t, g, stack, cb, command) = setup
        shadowOf(g.device).setBondState(android.bluetooth.BluetoothDevice.BOND_NONE)
        cb.onCharacteristicWrite(g, command, BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION)
        runCurrent()
        advanceTimeBy(1_000)
        shadowOf(g.device).setBondState(android.bluetooth.BluetoothDevice.BOND_BONDED)
        advanceTimeBy(501)
        runCurrent()
        assertEquals(1, stack.positions().size)
        assertEquals(LinkState.CONNECTED, t.state.value)
        t.close()
    }

    @Config(shadows = [DelayedGatt::class], sdk = [34, 35])
    @Test fun retryCannotSendThePositionAfterTheActivityStops() = runTest {
        val (setup, repo) = beginPhoneEvidence(1_200)
        val (t, g, stack, cb, command) = setup
        cb.onCharacteristicWrite(g, command, BluetoothGatt.GATT_CONNECTION_CONGESTED)
        runCurrent()
        repo.foreground = false
        advanceTimeBy(151)
        runCurrent()
        assertEquals(1, stack.positions().size)
        assertEquals(LinkState.CONNECTED, t.state.value)
        t.close()
    }

    @Config(shadows = [DelayedGatt::class], sdk = [34, 35])
    @Test fun retryCannotSendAfterPermissionDowngrade() = runTest {
        val (setup, repo) = beginPhoneEvidence(1_200)
        val (t, g, stack, cb, command) = setup
        cb.onCharacteristicWrite(g, command, BluetoothGatt.GATT_CONNECTION_CONGESTED)
        runCurrent()
        repo.phonePositionAllowed = { false }
        advanceTimeBy(151)
        runCurrent()
        assertEquals(1, stack.positions().size)
        assertEquals(LinkState.CONNECTED, t.state.value)
        t.close()
    }
}
