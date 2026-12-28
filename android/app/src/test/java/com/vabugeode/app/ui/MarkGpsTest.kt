package com.vabugeode.app.ui

import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.VirtualTransport
import com.vabugeode.app.ui.screens.markGps
import com.vabugeode.app.ui.screens.gpsSleeping
import com.vabugeode.app.model.PowerMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MarkGpsTest {
    @Test fun previewRequiresFreshTrustedGpsAndBothCoordinates() = runTest {
        val device = DemoDevice(backgroundScope).also { it.restart(historyMin = 1) }
        val link = VirtualTransport(backgroundScope, device)
        val repo = ProtocolDeviceRepository(backgroundScope, link, emptyList())
        repo.connect(); advanceTimeBy(5_000)
        val live = requireNotNull(repo.status.value)
        assertNotNull(live.markGps(true))
        val camp = live.copy(mode = PowerMode.CAMP, gps = live.gps.copy(fix = GpsFix.OFF))
        assertTrue(camp.gpsSleeping())
        assertNull(camp.markGps(true))
        assertFalse(camp.copy(recording = false).gpsSleeping())
        assertFalse(camp.copy(alerts = Proto.AL_SPOOF).gpsSleeping())
        assertFalse(camp.copy(mode = PowerMode.MOVING).gpsSleeping())
        assertNotNull(live.copy(mode = PowerMode.CAMP).markGps(true))
        assertNull(live.markGps(false))
        assertNull(live.copy(alerts = Proto.AL_SPOOF).markGps(true))
        assertNull(live.copy(gps = live.gps.copy(spoof = true)).markGps(true))
        assertNull(live.copy(gps = live.gps.copy(uncertain = true)).markGps(true))
        assertNull(live.copy(gps = live.gps.copy(fix = GpsFix.OFF)).markGps(true))
        assertNull(live.copy(gps = live.gps.copy(fix = GpsFix.SEARCHING)).markGps(true))
        assertNull(live.copy(positionSource = PositionSource.PDR).markGps(true))
        assertNull(live.copy(positionSource = PositionSource.START).markGps(true))
        assertNull(live.copy(lat = null).markGps(true))
        assertNull(live.copy(lon = 181.0).markGps(true))
        assertNull(live.copy(lat = 0.0, lon = 0.0).markGps(true))
    }
}
