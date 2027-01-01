package com.vabugeode.app.protocol

import org.junit.Assert.*
import org.junit.Test

class ActiveTargetTest {
    private val set = Cmd.ActiveTarget(0x11223344, 7, 55.1234567 to -123.4567890)
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test fun vectorsMatchFirmwareAndClearIsNotTheOrigin() {
        val header = "02 21 44 33 22 11 07 00 00 00 "
        val vectors = listOf(
            set to "01 07 2c db 20 2e fd 69 b6",
            set.copy(position = null) to "00 00 00 00 00 00 00 00 00",
            set.copy(position = 0.0 to 0.0) to "01 00 00 00 00 00 00 00 00",
        )
        for ((cmd, tail) in vectors) {
            assertArrayEquals(hex(header + tail), Codec.encode(cmd))
            assertEquals(cmd, Codec.decodeCmd(hex(header + tail)))
        }
    }

    @Test fun rejectStaleOrMalformedArguments() {
        listOf(set.copy(hike = 0), set.copy(revision = 0), set.copy(position = Double.NaN to 1.0),
            set.copy(position = 1.0 to -180.001)).forEach {
            assertThrows(IllegalArgumentException::class.java) { Codec.encode(it) }
        }
        listOf(Codec.encode(set).apply { fill(0, 2, 6) }, Codec.encode(set).apply { fill(0, 6, 10) },
            Codec.encode(set).apply { this[10] = 2 }, Codec.encode(set).apply { this[10] = 0 },
            Codec.encode(set).apply { this[14] = 0x7f }, Codec.encode(set) + 1,
        ).forEach { assertThrows(ProtocolException::class.java) { Codec.decodeCmd(it) } }
    }
}
