package com.vabugeode.app.protocol

import com.vabugeode.app.model.BatteryLoad
import com.vabugeode.app.model.ForecastState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecTest {

    private val status = StatusMsg(
        timeUtc = 1_793_000_000, mode = 2, flags = Proto.F_RECORDING or Proto.F_GPS_ON or Proto.F_SD_OK,
        fix = 3, satsUsed = 9, satsView = 12, hdop = 0.9,
        lat = 60.1580123, lon = 30.5150456, src = 1, spoofMask = 0,
        altGps = 71.3, speedKmh = 4.3, courseDeg = 123.4,
        tempRaw = 7.85, tempCorr = -1.25, humidity = 81.5, pressureHpa = 1012.37,
        altBaro = 68.2, trend3h = -3.4, battMv = 3987, battMa = 47.3, battPct = 83, usedMah = 512,
        steps = 12345, headingDeg = 359.9, distanceM = 6789, hoursLeft = 41.5, seq = 65535, alerts = 0b1010,
    )

    @Test fun powerExtensionMatchesS3AndRequiresCompletePacket() {
        val load = BatteryLoad(ForecastState.READY, 105.5, 130.0, 90.0, null, 7200)
        val msg = status.copy(relativeAltitudeM = -125.0, load = load)
        val bytes = Codec.encode(msg)
        assertEquals(79, bytes.size)
        assertArrayEquals(Codec.encode(status), bytes.copyOf(64))
        assertArrayEquals(byteArrayOf(-125, -1, 3, 31, 4, 20, 5, -124, 3, 0, 0, 32, 28, 0, 0), bytes.copyOfRange(64,79))
        assertEquals(msg, Codec.decodeMsg(bytes))
        val noAltitude = status.copy(load = load.copy(state = ForecastState.LEARNING))
        assertEquals(noAltitude, Codec.decodeMsg(Codec.encode(noAltitude)))
        assertTrue(runCatching { Codec.decodeMsg(bytes.copyOf(78)) }.isFailure)
        val session = Cmd.Session(false, includeAltitude = true, statusOnly = true, includePower = true)
        assertEquals(14, Codec.encode(session).last().toInt())
        assertEquals(session, Codec.decodeCmd(Codec.encode(session)))
    }

    @Test fun deepSleepAllowsTenthsOfAMilliampOnlyInTheTwoProfilesThatIncludeIt() {
        for (raw in (0..10) + listOf(31999, 32000, 32001, 65535)) {
            val current = raw / 10.0
            val load = BatteryLoad(ForecastState.READY, current, current, current, current, 3600)
            val actual = Codec.decodeMsg(Codec.encode(status.copy(load = load)))
            val sleep = current.takeIf { raw in 1..32000 }
            val awake = current.takeIf { raw in 10..32000 }
            assertEquals("raw=$raw", status.copy(load = BatteryLoad(
                ForecastState.READY, sleep, awake, sleep, awake, 3600
            )), actual)
        }
    }

    @Test fun preserveGpsOnEquatorAndPrimeMeridianButNotMissingPairs() {
        for (src in listOf(1, 2, 0x81)) {
            listOf(status.copy(src = src, lat = 0.0), status.copy(src = src, lon = 0.0),
                status.copy(src = src, lat = null, lon = null)).forEach {
                assertEquals(it, Codec.decodeMsg(Codec.encode(it)))
            }
        }
    }

    @Test
    fun statusRoundTrip() {
        val bytes = Codec.encode(status)
        assertEquals(Proto.STATUS_SIZE, bytes.size)
        assertEquals(status, Codec.decodeMsg(bytes))
    }

    @Test
    fun altitudeStatusKeepsPressureAndDistinguishesMissingEstimateFromLegacyStatus() {
        val updated = status.copy(relativeAltitudeM = -125.0)
        val bytes = Codec.encode(updated)
        assertEquals(Proto.STATUS_ALT_SIZE, bytes.size)
        assertArrayEquals(Codec.encode(status), bytes.copyOf(Proto.STATUS_SIZE))
        assertEquals(updated, Codec.decodeMsg(bytes))
        assertEquals(status.copy(relativeAltitudeM = Double.NaN),
            Codec.decodeMsg(Codec.encode(status.copy(relativeAltitudeM = Double.NaN))))
    }

    @Test
    fun statusNullFields() {
        val m = status.copy(hdop = null, lat = null, lon = null, altGps = null, tempRaw = null, tempCorr = null, altBaro = null, trend3h = null)
        val d = Codec.decodeMsg(Codec.encode(m)) as StatusMsg
        assertNull(d.hdop); assertNull(d.lat); assertNull(d.altGps); assertNull(d.tempCorr); assertNull(d.trend3h)
    }

    @Test
    fun statusHeaderAndLittleEndian() {
        val b = Codec.encode(status)
        assertEquals(2, b[0].toInt())                    // версия
        assertEquals(Proto.MSG_STATUS, b[1].toInt())     // тип
        // time_utc = 1 793 000 000 = 0x6ADF0240 → 40 02 DF 6A
        assertArrayEquals(byteArrayOf(0x40, 0x02, 0xDF.toByte(), 0x6A), b.copyOfRange(2, 6))
        // temp_corr −1,25 °C → −125 = 0xFF83 → 83 FF (смещение 30)
        assertArrayEquals(byteArrayOf(0x83.toByte(), 0xFF.toByte()), b.copyOfRange(30, 32))
    }

    @Test
    fun pointRoundTrip() {
        val p = PointMsg(
            timeUtc = 1_793_000_010, lat = 60.12, lon = 30.55, src = 2, spoof = true, spoofMask = 0b101011 or 0x80,
            spoofLat = 60.0346, spoofLon = 30.5693, tempRaw = 2.0, tempCorr = 0.5, humidity = 90.0,
            pressureHpa = 1003.5, altBaro = 110.0, altGps = 12.0, battMv = 3900, battPct = 79,
            sats = 10, hdop = 0.7, steps = 16890, headingDeg = 85.0, speedKmh = 31.5,
        )
        listOf(p.copy(src = 1, lat = 0.0), p.copy(lon = 0.0),
            p.copy(lat = null, lon = null)).forEach {
            assertEquals(it, Codec.decodeMsg(Codec.encode(it)))
        }
        val b = Codec.encode(p)
        assertEquals(Proto.POINT_SIZE, b.size)
        assertEquals(p, Codec.decodeMsg(b))
        val updated = p.copy(altitude = PointAltitude(-125.0, -2.5, 317.0, 9, 3, 1.3))
        val extended = Codec.encode(updated)
        assertEquals(Proto.POINT_ALT_SIZE, extended.size)
        assertArrayEquals(b, extended.copyOf(b.size))
        assertArrayEquals(byteArrayOf(0x83.toByte(), 0xff.toByte(), 0xe7.toByte(), 0xff.toByte(),
            0x3d, 0x01, 9, 3, 13), extended.copyOfRange(b.size, extended.size))
        assertEquals(updated, Codec.decodeMsg(extended))
    }

    @Test
    fun otherMessagesRoundTrip() {
        val msgs = listOf(
            SatsMsg(listOf(SatMsg(0, 5, 41, true), SatMsg(1, 33, 18, false))),
            InfoMsg(0, 1, 0, 1, 3600, 7580, 7400, 0b11, 1_793_000_000, listOf(CheckMsg(4, 1, 3, 0x0D), CheckMsg(7, 0, 0, 0))),
            InfoMsg(0, 1, 0, 1, 10, 0, 0, 0, null, emptyList()),
            MarkMsg(7, 1_793_000_100, 2, 60.1, 30.5, "Граффити на стене цеха"),
            MarkMsg(8, 1_793_000_200, 5, null, null, ""),
            SyncDoneMsg(Proto.CMD_SYNC_TRACK, 1234),
            AckMsg(Proto.CMD_MARK, Proto.ACK_BAD_ARGS),
            HikeResultMsg(Proto.CMD_DELETE_HIKE, Proto.ACK_OK, 1_793_000_000),
            AlertMsg(1_793_000_300, 3, 1, 14, 5),
            InfoMsg(0, 1, 0, 1, 10, 0, 0, 0, null, emptyList(), gpsMode = 1, gpsPulseS = 60, beaconS = 0),
        )
        msgs.forEach { assertEquals(it, Codec.decodeMsg(Codec.encode(it))) }
    }

    @Test
    fun hikeTargetPacketDistinguishesZeroCoordinatesFromClear() {
        val zero = Cmd.HikeTarget(0, 1, 0.0 to 0.0)
        val clear = zero.copy(position = null)
        val encoded = Codec.encode(zero)
        assertArrayEquals(byteArrayOf(2, 0x1F, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0), encoded)
        assertEquals(zero, Codec.decodeCmd(encoded))
        assertEquals(clear, Codec.decodeCmd(Codec.encode(clear)))
        assertEquals(zero.copy(position = 60.1234567 to -179.9999),
            Codec.decodeCmd(Codec.encode(zero.copy(position = 60.1234567 to -179.9999))))
        encoded[10] = 2
        org.junit.Assert.assertThrows(ProtocolException::class.java) { Codec.decodeCmd(encoded) }
    }

    @Test
    fun commandsRoundTrip() {
        val cmds = listOf(
            Cmd.SetTime(1_793_000_000, 180),
            Cmd.NewHike(1_793_000_000), Cmd.DeleteHike(1_793_000_001),
            Cmd.PhonePos(59.9386, 30.3141, 25),
            Cmd.Record(true), Cmd.Record(false),
            Cmd.Mark(4, "Старая водонапорная башня"),
            Cmd.Clap, Cmd.Find,
            Cmd.SetIntervals(10, 60),
            Cmd.CalibAlt(45.5),
            Cmd.CalibCompass(true),
            Cmd.Blacklist(listOf(Cmd.Blacklist.Entry(60.0346, 30.5693, 1000), Cmd.Blacklist.Entry(60.1161, 31.3864, 1000))),
            Cmd.GetInfo,
            Cmd.SyncTrack(1_793_000_000), Cmd.SyncMarks(0),
            Cmd.SyncLog(5, 64), Cmd.SyncLog(0, 1), Cmd.Session(false, includeAltitude = true, statusOnly = true),
            Cmd.Session(true), Cmd.Session(false), Cmd.Session(false, includeAltitude = true), Cmd.Bye,
            Cmd.SetGpsMode(true, 45), Cmd.SetRadio(0), Cmd.AckAlert(3),
        )
        cmds.forEach { assertEquals(it, Codec.decodeCmd(Codec.encode(it))) }
    }

    @Test
    fun allPacketsFitMtu() {
        val longMark = MarkMsg(1, 0, 6, 60.0, 30.0, "я".repeat(100))
        val sats = SatsMsg(List(30) { SatMsg(0, it, 30, true) })
        val bl = Cmd.Blacklist(List(Proto.MAX_BLACKLIST) { Cmd.Blacklist.Entry(60.0, 30.0, 1000) })
        // ATT-пакет: MTU − 3 байта заголовка
        val max = Proto.MTU - 3
        assertTrue(Codec.encode(longMark).size <= max)
        assertTrue(Codec.encode(sats).size <= max)
        assertTrue(Codec.encode(bl).size <= max)
    }

    @Test
    fun longTextIsCutOnCharBoundary() {
        // «я» — 2 байта в UTF-8: 60 байт = 30 символов, без обрезанной половинки
        val d = Codec.decodeMsg(Codec.encode(MarkMsg(1, 0, 6, null, null, "я".repeat(100)))) as MarkMsg
        assertEquals("я".repeat(30), d.text)
    }

    @Test
    fun markAndLogLimitsPreserveWholeCodePoints() {
        val prefix = "я".repeat(29) + "!"
        val mark = Codec.decodeCmd(Codec.encode(Cmd.Mark(0, prefix + "🌲"))) as Cmd.Mark
        assertEquals(prefix, mark.text)
        val exact = "я".repeat(28) + "🌲"
        assertEquals(60, Codec.markTextBytes(exact))
        assertEquals(exact, Codec.utf8Limited(exact).decodeToString())
        assertEquals(63, Codec.markTextBytes(prefix + "🌲"))
        assertNull(Codec.markTextBytes("🌲".take(1)))
        for (symbol in listOf("a", "я", "雪", "🌲")) {
            val length = symbol.encodeToByteArray().size
            for (limit in 0..length) {
                assertEquals(if (limit == length) symbol else "", Codec.utf8Limited(symbol, limit).decodeToString())
            }
        }
        val log = "z".repeat(Proto.MAX_LOG_TEXT - 1)
        assertEquals(log, Codec.utf8Limited(log + "🌲", Proto.MAX_LOG_TEXT).decodeToString())
    }

    @Test fun nonFiniteClimateValuesUseTheSameMissingCodesAsTheInstrument() {
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            val empty = status.copy(tempRaw = invalid, tempCorr = invalid, altBaro = invalid,
                trend3h = invalid, humidity = invalid, pressureHpa = invalid)
            assertArrayEquals(Codec.encode(empty.copy(tempRaw = null, tempCorr = null, altBaro = null,
                trend3h = null, humidity = 0.0, pressureHpa = 0.0)), Codec.encode(empty))
            val beacon = BeaconMsg(1, 0, 0, invalid, 80, 0, invalid, 0, 0, 0)
            assertArrayEquals(Codec.encodeBeacon(beacon.copy(tempCorr = null, pressureHpa = null)),
                Codec.encodeBeacon(beacon))
            val point = PointMsg(1793000000, null, null, 0, false, 0, null, null,
                invalid, invalid, invalid, invalid, invalid, invalid, 4000, 80, 0, null, 0, 0.0, 0.0)
            assertArrayEquals(Codec.encode(point.copy(tempRaw = null, tempCorr = null,
                humidity = 0.0, pressureHpa = 0.0, altBaro = null, altGps = null)), Codec.encode(point))
        }
    }

    @Test fun legacyAbsoluteHeightNeverInventsAFlatSummit() {
        for (alt in listOf(-3276.8, -3276.7, 0.0, 3276.7, 3276.71, 4200.4, 8848.9)) {
            val decoded = Codec.decodeMsg(Codec.encode(status.copy(altGps = alt, altBaro = alt))) as StatusMsg
            assertEquals(alt.takeIf { it in -3276.7..3276.7 }, decoded.altGps)
            assertEquals(decoded.altGps, decoded.altBaro)
        }
    }

    @Test
    fun beaconRoundTrip() {
        val m = BeaconMsg(1, 0b101, 2, -3.5, 14, 0, null, 1_793_000_000, 0xFFFF, 255)
        val b = Codec.encodeBeacon(m)
        assertEquals(Proto.BEACON_SIZE, b.size)
        assertEquals(m, Codec.decodeBeacon(b))
        b[1] = 0x00
        assertNull("чужой маячок", Codec.decodeBeacon(b))
    }

    @Test(expected = ProtocolException::class)
    fun wrongVersionRejected() {
        val b = Codec.encode(status); b[0] = 1
        Codec.decodeMsg(b)
    }

    @Test(expected = ProtocolException::class)
    fun truncatedRejected() {
        Codec.decodeMsg(Codec.encode(status).copyOf(40))
    }

    @Test(expected = ProtocolException::class)
    fun unknownCommandRejected() {
        Codec.decodeCmd(byteArrayOf(1, 0x7F))
    }
}
