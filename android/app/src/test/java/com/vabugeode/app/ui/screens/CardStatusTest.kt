package com.vabugeode.app.ui.screens

import com.vabugeode.app.model.CheckLevel
import com.vabugeode.app.model.DeviceInfo
import com.vabugeode.app.model.SelfCheck
import org.junit.Assert.*
import org.junit.Test

class CardStatusTest {
    private val other = SelfCheck("GPS", "GPS", CheckLevel.OK, id = 7)
    private fun info(code: Int, mb: Int) = DeviceInfo("Test","ESP32","0.1.64",60,15000,mb,"GPS",listOf(
        other, SelfCheck("SD","SD", if (code == 0) CheckLevel.OK else CheckLevel.ERROR, id = 6, code = code),
    ))

    @Test fun failedReadIsNotAFullCard() {
        val raw = info(9,0)
        val view = raw.withCardStatus(true)
        assertEquals(0,view.sdTotalMb)
        assertEquals(CheckLevel.DEFERRED,view.checks.last().level)
        assertSame(other,view.checks.first())
        assertEquals(15000,raw.sdTotalMb)
        assertEquals(CheckLevel.ERROR,raw.checks.last().level)
    }
    @Test fun realZeroRemainsVisible() {
        val full = info(10,0)
        assertSame(full,full.withCardStatus(true))
        assertEquals(15000,full.sdTotalMb)
    }
    @Test fun noHealthySummaryWithKnownFailure() {
        val healthy = info(0,14900)
        val now = healthy.withCardStatus(false)
        assertEquals(CheckLevel.ERROR,now.checks.last().level)
        assertEquals(0,now.sdTotalMb)
        assertSame(healthy,healthy.withCardStatus(true))
        assertSame(healthy,healthy.withCardStatus(null))
    }
}
