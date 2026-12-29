package com.vabugeode.app.data

import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.InfoMsg
import org.junit.Assert.*
import org.junit.Test

class CalibrationReportTest {
    private val info = InfoMsg(0, 1, 62, 1, 5, 8000, 7100, 0, 1_793_000_000L, emptyList())

    @Test fun legacyAndValidSettingsRoundTrip() {
        assertEquals(info, Codec.decodeMsg(Codec.encode(info)))
        for (offset in listOf(-2000, -350, 0, 2000)) for (stride in listOf(30, 75, 150)) {
            val report = info.copy(tempOffset100 = offset, strideCm = stride)
            assertEquals(report, Codec.decodeMsg(Codec.encode(report)))
        }
    }

    @Test fun keepTheOtherMeasurementAndMetadataIfOneFieldIsDamaged() {
        for (bad in listOf(-32768, -2001, 2001, 32767)) {
            val report = info.copy(tempOffset100 = bad, strideCm = 109)
            assertEquals(info.copy(strideCm = 109), Codec.decodeMsg(Codec.encode(report)))
        }
        for (bad in listOf(0, 29, 151, 65535)) {
            val report = info.copy(tempOffset100 = -425, strideCm = bad)
            assertEquals(info.copy(tempOffset100 = -425), Codec.decodeMsg(Codec.encode(report)))
        }
    }
}
