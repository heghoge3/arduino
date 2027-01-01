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

    @Test fun savedReportAndComparisonFitInFourKiBWithAllNestedTypes() {
        val first = BootCounters(42, 11, 0, 0, 1)
        val delta = first.until(BootCounters(4243, 4212, 0, 0, 1))!!
        val report = CardReport(rows = 9, damaged = 1, lastUtc = 17, clockTrusted = true,
            boot = 42, reset = 1, recording = true, voltageMv = 4058, battery = 90,
            sdErrors = 3, brownouts = 1, powerStarts = 11, panics = 0, watchdogs = 0,
            romCode = 1, delayCount = 2, lastDelay = LoopDelay(2050, 17, true, "POINT", 2042),
            longestDelay = LoopDelay(9397624, 8, false), wakes = CardWakes(3, 1, 0),
            gaps = BootGaps(2, 9, 10), probe = CardProbe.READ_FAILED, pairedCounters = first,
            panel = CardPanel.WRITE_ONLY)
        fun size(value: java.io.Serializable): Int {
            val bytes = java.io.ByteArrayOutputStream()
            java.io.ObjectOutputStream(bytes).use { it.writeObject(value) }
            return bytes.size()
        }
        assertTrue(size(report) + size(delta) < 4096)
    }

    @Test fun requireCompleteSensorSummaryFromThisBootToDescribeTheDisplay() {
        val header = block("включение #42: пуск чипа [1] 0.1.64 ROM=01")
        val line = "I2C: LCD=без ACK BME280=ID? INA219=нет MPU6050=0x72 QMC=да"
        val sensor = block(line, 4)
        assertEquals(CardPanel.WRITE_ONLY, parse(header + sensor).panel)
        assertEquals(CardPanel.ACK_3E, parse(header + block("I2C: LCD=0x3E SENS=пауза", 4)).panel)
        assertEquals(CardPanel.ACK_3F, parse(header + block("I2C: LCD=0x3F SENS=тест", 4)).panel)
        assertNull(parse(sensor).panel)
        assertNull(parse(header + block(line, 3)).panel)
        assertNull(parse(header + block(line.dropLast(2), 4)).panel)
        assertNull(parse(header + block(line.replace("без ACK", "?"), 4)).panel)
        assertNull(parse(header + block("I2C: BME280 да, INA219 да, MPU6050 ускорение 0x72, компас д", 4)).panel)
        assertNull(parse(header + sensor + block("включение #43: другое [0] 0.1.64 ROM=15")).panel)
        assertNull(parse(header + sensor + ByteArray(100)).panel)
        assertNull(parse(header + ByteArray(100) + sensor).panel)
    }

    @Test fun onlyExplicitProbeCodesFromASystemSnapshotCanDescribeSdAccess() {
        fun sample(code: String, module: Int = 0) =
            block("SYS heap=300K min=220K psram=2045K sd=$code up=900s boots=35", module)
        val failed = sample("io")
        assertEquals(CardProbe.READ_FAILED, parse(failed).probe)
        assertEquals(CardProbe.MOUNT_FAILED, parse(failed + sample("mount")).probe)
        assertEquals(CardProbe.SKIPPED, parse(failed + sample("idle")).probe)
        for (code in listOf("?", "0M", "100M", "i", "idle!", "io sd=idle")) {
            assertNull(parse(failed + sample(code)).probe)
        }
        assertNull(parse(sample("io", 4)).probe)
        assertNull(parse(failed + block("включение #7: питание [1] 0.1.64")).probe)
        assertNull(parse(failed + block("ST mode=0 rec=1")).probe)
        assertNull(parse(failed + block("SYS heap=300K min=220K psram=2045K sd=mount")).probe)
        val withCount = parse(failed + block("ERR env=0 pwr=0 acc=0 sd=0"))
        assertEquals(0L, withCount.sdErrors)
        assertEquals(CardProbe.READ_FAILED, withCount.probe)
    }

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

    @Test fun previousPeakIsNotARepeatEventOrEvidenceOfCurrentStall() {
        val rows = block("цикл стоял 9397624 мс") + block("цикл стоял 2050 мс | POINT 2042") +
            block("ERR env=0 pwr=0 acc=0 sd=0 loop=9397624ms") + block("цикл стоял 5000 мс", 4)
        val report = parse(rows)
        assertEquals(2, report.delayCount)
        assertEquals(9397624L, report.longestDelay?.totalMs)
        assertNull(report.longestDelay?.stage)
        assertEquals("POINT", report.lastDelay?.stage)
        assertEquals(2042L, report.lastDelay?.stageMs)
        val reboot = parse(rows + block("включение #102: питание [1] 0.1.62"))
        assertEquals(0, reboot.delayCount)
        assertNull(reboot.lastDelay)
        assertNull(reboot.longestDelay)
    }

    @Test fun onlyTrustedFormatsContributeSpansAndUnknownLabelsAreNeverCopied() {
        val values = listOf("2000 мс", "4294967296 мс", "2005 мс | BLE 120", "2112 мс | BLE 5555",
            "3001 мс | WORD 1000", "9999 мс | USB")
        val report = parse(values.joinToString("\n") { "---- +12 W SYS цикл стоял $it" }.toByteArray())
        assertEquals(3, report.delayCount)
        assertEquals(3001L, report.lastDelay?.totalMs)
        assertNull(report.lastDelay?.stage)
        assertNull(report.lastDelay?.utc)
        assertNull(parse(block("цикл стоял 2112 мс | BLE 5555")).lastDelay?.stageMs)
        val daily = parse("2026-12-30 02:35:49? +1 W SYS цикл стоял 2050 мс | SYNC 2043".toByteArray())
        assertEquals(2043L, daily.lastDelay?.stageMs)
        assertEquals(false, daily.lastDelay?.trusted)
    }

    @Test fun plannedWakesRemainSeparateFromLifetimePowerStarts() {
        val previous = block("пит 53 сбой 0 WDT 0 спад U 2")
        val start = block("SYS heap=304K min=296K psram=2045K sd=? up=128901s boots=1983")
        val middle = block("ERR env=0 sd=0") + block("CAMP light=63483s",1) +
            block("CAMP polls 100ms=35685",1) + block("DEEP ok=765",1)
        val last = block("WAKE timer=1980 btn=2 motion=0 ble=4 reject=0")
        val snapshot = start + middle + last
        val parsed = parse(previous + snapshot)
        assertEquals(53L, parsed.powerStarts)
        assertEquals(CardWakes(1980,2,0), parsed.wakes)
        assertEquals(1982L, parsed.wakes?.total)
        assertNull(parse(start + last).wakes)
        assertNull(parse(start + middle + ByteArray(100) + last).wakes)
        assertNull(parse(start + middle + block("WAKE timer=1980 btn=2 motion=1 ble=4 reject=0")).wakes)
        assertNull(parse(snapshot + block("ST mode=0 rec=1")).wakes)
        assertNull(parse(snapshot + block("сброс [9] 0.1.62, ошибка NVS")).wakes)
    }

    @Test fun wakeSummaryMayCrossOneSecondButNeverJoinUnrelatedReadings() {
        val lines = listOf("SYS SYS heap=300K boots=10","SYS ERR sd=1","PWR CAMP light=0s",
            "PWR CAMP polls 100ms=12","PWR DEEP ok=9","SYS WAKE timer=6 btn=2 motion=1 ble=1 reject=0")
        fun at(second: Int) = parse(lines.mapIndexed { i, body ->
            val t = if (i == 5) second else 40
            "2026-12-30 02:35:$t +44 I $body"
        }.joinToString("\n").toByteArray())
        assertEquals(CardWakes(6,2,1), at(41).wakes)
        assertNull(at(42).wakes)
        assertNull(at(39).wakes)
    }

    private fun start(number: Long) = block("включение #$number: питание [1] 0.1.64")

    @Test fun onlyMissingBootNumbersInsideFileAreReported() {
        assertNull(parse(start(5000)).gaps)
        assertNull(parse(start(5000) + start(5001)).gaps)
        val data = start(17) + start(20) + start(39) + start(41)
        assertEquals(BootGaps(21,40,40),parse(data).gaps)
        val rows = (1L..101L).filterNot { it in setOf(18L,19L,40L,72L,73L) }
            .fold(ByteArray(0)) { all, n -> all + start(n) }
        assertEquals(BootGaps(5,72,73),parse(rows).gaps)
        assertEquals(101L,parse(rows).boot)
    }

    @Test fun brokenOrAmbiguousSequenceHidesAllGapClaims() {
        for (invalid in listOf(start(0),start(4294967296),start(3),start(4),
            block("включение #5: оборвано"), block("сброс [1] 0.1.62, ошибка NVS"), ByteArray(100))) {
            assertNull(parse(start(1) + start(4) + invalid + start(8)).gaps)
        }
        assertEquals(BootGaps(4294967293L,2,4294967294L),parse(start(1) + start(4294967295)).gaps)
    }

    @Test fun dailySkipsDoNotUseWallClockOrCountersFromOtherModules() {
        val daily = listOf("SYS включение #71: питание (код 1), прошивка 0.1.51",
            "BLE включение #72: питание [1] 0.1.51", "SYS включение #75: питание [1] 0.1.51")
            .joinToString("\n") { "---- +0 I $it" }
        assertEquals(BootGaps(3,72,74),parse(daily.toByteArray()).gaps)
    }
}
