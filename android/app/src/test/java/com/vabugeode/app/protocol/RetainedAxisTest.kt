package com.vabugeode.app.protocol

import org.junit.Assert.*
import org.junit.Test

class RetainedAxisTest {
    // STATUS emitted by the firmware makeStatus + encodeStatus after applyGpsPower.
    // These are independent C++ bytes, not a Kotlin encode/decode round trip.
    private val off = "0201e05e386a0028000000ff50c4ae1e000000008000008000000000720672067c15248a0100ee0200003c0f8a0246000000000000ffff000000000000000000"
    private val search = "0201e05e386a002a010000ff00000000008c86478000008000000000720672067c15248a0100ee0200003c0f8a0246000000000000ffff0000000000000000000b00"
    private val extended = "0201e05e386a0028000000ff70c73dea000000008000008000000000720672067c15248a0100ee0200003c0f8a0246000000000000ffff0000000000000000000b0000000000000000000000000000"

    private fun decode(hex: String): StatusMsg =
        Codec.decodeMsg(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) as StatusMsg

    @Test fun firmwareStandbyAndSignalLossKeepBothCoordinates() {
        val samples = listOf(decode(off), decode(search), decode(extended))
        for (msg in samples) {
            assertEquals(0x80, msg.src)
            assertFalse(msg.has(Proto.F_SPOOF))
        }
        assertEquals(0, samples[0].fix)
        assertEquals(51.477, samples[0].lat!!, 1e-7)
        assertEquals(0.0, samples[0].lon)
        assertEquals(1, samples[1].fix)
        assertEquals(0.0, samples[1].lat)
        assertEquals(120.0, samples[1].lon)
        assertEquals(-36.505, samples[2].lat!!, 1e-7)
        assertEquals(0.0, samples[2].lon)
    }

    @Test fun noPositionStaysMissingAndManualZeroRemainsExplicit() {
        val sample = decode(off)
        for (src in listOf(0, 0x80)) {
            for ((lat, lon) in listOf(0.0 to -180.0, 0.0 to 180.0, -89.0 to 0.0, 0.0 to 0.0000001)) {
                val point = sample.copy(src = src, lat = lat, lon = lon)
                assertEquals(point, Codec.decodeMsg(Codec.encode(point)))
            }
            val missing = sample.copy(src = src, lat = null, lon = null)
            assertEquals(missing, Codec.decodeMsg(Codec.encode(missing)))
        }
        val origin = sample.copy(src = 0x84, lat = 0.0, lon = 0.0)
        assertEquals(origin, Codec.decodeMsg(Codec.encode(origin)))
    }

    @Test fun unsupportedOrUnverifiedSourceCannotAcquireAnAxis() {
        val p = decode(off).copy(lat = 51.477, lon = null)
        for (frame in listOf(p.copy(src = 0xc0), p.copy(src = 0x40), p.copy(src = 3),
            p.copy(flags = p.flags or Proto.F_SPOOF), p.copy(spoofMask = 128), p.copy(fix = 3),
            p.copy(lat = 91.0), p.copy(lat = null, lon = 181.0))) {
            assertEquals(frame, Codec.decodeMsg(Codec.encode(frame)))
        }
    }
}
