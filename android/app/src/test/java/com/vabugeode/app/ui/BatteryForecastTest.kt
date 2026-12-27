package com.vabugeode.app.ui

import com.vabugeode.app.model.BatteryLoad
import com.vabugeode.app.model.ForecastState
import com.vabugeode.app.model.PowerState
import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryForecastTest {
    private val load = BatteryLoad(ForecastState.READY, 105.5, null, 105.5, 110.0, 0)
    private val measured = PowerState(4.05, 110.0, 90, false, 20.0, 42.7, load)

    @Test fun readinessWinsOverStaleNumber() {
        for ((state, text) in listOf(
            ForecastState.MISSING to "Время неизвестно",
            ForecastState.RISING to "Напряжение растёт",
            ForecastState.LEARNING to "Оцениваем расход",
        )) assertEquals(text, Fmt.batteryRunTime(measured.copy(load = load.copy(state = state), hoursLeft = 150.0)))
        assertEquals("Заряд неизвестен", Fmt.batteryRunTime(measured.copy(voltage = 0.0)))
        assertEquals("Заряжается", Fmt.batteryRunTime(measured.copy(charging = true)))
    }

    @Test fun hoursAndDaysAlsoWorkWithLegacyStatus() {
        assertEquals("≈ 1 д 19 ч", Fmt.batteryRunTime(measured))
        assertEquals("≈ 2 д 23 ч", Fmt.batteryRunTime(measured.copy(hoursLeft = 71.0)))
        assertEquals("≈ 2 д", Fmt.batteryRunTime(measured.copy(hoursLeft = 47.9)))
        assertEquals("≈ 20 ч", Fmt.batteryRunTime(measured.copy(hoursLeft = 20.0, load = null)))
        assertEquals("≈ 30 мин", Fmt.batteryRunTime(measured.copy(hoursLeft = 0.5)))
        assertEquals("Время неизвестно", Fmt.batteryRunTime(measured.copy(hoursLeft = 0.0, load = null)))
    }
}
