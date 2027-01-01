package com.vabugeode.app.data

import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.BeaconMsg
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.transport.GadgetScanner
import com.vabugeode.app.transport.GattBackoff
import com.vabugeode.app.transport.GattRetry
import com.vabugeode.app.transport.NoTransport
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GattRetryTest {
    private class TestBle(scope: TestScope) : Transport, GattRetry, GadgetScanner {
        override val key = "tracker"
        override val deviceName = "ПОЛИМЕР"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>()
        override val found = MutableStateFlow<Map<String, FoundGadget>>(emptyMap())
        override val scanning = MutableStateFlow(false)
        override val error = MutableStateFlow<String?>(null)
        override fun start() { scanning.value = true }
        override fun stop() { scanning.value = false }
        fun beacon(n: Long) {
            val msg = BeaconMsg(1, 0, 0, 5.0, 80, 7, 1010.0, 0, 1, 0)
            found.value = mapOf(key to FoundGadget(key, deviceName, -55, msg, n))
        }

        private val retry = GattBackoff { scope.testScheduler.currentTime }
        override fun retryInMs() = retry.retryInMs()
        var connects = 0
        override fun connect() {
            check(state.value == LinkState.DISCONNECTED)
            retry.started()
            connects++
            state.value = LinkState.CONNECTING
        }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray) = false
        fun error133() {
            retry.failed()
            disconnect()
        }

        private val prefs = object : LinkPrefs {
            override var source = Source.GADGET
            override var gadgetId: String? = key
            override var gadgetName: String? = deviceName
            override var firstConnectionPending = false
        }
        private val repo = ProtocolDeviceRepository(scope.backgroundScope, NoTransport, emptyList())
        val link = LinkManager(scope.backgroundScope, repo, prefs, this, NoTransport, { this }, { _, _ -> this })
    }

    @Test fun backoffIsCappedAndClearedOnSuccess() {
        val retry = GattBackoff { 0L }
        repeat(5) { n ->
            assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 8000L)[n], retry.failed())
            retry.started()
            assertNull(retry.retryInMs())
        }
        retry.reset()
        assertEquals(1000L, retry.failed())
    }

    @Test fun beaconsAndPeriodicTimerRespectTheSameCooldown() = runTest {
        val ble = TestBle(this)
        ble.link.setForeground(true)
        advanceTimeBy(7_500)
        ble.error133()
        repeat(9) { n ->
            ble.beacon(n.toLong())
            advanceTimeBy(100)
        }
        assertEquals(1, ble.connects)
        advanceTimeBy(101)
        assertEquals(2, ble.connects)
        ble.error133()
        runCurrent()
        ble.link.setForeground(false)
        advanceTimeBy(16_000)
        assertEquals(2, ble.connects)
        ble.link.setForeground(true)
        ble.link.setForeground(true)
        runCurrent()
        assertEquals(3, ble.connects)
    }

    @Test fun manualRetrySupersedesTheTimerAndForgetCancelsTheNextRetry() = runTest {
        val ble = TestBle(this)
        ble.link.setForeground(true)
        runCurrent()
        ble.error133()
        runCurrent()
        ble.link.connectNow()
        ble.link.connectNow()
        advanceTimeBy(1_100)
        assertEquals(2, ble.connects)
        ble.error133()
        runCurrent()
        ble.link.forget()
        advanceTimeBy(9_000)
        assertEquals(2, ble.connects)
    }
}
