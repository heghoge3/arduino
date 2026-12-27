package com.vabugeode.app.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class MarkCoordinatesTest {
    private val mark = MarkMsg(65535, 1_793_000_100, 6, null, null, "Граница")

    private fun decode(latE7: Int, lonE7: Int): MarkMsg {
        val raw = Codec.encode(mark)
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).putInt(9, latE7).putInt(13, lonE7)
        val decoded = Codec.decodeMsg(raw) as MarkMsg
        assertArrayEquals(raw, Codec.encode(decoded))
        return decoded
    }

    @Test fun markOnEquatorPreservesZeroLatitude() {
        assertEquals(mark.copy(lat = 0.0, lon = 35.1234567), decode(0, 351234567))
        assertEquals(mark.copy(lat = 0.0, lon = -0.0000001), decode(0, -1))
    }

    @Test fun markOnPrimeMeridianPreservesZeroLongitude() {
        assertEquals(mark.copy(lat = -0.2365412, lon = 0.0), decode(-2365412, 0))
        assertEquals(mark.copy(lat = 51.4779, lon = 0.0), decode(514779000, 0))
    }

    @Test fun onlyPairOfZerosMeansAbsentGps() {
        assertEquals(mark, decode(0, 0))
        assertEquals(mark.copy(lat = 0.0000001, lon = -0.0000001), decode(1, -1))
    }
}
