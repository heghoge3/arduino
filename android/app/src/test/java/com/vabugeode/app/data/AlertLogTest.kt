package com.vabugeode.app.data

import com.vabugeode.app.protocol.AlertMsg
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.Proto
import org.junit.Assert.*
import org.junit.Test

class AlertLogTest {
    @Test fun alertBytesCannotShow255PercentOrSuppressTheSdWarning() {
        for (battery in 0..255) {
            val mask = Proto.AL_SD_ERROR or Proto.AL_SPOOF
            val message = AlertMsg(42, mask, mask, battery, 0)
            val actual = Codec.decodeMsg(Codec.encode(message)) as AlertMsg
            val charge = if (battery <= 100) "заряд $battery%" else "заряд неизвестен"
            assertEquals("тревога: ошибка SD, $charge", ProtocolDeviceRepository.alertLogMessage(actual))
        }
    }

    @Test fun aRepeatAndAGpsOnlyAlertStillDoNotAddAnotherLogEntry() {
        for (fresh in listOf(0, Proto.AL_SPOOF)) {
            val message = AlertMsg(42, Proto.AL_SPOOF or Proto.AL_SD_ERROR, fresh, 255, 0)
            assertNull(ProtocolDeviceRepository.alertLogMessage(message))
        }
    }
}
