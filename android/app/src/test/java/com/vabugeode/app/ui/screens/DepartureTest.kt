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

    @Test fun tripChargeForThreeHorizonsUsesCurrentRuntimeAndKeepsTheSummary() {
        val state = report(status)
        assertEquals(listOf(ChargeAt(8,67),ChargeAt(24,42),ChargeAt(48,3)), state.outlook)
        assertEquals("80 % · SD доступна", state.summary)
        assertTrue(report(status.copy(mode=PowerMode.CRITICAL)).outlook.isEmpty())
        assertTrue(report(status.copy(alerts=Proto.AL_CRIT_BATT)).outlook.isEmpty())
    }

    @Test fun stopAtTheReserveWithTheSameLoadAndNeverSuggestItDuringAnAlert() {
        assertEquals(2437, report(status).toReserveMinutes)
        assertEquals("≈ 40 ч", reserveLabel(2437))
        assertEquals("≈ 11 ч 30 мин", reserveLabel(719))
        assertEquals("≈ 1 ч", reserveLabel(89))
        assertEquals("≈ 45 мин", reserveLabel(59))
        assertEquals("< 15 мин", reserveLabel(0))
        assertNull(report(status.copy(alerts = Proto.AL_CRIT_BATT)).toReserveMinutes)
        assertNull(report(status.copy(alerts = Proto.AL_LOW_BATT)).toReserveMinutes)
        val b = status.power
        assertNull(b.copy(charging = true).toReserveMinutes())
        assertNull(b.copy(voltage = Double.NaN).toReserveMinutes())
        assertNull(b.copy(hoursLeft = 0.0).toReserveMinutes())
        assertNull(b.copy(hoursLeft = Double.NaN).toReserveMinutes())
        assertNull(b.copy(load = BatteryLoad(ForecastState.entries.first { it != ForecastState.READY },
            80.0, null, null, null, 0)).toReserveMinutes())
        for (n in 0..15) assertNull(b.copy(percent = n).toReserveMinutes())
    }

    @Test fun reserveTimeIsRoundedDownAndAgreesWithEveryVisibleForecast() {
        val random = kotlin.random.Random(31)
        repeat(10000) {
            val power = status.power.copy(percent = random.nextInt(16, 101),
                hoursLeft = random.nextInt(1, 65536) / 10.0)
            val minutes = power.toReserveMinutes()!!
            val precise = 60 * power.hoursLeft * (1.0 - 15.0 / power.percent)
            assertTrue(minutes <= precise + 1e-8 && minutes + 1 > precise + 1e-8)
            for ((hours, estimate) in power.chargeOutlook()) {
                assertEquals(minutes < hours * 60, estimate < 15)
            }
        }
    }

    @Test fun chargeForecastRequiresValidPowerAndAStableEstimate() {
        val b = status.power
        val profile = BatteryLoad(ForecastState.READY, 80.0, null, null, null, 0)
        assertEquals(b.chargeOutlook(), b.copy(load = profile).chargeOutlook())
        for (f in ForecastState.entries - ForecastState.READY)
            assertTrue(b.copy(load = profile.copy(state=f)).chargeOutlook().isEmpty())
        for (h in listOf(0.0, -0.1, Double.NaN, Double.POSITIVE_INFINITY, 6553.6))
            assertTrue(b.copy(hoursLeft = h).chargeOutlook().isEmpty())
        for (n in listOf(-1,0,4,101,255)) assertTrue(b.copy(percent=n).chargeOutlook().isEmpty())
        assertTrue(b.copy(charging=true).chargeOutlook().isEmpty())
        assertTrue(b.copy(voltage=Double.NaN).chargeOutlook().isEmpty())
    }

    @Test fun roundedChargeCannotHideAWarnOrSuggestRecoveryAfterTheFirstCriticalEstimate() {
        val b = status.power
        val random = kotlin.random.Random(31226)
        repeat(10000) {
            val current = random.nextInt(5,101)
            val tenths = random.nextInt(1,1500)
            val forecast = b.copy(hoursLeft=tenths / 10.0, percent=current).chargeOutlook()
            var previous = current
            for ((i, h) in listOf(8,24,48).withIndex()) {
                val (hours, estimate) = forecast[i]
                assertEquals(h, hours)
                val num = current * (tenths - 10*h)
                assertEquals(num < 15 * tenths, estimate < 15)
                assertEquals(num < 5 * tenths, estimate < 5)
                assertTrue(estimate in 0..previous)
                if (estimate < 5) {
                    assertEquals(i+1,forecast.size)
                    break
                }
                previous = estimate
            }
        }
        assertEquals(5,b.copy(percent=15,hoursLeft=12.0).chargeOutlook().first().percent)
        assertEquals(15,b.copy(percent=75,hoursLeft=10.0).chargeOutlook().first().percent)
    }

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
