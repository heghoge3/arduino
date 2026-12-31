package com.vabugeode.app.log

import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.LogMsg
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class CardLogTest {
    private fun block(text: String, module: Int = 0): ByteArray {
        val payload = Codec.encode(LogMsg(5, 1_798_598_347, 100, 2, true, module, text))
        return ByteArray(100).also { it[0] = payload.size.toByte(); payload.copyInto(it, 1) }
    }
    private fun parse(bytes: ByteArray) = CardLog.read(ByteArrayInputStream(bytes))

    @Test fun binarySnapshotAndTornTail() {
        val rows = block("включение #4602: питание [1] 0.1.64") +
            block("пит 4547 сбой 0 WDT 0 спад U 2") +
            block("ST mode=0 rec=1 gps=0/0") +
            block("ENV T=23.27/23.27 P=988.8 H=53 U=4.058 I=15.3 90% mAh=365 avg=17.6", 4) +
            block("ERR env=0 pwr=0 acc=0 sd=0") + ByteArray(100) + byteArrayOf(17, 2, 9)
        val report = parse(rows)
        assertEquals(CardReport(5,2,1_798_598_347,true,4602,1,true,4058,90,0,2,4547,0,0), report)
    }
    @Test fun rawResetIsHexAndScopedToOneBootEvenIfTheCounterIsUnavailable() {
        val usb = block("включение #4602: другое [0] 0.1.48 ROM=15")
        assertEquals(0x15, parse(usb).romCode)
        assertNull(parse(usb + block("включение #4603: другое [0] 0.1.48")).romCode)
        assertNull(parse(usb + block("включение #4604: другое [0] 0.1.48 ROM=1")).romCode)
        assertNull(parse(usb + block("включение #4605: другое [0] 0.1.48 ROM=15A")).romCode)
        val missing = parse(usb + block("сброс [9] 0.1.62, ошибка NVS ROM=0F"))
        assertNull(missing.boot)
        assertEquals(9, missing.reset)
        assertEquals(0x0f, missing.romCode)
    }
    @Test fun dailyLegacyDoesNotInventMissingBrownouts() {
        val src = listOf("включение #101: питание (код 1), прошивка 0.1.64, ESP",
            "перезагрузки: питание 53, сбой 0, сторож 0, про").joinToString("\r\n") {
            "2026-12-30 02:39:07? +0 I SYS $it"
        }
        val report = parse(src.toByteArray())
        assertEquals(101L,report.boot)
        assertEquals(53L,report.powerStarts)
        assertEquals(1_798_598_347L,report.lastUtc)
        assertFalse(report.clockTrusted)
        assertNull(report.brownouts)
    }
    @Test fun noStaleSnapshotOrForeignContent() {
        val report = parse(block("ST mode=0 rec=1") + block("включение #2: сбой ПО (panic) [4] 0.1.64") +
            block("ST mode=0 rec=0", 8))
        assertEquals(4,report.reset)
        assertNull(report.recording)
        assertNull(report.voltageMv)
    }
    @Test fun oversizedLineAndBadDateAreSkipped() {
        val report=parse(("2026-11-31 23:59:00 +0 I SYS ERR sd=1\n" + "x".repeat(9000) +
            "\n---- +1 I SYS ST mode=1 rec=0").toByteArray())
        assertEquals(false,report.recording)
        assertEquals(2,report.damaged)
        assertNull(report.lastUtc)
    }
    @Test fun leadingDamageKeepsBinaryAlignmentEvenForPrintableLengths() {
        for (prefix in listOf(45) + (48..57)) {
            val damaged = block("первая строка").apply { this[0]=prefix.toByte(); this[1]=0 }
            val valid = block("ERR env=0 pwr=0 acc=0 sd=3")
            val result = parse(damaged + damaged + valid)
            assertEquals(2,result.damaged)
            assertEquals(1,result.rows)
            assertEquals(3L,result.sdErrors)
        }
    }

    @Test fun copiedTextCanStartWithBomOrAnIncompleteRow() {
        val daily = "2026-12-30 02:39:07 +1 I SYS ST mode=0 rec=1"
        val copy = parse(("\uFEFF" + daily + "\r\n").toByteArray())
        assertEquals(0, copy.damaged)
        assertEquals(true, copy.recording)
        val damaged = parse(("broken row\n" + daily).toByteArray())
        assertEquals(1, damaged.damaged)
        assertEquals(true, damaged.recording)
    }

    @Test fun truncatedLegacyFieldIsNeverReadAsACompleteWatchdogCount() {
        val line = "перезагрузки: питание 12345678, сбой 0, сторож 12"
        val size = line.toByteArray().size
        assertTrue(size <= 80)
        val incomplete = line + "3".repeat(80-size)
        val result = parse(block(incomplete))
        assertNull(result.watchdogs)
        assertEquals(12345678L, result.powerStarts)
    }

    @Test(expected = CardLog.Unknown::class) fun rejectArbitraryBinary() { parse(ByteArray(4100)) }
    @Test(expected = CardLog.Unknown::class) fun rejectBrokenLength() {
        parse(block("hello").apply { this[17]=80 })
    }
    @Test(expected = CardLog.TooLarge::class) fun enforceSizeLimit() { parse(ByteArray(8*1024*1024+1)) }
}
