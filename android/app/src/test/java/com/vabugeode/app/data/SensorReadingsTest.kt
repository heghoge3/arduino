package com.vabugeode.app.data

import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.*
import com.vabugeode.app.transport.Channel
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.Transport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SensorReadingsTest {
    private val info = InfoMsg(0, 1, 53, 1, 10, 100, 90, 0, 100, emptyList())
    private val sample = PointMsg(1793000000, null, null, 0, false, 0, null, null,
        null, null, 0.0, 0.0, null, null, 4000, 80, 8, 1.0, 100, 0.0, 4.0)

    @Test fun archivedMissingSamplesCannotTurnIntoHumidityOrPressureMinima() {
        val raw = Codec.encode(sample)
        val decoded = Codec.decodeMsg(raw) as PointMsg
        val point = decoded.toTrackPoint()
        assertTrue(point.pressureHpa.isNaN())
        assertTrue(point.humidity.isNaN())
        assertArrayEquals(raw, Codec.encode(decoded))
        assertTrue(sample.copy(pressureHpa = 1100.01).toTrackPoint().pressureHpa.isNaN())
        assertTrue(sample.copy(humidity = 100.01).toTrackPoint().humidity.isNaN())
        for (pressure in listOf(300.0, 1000.0, 1100.0)) {
            for (humidity in listOf(0.0, 0.01, 100.0)) {
                val measured = sample.copy(pressureHpa = pressure, humidity = humidity).toTrackPoint()
                assertEquals(pressure, measured.pressureHpa, 0.0)
                assertEquals(humidity, measured.humidity, 0.0)
            }
        }
    }

    @Test fun disconnectedSensorsDoNotReportZeroOrNanInDeviceChecks() = runTest {
        val link = object : Transport {
            override val key = "readings"
            override val deviceName = key
            override val state = MutableStateFlow(LinkState.DISCONNECTED)
            override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 8)
            override fun connect() { state.value = LinkState.CONNECTED }
            override fun disconnect() { state.value = LinkState.DISCONNECTED }
            override suspend fun send(data: ByteArray) = true
        }
        val repo = ProtocolDeviceRepository(backgroundScope, link, emptyList())
        runCurrent(); repo.connect(); runCurrent()
        link.incoming.emit(Packet(Channel.EVENT, Codec.encode(info)))
        runCurrent()
        val missing = StatusMsg(110, 0, Proto.F_SD_OK, 0, 0, 0, null, null, null, 0, 0, null,
            0.0, 0.0, null, null, 0.0, 0.0, null, null, 3900, Proto.NA16 / 10.0,
            85, 0, 5, 0.0, 4L, 10.0, 1)
        link.incoming.emit(Packet(Channel.STATUS, Codec.encode(missing)))
        runCurrent()
        val st = checkNotNull(repo.status.value)
        assertTrue(st.env.humidity.isNaN())
        assertTrue(st.env.pressureHpa.isNaN())
        for (id in listOf(2, 5, 7)) {
            val check = ProtocolDeviceRepository.checkText(CheckMsg(id, 0, 0, 0), st, info)
            assertFalse(check.detail, "NaN" in check.detail || "99,9" in check.detail || "0 гПа" in check.detail)
        }
        val dry = missing.copy(tempRaw = 0.0, pressureHpa = 999.4, humidity = 0.0, seq = 2)
        link.incoming.emit(Packet(Channel.STATUS, Codec.encode(dry)))
        runCurrent()
        val current = checkNotNull(repo.status.value)
        assertEquals(0.0, current.env.humidity, 0.0)
        assertEquals(999.4, current.env.pressureHpa, .001)
    }
}
