package com.vabugeode.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.os.Bundle
import com.vabugeode.app.R
import com.vabugeode.app.data.*
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.Channel
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.transport.GadgetScanner
import com.vabugeode.app.transport.NoTransport
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HikeWidgetConnectionTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = AppWidgetManager.getInstance(app)
    private val host = shadowOf(manager)
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"
    private val start = 1_798_000_000L
    private val widget = HikeProgressWidget()

    @After fun reset() = widget.onDisabled(app)
    private fun addWidget() = host.createWidget(HikeProgressWidget::class.java, R.layout.hike_progress_widget)
    private fun label(id: Int) = host.getViewFor(id).contentDescription.toString()

    private class Sender(override val key: String) : Transport {
        override val deviceName = "Secret name"
        override val state = MutableStateFlow(LinkState.DISCONNECTED)
        override val incoming = MutableSharedFlow<Packet>()
        var connections = 0
        var sends = 0
        override fun connect() { connections++ }
        override fun disconnect() { state.value = LinkState.DISCONNECTED }
        override suspend fun send(data: ByteArray): Boolean { sends++; return true }
        suspend fun emit(msg: DeviceMsg) = incoming.emit(Packet(Channel.EVENT, Codec.encode(msg)))
    }

    private inner class Rig(scope: TestScope) {
        var starts = 0
        val scanner = object : GadgetScanner {
            override val found = MutableStateFlow<Map<String, FoundGadget>>(emptyMap())
            override val scanning = MutableStateFlow(false)
            override val error = MutableStateFlow<String?>(null)
            override fun start() { starts++; scanning.value = true }
            override fun stop() { scanning.value = false }
        }
        val model = DemoDevice(scope.backgroundScope)
        val prefs = SharedLinkPrefs(app).apply { source = Source.GADGET; gadgetId = a }
        val senders = mutableMapOf<String, Sender>()
        val repo = ProtocolDeviceRepository(scope.backgroundScope, NoTransport, emptyList(),
            elapsedMs = { scope.testScheduler.currentTime })
        val link = LinkManager(scope.backgroundScope, repo, prefs, scanner, NoTransport,
            { scanner }, { id, _ -> Sender(id).also { senders[id] = it } })
        val active get() = senders.getValue(link.selectedId.value!!)
        fun status(seq: Int, meters: Long = 5520L) = model.statusMsg(seq).copy(
            timeUtc = start + seq, distanceM = meters, steps = 7345, flags = Proto.F_RECORDING or Proto.F_TIME_SYNCED,
            lat = 39.6789, lon = 17.1234,
        )
        suspend fun identify(version: Int = 17, hike: Long = start) {
            active.emit(InfoMsg(0, 1, version, 1, 100, 100, 80, 0, hike, emptyList()))
        }
    }

    @Test fun noWidgetNoSubscriptionAndAHomeWidgetOnlyConsumesExistingStatuses() = runTest {
        val rig = Rig(this)
        runCurrent()
        val users = rig.repo.status.subscriptionCount.value
        val source = rig.active
        source.state.value = LinkState.CONNECTED
        runCurrent()
        rig.identify()
        runCurrent()
        assertTrue(rig.repo.firmwareConfirmed.value)
        source.emit(rig.status(1))
        runCurrent()
        assertTrue(rig.repo.statusFresh.value)
        assertEquals(users, rig.repo.status.subscriptionCount.value)
        val writes = source.sends
        val id = addWidget()
        runCurrent()
        assertEquals(users + 1, rig.repo.status.subscriptionCount.value)
        assertFalse(label(id), label(id).contains("5,52"))
        source.emit(rig.status(2))
        runCurrent()
        val one = label(id)
        assertTrue(one, one.contains("5,52 км") && one.contains("7 345 шагов"))
        for (value in listOf(a, source.deviceName, "39.6789", "17.1234")) assertFalse(one.contains(value))
        source.emit(rig.status(2, 9000L))
        runCurrent()
        assertEquals(one, label(id))
        source.emit(rig.status(3, 5600L))
        runCurrent()
        rig.link.setForeground(false)
        runCurrent()
        assertTrue(label(id), label(id).contains("5,60 км"))
        assertEquals(writes, source.sends)
        assertEquals(0, source.connections)
        assertEquals(0, rig.starts)
        val final = label(id)
        source.state.value = LinkState.DISCONNECTED
        runCurrent()
        assertEquals(final, label(id))
        widget.onDeleted(app, intArrayOf(id))
        widget.onDisabled(app)
        runCurrent()
        assertEquals(users, rig.repo.status.subscriptionCount.value)
        println("Disabled/added/removed status consumers: $users -> ${users + 1} -> $users. No new scans, connects or writes")
    }

    @Test fun privateHostForgetAndDemoNeverReuseARealReading() = runTest {
        val rig = Rig(this)
        runCurrent()
        val users = rig.repo.status.subscriptionCount.value
        val id = addWidget()
        runCurrent()
        val source = rig.active
        source.state.value = LinkState.CONNECTED
        runCurrent()
        rig.identify()
        runCurrent()
        source.emit(rig.status(1))
        runCurrent()
        assertTrue(label(id), label(id).contains("5,52"))
        fun options(category: Int) = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, category)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 240)
        }
        widget.onAppWidgetOptionsChanged(app, manager, id, options(AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD))
        runCurrent()
        assertFalse(label(id).contains("5,52"))
        assertEquals(users, rig.repo.status.subscriptionCount.value)
        widget.onAppWidgetOptionsChanged(app, manager, id, options(AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN))
        runCurrent()
        assertFalse(label(id).contains("5,52"))
        source.emit(rig.status(2))
        runCurrent()
        assertTrue(label(id), label(id).contains("5,52"))
        rig.link.choose(FoundGadget(b, "Other", -60, rig.model.beaconMsg(), 1))
        runCurrent()
        assertFalse(label(id).contains("5,52"))
        source.emit(rig.status(3))
        runCurrent()
        assertFalse(label(id).contains("5,52"))
        rig.active.state.value = LinkState.CONNECTED
        runCurrent()
        rig.identify()
        runCurrent()
        rig.active.emit(rig.status(1, 2000))
        runCurrent()
        assertTrue(label(id), label(id).contains("2,00"))
        rig.link.forget()
        runCurrent()
        assertFalse(label(id).contains("2,00"))
        rig.link.setSource(Source.EMULATOR)
        runCurrent()
        assertFalse(label(id).contains("2,00"))
    }

    @Test fun modernDeviceMustConfirmTheHikeAndEndingClearsPreviousData() = runTest {
        val id = addWidget()
        val rig = Rig(this)
        runCurrent()
        val source = rig.active
        source.state.value = LinkState.CONNECTED
        runCurrent()
        rig.identify(40)
        runCurrent()
        source.emit(rig.status(1))
        runCurrent()
        assertFalse(label(id).contains("5,52"))
        suspend fun phase(phase: Int, revision: Long) {
            source.emit(HikeStateMsg(phase, HikeStateMsg.SNAPSHOT, revision, start, 0, 0))
            runCurrent()
        }
        phase(HikeStateMsg.ACTIVE, 1)
        source.emit(rig.status(2))
        runCurrent()
        assertTrue(label(id), label(id).contains("5,52"))
        phase(HikeStateMsg.ENDED, 2)
        assertFalse(label(id).contains("5,52"))
        source.emit(rig.status(3, 8000))
        runCurrent()
        assertFalse(label(id).contains("8,00"))
    }

    @Test fun reconnectCanReuseACounterButInSessionReplayCannotReplaceTheReading() = runTest {
        val rig = Rig(this)
        val id = addWidget()
        val source = rig.active
        suspend fun connect() {
            source.state.value = LinkState.CONNECTED
            runCurrent()
            rig.identify()
            runCurrent()
        }
        runCurrent()
        connect()
        source.emit(rig.status(7, 1200))
        runCurrent()
        assertTrue(label(id), label(id).contains("1,20"))
        source.state.value = LinkState.DISCONNECTED
        runCurrent()
        connect()
        source.emit(rig.status(7, 1600))
        runCurrent()
        assertEquals(1.6, rig.repo.status.value!!.distanceKm, .001)
        source.emit(rig.status(7, 8400))
        runCurrent()
        rig.link.setForeground(false)
        runCurrent()
        assertTrue(label(id), label(id).contains("1,60"))
        println("Fresh reconnect reusing counter 7: 1.20 -> 1.60 km, replay 8.40 km ignored")
    }

    @Test fun pauseAndAClockBeforeTheHikeLeaveTheLastReadingIntact() = runTest {
        val rig = Rig(this)
        val id = addWidget()
        val source = rig.active
        runCurrent()
        source.state.value = LinkState.CONNECTED
        runCurrent()
        rig.identify(40)
        runCurrent()
        source.emit(HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 1, start, 0, 0))
        runCurrent()
        source.emit(rig.status(1))
        runCurrent()
        assertTrue(label(id), label(id).contains("5,52"))
        source.emit(rig.status(2, 5650))
        runCurrent()
        source.emit(rig.status(3, 7800).copy(flags = Proto.F_TIME_SYNCED))
        runCurrent()
        val paused = label(id)
        assertTrue(paused, paused.contains("5,65"))
        source.emit(rig.status(4, 8000).copy(timeUtc = start - 1))
        runCurrent()
        assertEquals(paused, label(id))
        source.emit(rig.status(5, 6000))
        runCurrent()
        source.state.value = LinkState.DISCONNECTED
        runCurrent()
        assertTrue(label(id), label(id).contains("6,00"))
        println("After pause: 5.65 km. Rejected pre-hike reading. Resume + disconnect: 6.00 km")
    }

    @Test fun twoCardsUseOneListenerAndReaddingWithoutAYieldStartsEmpty() = runTest {
        val rig = Rig(this)
        runCurrent()
        val users = rig.repo.status.subscriptionCount.value
        val id1 = addWidget()
        val id2 = addWidget()
        runCurrent()
        assertEquals(users + 1, rig.repo.status.subscriptionCount.value)
        val source = rig.active
        source.state.value = LinkState.CONNECTED
        runCurrent()
        rig.identify()
        runCurrent()
        source.emit(rig.status(1))
        runCurrent()
        assertTrue(label(id1), label(id1).contains("5,52"))
        assertEquals(label(id1), label(id2))
        val wide = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 240)
        }
        widget.onAppWidgetOptionsChanged(app, manager, id1, wide)
        runCurrent()
        assertTrue(label(id1), label(id1).contains("5,52"))
        assertEquals(label(id1), label(id2))
        widget.onDeleted(app, intArrayOf(id2))
        runCurrent()
        assertEquals(users + 1, rig.repo.status.subscriptionCount.value)
        widget.onDeleted(app, intArrayOf(id1))
        widget.onDisabled(app)
        widget.onUpdate(app, manager, intArrayOf(id1, id2))
        runCurrent()
        assertEquals(users + 1, rig.repo.status.subscriptionCount.value)
        assertFalse(label(id1).contains("5,52"))
        source.emit(rig.status(2, 6300))
        runCurrent()
        assertTrue(label(id1), label(id1).contains("6,30"))
        widget.onDisabled(app)
        runCurrent()
        assertEquals(users, rig.repo.status.subscriptionCount.value)
        println("Two cards + resize: one shared listener. Immediate remove/re-add starts empty until 6.30 km arrives")
    }
}
