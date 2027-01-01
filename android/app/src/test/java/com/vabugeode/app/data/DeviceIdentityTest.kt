package com.vabugeode.app.data

import com.vabugeode.app.protocol.*
import org.junit.Assert.*
import org.junit.Test

class DeviceIdentityTest {
    private fun displayed(id: Int, address: Int, level: Int = 0, code: Int = 0) =
        CheckMsg(id, level, code, address).let { check ->
            val info = InfoMsg(0, 1, 53, 1, 10, 100, 90, 0, 100, listOf(check))
            val decoded = Codec.decodeMsg(Codec.encode(info)) as InfoMsg
            ProtocolDeviceRepository.checkText(decoded.checks.single(), null, decoded)
        }

    @Test fun rtcReportsTheActualBusAndDoesNotGuessForOldFirmware() {
        for ((level, code) in listOf(0 to 0, 1 to 11, 2 to 1)) {
            val clock = displayed(9, 0x68, level, code)
            assertEquals("Часы DS3231", clock.name)
            assertEquals("0x68", clock.address)
        }
        val legacy = displayed(9, 0)
        assertEquals("Часы прибора", legacy.name)
        assertNull(legacy.address)
    }

    @Test fun noDisplayModelIsImpliedByAFrameOrBusAddress() {
        for (address in listOf(0, 0x3c, 0x3f)) {
            val display = displayed(1, address)
            assertEquals("Экран", display.name)
            assertEquals(if (address == 0) null else "0x%02X".format(address), display.address)
        }
    }
}
