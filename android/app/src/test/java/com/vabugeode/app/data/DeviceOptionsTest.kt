package com.vabugeode.app.data

import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.protocol.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DeviceOptionsTest {
    private val opts = DeviceOptions(17, 129, -900, inverted = true, debug = false)
    private val report = InfoMsg(
        0, 1, 62, 1, 5, 8000, 7100, 0xC3, 1793000000L, emptyList(),
        tempOffset100 = -350, strideCm = 109, options = opts,
    )
    private fun read(m: InfoMsg) = Codec.decodeMsg(Codec.encode(m)) as InfoMsg

    @Test fun explicitRequestDoesNotChangeTheLegacyWireCommand() {
        assertArrayEquals(byteArrayOf(2, 11), Codec.encode(Cmd.GetInfo))
        assertEquals(Cmd.GetInfo, Codec.decodeCmd(byteArrayOf(2, 11)))
        assertArrayEquals(byteArrayOf(2, 11, 1), Codec.encode(Cmd.ReadOptions))
        assertEquals(Cmd.ReadOptions, Codec.decodeCmd(byteArrayOf(2, 11, 1)))
        for (invalid in listOf(byteArrayOf(2, 11, 0), byteArrayOf(2, 11, 2), byteArrayOf(2, 11, 1, 0)))
            assertThrows(ProtocolException::class.java) { Codec.decodeCmd(invalid) }
    }

    @Test fun threeInfoFormatsCanAlternateWithinOneSession() {
        val intermediate = report.copy(options = null)
        val short = intermediate.copy(tempOffset100 = null, strideCm = null)
        for (item in listOf(short, report, intermediate, short.copy(gnssMask = 3), report))
            assertEquals(item, read(item))
        assertEquals("a2 fe 6d 00 11 00 81 00 7c fc 02",
            Codec.encode(report).takeLast(11).joinToString(" ") { "%02x".format(it) })
    }

    @Test fun endpointsAndAllFlagsRoundTrip() {
        for (debug in listOf(false, true)) for (inverted in listOf(false, true))
            for (bound in listOf(-1, 1)) {
                val m = report.copy(tempOffset100 = 2000 * bound, strideCm = if (bound < 0) 30 else 150,
                    options = DeviceOptions(1, 3600, 1800 * bound, inverted, debug))
                assertEquals(m, read(m))
            }
    }

    @Test fun damagedOptionsDoNotEraseOtherMeasurements() {
        for (bad in listOf(opts.copy(movingSec = 0), opts.copy(movingSec = 3601),
                opts.copy(campSec = 0), opts.copy(campSec = 3601),
                opts.copy(headingOffset10 = -1801), opts.copy(headingOffset10 = 1801)))
            assertEquals(report.copy(options = null), read(report.copy(options = bad)))
        val bytes = Codec.encode(report)
        for (flag in 4..255) {
            bytes[bytes.lastIndex] = flag.toByte()
            assertEquals(report.copy(options = null), Codec.decodeMsg(bytes))
        }
        assertEquals(report.copy(strideCm = null), read(report.copy(strideCm = 151)))
        assertEquals(report.copy(tempOffset100 = null), read(report.copy(tempOffset100 = -2001)))
    }

    @Test fun truncatedReportsAndUndeclaredExtensionsAreRejected() {
        val bytes = Codec.encode(report)
        for (remaining in 1..10) if (remaining != 4)
            assertThrows(ProtocolException::class.java) { Codec.decodeMsg(bytes.copyOf(bytes.size - 11 + remaining)) }
        val old = Codec.encode(report.copy(gnssMask = 3, options = null))
        assertThrows(ProtocolException::class.java) { Codec.decodeMsg(old + bytes.takeLast(7).toByteArray()) }
    }

    @Test fun emulatorReflectsOnlyAcceptedSettingsOnRequest() = runTest {
        val d = DemoDevice(backgroundScope, autoStart = false)
        assertNull(d.infoMsg().options)
        assertEquals(Proto.ACK_OK, d.handle(Cmd.SetIntervals(17, 129)))
        assertEquals(Proto.ACK_OK, d.handle(Cmd.PdrSettings(109, -900, true)))
        assertEquals(Proto.ACK_OK, d.handle(Cmd.SetDebug(false)))
        assertEquals(Proto.ACK_BAD_ARGS, d.handle(Cmd.PdrSettings(98, -1801, false)))
        assertEquals(Proto.ACK_BAD_ARGS, d.handle(Cmd.SetIntervals(0, 0)))
        val full = read(d.infoMsg(withOptions = true))
        assertEquals(opts, full.options)
        assertEquals(109, full.strideCm)
        assertNull(d.infoMsg().options)
    }

    @Test fun strideCommandChangesOnlyOneFieldAndChecksItsRange() = runTest {
        val d = DemoDevice(backgroundScope, autoStart = false)
        assertEquals(Proto.ACK_OK, d.handle(Cmd.PdrSettings(88, -119, true)))
        val options = d.infoMsg(withOptions = true).options!!
        assertEquals(-119, options.headingOffset10)
        assertTrue(options.inverted)
        assertArrayEquals(byteArrayOf(2, 0x22, 109, 0), Codec.encode(Cmd.SetStride(109)))
        for (cm in 30..150) {
            val command = Cmd.SetStride(cm)
            assertEquals(command, Codec.decodeCmd(Codec.encode(command)))
            assertEquals(Proto.ACK_OK, d.handle(command))
            val report = d.infoMsg(withOptions = true)
            assertEquals(cm, report.strideCm)
            assertEquals(options, report.options)
        }
        for (bad in listOf(0, 29, 151, 65535)) {
            assertThrows(IllegalArgumentException::class.java) { Cmd.SetStride(bad) }
            val payload = byteArrayOf(2, 0x22, bad.toByte(), (bad shr 8).toByte())
            assertThrows(ProtocolException::class.java) { Codec.decodeCmd(payload) }
        }
        val payload = byteArrayOf(2, 0x22, 75, 0)
        assertThrows(ProtocolException::class.java) { Codec.decodeCmd(payload.copyOf(3)) }
        assertThrows(ProtocolException::class.java) { Codec.decodeCmd(payload + 0.toByte()) }
    }
}
