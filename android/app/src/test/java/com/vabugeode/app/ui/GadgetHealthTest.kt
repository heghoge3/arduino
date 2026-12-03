package com.vabugeode.app.ui

import com.vabugeode.app.model.CheckLevel
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.EnvState
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.GpsState
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.model.PowerState
import com.vabugeode.app.model.SelfCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GadgetHealthTest {
    private val status = DeviceStatus(
        timeUtcMs = 1_796_000_000_000L,
        mode = PowerMode.CAMP,
        recording = true,
        gps = GpsState(GpsFix.OFF, 0, 0, Double.NaN, 0.0, 0.0, null, emptyList(), false, 0),
        env = EnvState(8.0, 8.0, 62.0, 1012.0, 0.0, 0.0),
        power = PowerState(3.9, 12.0, 80, false, 0.0, 50.0),
        steps = 0,
        headingDeg = 0.0,
        distanceKm = 0.0,
        positionSource = PositionSource.NONE,
        lat = null,
        lon = null,
        sdOk = true,
    )

    @Test fun standbyGpsAndRecoveredSdDoNotCreateAnAlert() {
        val checks = listOf(
            SelfCheck("GPS", "", CheckLevel.ERROR, id = 7, code = 4),
            SelfCheck("SD", "", CheckLevel.ERROR, id = 6, code = 9),
        )
        assertTrue(gadgetIssues(status, checks).isEmpty())
        assertEquals("gps-search", gadgetIssues(
            status.copy(mode = PowerMode.MOVING, gps = status.gps.copy(fix = GpsFix.SEARCHING)), emptyList(),
        ).single().key)
    }

    @Test fun sdFailureAndModuleFailureOutrankLowBattery() {
        val low = status.copy(lowBattery = true, power = status.power.copy(percent = 17), sdOk = false)
        val climate = SelfCheck("BME280", "", CheckLevel.ERROR, id = 5, code = 2)
        val issues = gadgetIssues(low, listOf(climate))
        assertEquals(listOf("sd", "module-5", "battery-low"), issues.map { it.key })
        assertTrue(issues[0].recordingUncertain)
        assertTrue(issues[1].critical)
        assertFalse(issues[2].critical)
    }

    @Test fun criticalModeRemainsRedWhilePercentRecoversAndTimerDoesNotWrap() {
        val critical = status.copy(mode = PowerMode.CRITICAL, power = status.power.copy(percent = 7))
        assertTrue(gadgetIssues(critical, emptyList()).single().critical)
        assertTrue(gadgetIssues(status.copy(power = status.power.copy(percent = 0, voltage = 0.0)), emptyList()).isEmpty())
        assertEquals("27:05", Fmt.hikeClock((27 * 60L + 5) * 60_000))
        assertEquals("00:00", Fmt.hikeClock(30_000))
    }
}
