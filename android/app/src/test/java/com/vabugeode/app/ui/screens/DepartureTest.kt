package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.Source
import com.vabugeode.app.model.*
import com.vabugeode.app.protocol.Proto
import org.junit.Assert.*
import org.junit.Test

class DepartureTest {
    private val status = DeviceStatus(
        1_796_000_000_000L, PowerMode.MOVING, true,
        GpsState(GpsFix.FIX_3D, 9, 14, 1.0, 4.0, 0.0, 12.0, emptyList(), false, 0),
        EnvState(8.0, 8.0, 62.0, 1012.0, 0.0, 0.0),
        PowerState(3.9, 12.0, 80, false, 0.0, 50.0),
        30, 0.0, 0.1, PositionSource.GPS, 60.0, 30.0, sdOk = true,
    )

    private fun report(s: DeviceStatus, checks: List<SelfCheck> = emptyList()) =
        checkNotNull(departure(LinkState.CONNECTED, true, s, checks))

    @Test fun neverReuseStaleData() {
        assertNull(departure(LinkState.CONNECTED, false, status, emptyList()))
        assertNull(departure(LinkState.DISCONNECTED, true, status, emptyList()))
        assertNull(departure(LinkState.CONNECTING, true, status, emptyList()))
        assertNull(departure(LinkState.CONNECTED, true, null, emptyList()))
    }

    @Test fun showKnownReadingsWithoutInventingOnes() {
        assertEquals("80 % · SD доступна", report(status).summary)
        assertEquals("3D · спутников 9", report(status).gps)
        val missing = report(status.copy(power = status.power.copy(voltage = Double.NaN), sdOk = null))
        assertEquals("Заряд неизвестен · Нет данных об SD", missing.summary)
        assertEquals("Запись не идёт", report(status.copy(recording = false)).recording)
    }

    @Test fun warningsWinOverNormalIndicators() {
        assertEquals("SD недоступна", report(status.copy(alerts = Proto.AL_SD_ERROR)).summary)
        assertEquals("Критический заряд", report(status.copy(mode = PowerMode.CRITICAL)).summary)
        assertEquals("Мало места на SD", report(status, listOf(SelfCheck("SD", "", CheckLevel.WARN, id = 6, code = 10))).sd)
        assertEquals("Проверьте SD", report(status, listOf(SelfCheck("SD", "", CheckLevel.ERROR, id = 6))).sd)
        assertEquals("Координаты под сомнением", report(status.copy(alerts = Proto.AL_SPOOF)).gps)
        assertEquals("Проверка координат", report(status.copy(gps = status.gps.copy(uncertain = true))).gps)
        assertFalse(report(status.copy(positionSource = PositionSource.PDR)).gps.contains("3D"))
    }

    @Test fun preparationIsSearchableInBothModes() {
        for (source in Source.entries) {
            assertEquals(listOf(SettingsPage.DEPARTURE), matchingSettings(source, "заряд sd"))
        }
    }
}
