package com.vabugeode.app.protocol

import com.vabugeode.app.model.BatteryLoad
import com.vabugeode.app.model.ForecastState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Протокол BLE v2 — точное отражение docs/protocol.md.
 * Здесь обе стороны: телефон (кодирует команды, разбирает сообщения)
 * и устройство (наоборот) — вторая нужна виртуальному устройству и тестам.
 */
object Proto {
    const val VERSION = 2

    val SERVICE: UUID = UUID.fromString("e0f30001-5642-4744-8a1e-76616275676f")
    val CHAR_STATUS: UUID = UUID.fromString("e0f30002-5642-4744-8a1e-76616275676f")
    val CHAR_COMMAND: UUID = UUID.fromString("e0f30003-5642-4744-8a1e-76616275676f")
    val CHAR_EVENT: UUID = UUID.fromString("e0f30004-5642-4744-8a1e-76616275676f")

    const val MTU = 247

    // Сообщения устройства
    const val MSG_STATUS = 0x01
    const val MSG_SATS = 0x02
    const val MSG_INFO = 0x03
    const val MSG_MARK = 0x04
    const val MSG_POINT = 0x05
    const val MSG_SYNC_DONE = 0x06
    const val MSG_ACK = 0x07
    const val MSG_ALERT = 0x08
    const val MSG_LOG = 0x09
    const val MSG_HIKE_RESULT = 0x0A
    const val MSG_HIKE_STATE = 0x0B
    const val CMD_HIKE_ACTION = 0x1C
    const val CMD_GET_HIKE_END = 0x1D

    // Команды телефона
    const val CMD_SET_TIME = 0x01
    const val CMD_PHONE_POS_V2 = 0x1E
    const val CMD_HIKE_TARGET = 0x1F
    const val CMD_ACTIVE_TARGET = 0x21
    const val CMD_SET_STRIDE = 0x22
    const val CMD_PHONE_POS = 0x02
    const val CMD_RECORD = 0x03
    const val CMD_MARK = 0x04
    const val CMD_CLAP = 0x05
    const val CMD_FIND = 0x06
    const val CMD_SET_INTERVALS = 0x07
    const val CMD_CALIB_ALT = 0x08
    const val CMD_CALIB_COMPASS = 0x09
    const val CMD_BLACKLIST = 0x0A
    const val CMD_GET_INFO = 0x0B
    const val CMD_SESSION = 0x0C
    const val CMD_BYE = 0x0D
    const val CMD_SET_GPS_MODE = 0x0E
    const val CMD_SET_RADIO = 0x0F
    const val CMD_SYNC_TRACK = 0x10
    const val CMD_SYNC_MARKS = 0x11
    const val CMD_ACK_ALERT = 0x12
    const val CMD_SYNC_LOG = 0x13
    const val CMD_SET_DEBUG = 0x14
    const val CMD_NEW_HIKE = 0x15
    const val CMD_DELETE_HIKE = 0x16
    const val CMD_TEMP_OFFSET = 0x18
    const val CMD_SET_START = 0x19
    const val CMD_BLACKLIST_V2 = 0x1A
    const val CMD_ACHIEVEMENT = 0x1B
    const val CMD_PDR_SETTINGS = 0x17

    // Результаты ACK
    const val ACK_OK = 0
    const val ACK_BAD_ARGS = 1
    const val ACK_BUSY = 2
    const val ACK_UNSUPPORTED = 3
    const val ACK_NOT_BONDED = 4

    // Флаги STATUS
    const val F_RECORDING = 1 shl 0
    const val F_GPS_ON = 1 shl 1
    const val F_SPOOF = 1 shl 2
    const val F_TIME_SYNCED = 1 shl 3
    const val F_CHARGING = 1 shl 4
    const val F_SD_OK = 1 shl 5
    const val F_LOW_BATT = 1 shl 6
    const val F_ALERT = 1 shl 7

    // Тревоги (байт alerts)
    const val AL_SPOOF = 1 shl 0
    const val AL_LOW_BATT = 1 shl 1
    const val AL_CRIT_BATT = 1 shl 2
    const val AL_SD_ERROR = 1 shl 3

    // Маячок
    const val COMPANY_ID = 0xFFFF
    const val BEACON_TAG = 0x56
    const val BEACON_SIZE = 18
    const val B_RECORDING = 1 shl 0
    const val B_FIX = 1 shl 1
    const val B_SPOOF = 1 shl 2
    const val B_TIME_OK = 1 shl 3
    const val B_WINDOW = 1 shl 4
    const val B_SD_OK = 1 shl 5

    const val NA16: Int = -32768
    const val HDOP_NA = 255
    const val MAX_TEXT = 60
    const val MAX_LOG_TEXT = 80
    const val MAX_SATS = 24
    const val MAX_BLACKLIST = 24

    const val STATUS_SIZE = 64
    const val POINT_SIZE = 51
    const val STATUS_ALT_SIZE = STATUS_SIZE + 2
    const val STATUS_POWER_SIZE = STATUS_ALT_SIZE + 13
    const val SESSION_POWER = 8
    const val POINT_ALT_SIZE = POINT_SIZE + 9
    const val MAX_LOG_PAGE = 64
    const val SESSION_STATUS_ONLY = 4
    const val SESSION_LIVE = 1
    const val SESSION_ALTITUDE = 2
    const val INFO_ALTITUDE_TRACK = 0x80
    const val INFO_DEVICE_OPTIONS = 0x40
    const val INFO_OPTIONS_MIN_MTU = 91
}

/** Ошибка разбора пакета: неверная версия, длина или тип. */
class ProtocolException(msg: String) : Exception(msg)

// ---------------------------------------------------------------------------
// Сообщения устройства → телефон
// ---------------------------------------------------------------------------

sealed interface DeviceMsg

data class StatusMsg(
    val timeUtc: Long,
    val mode: Int,
    val flags: Int,
    val fix: Int,
    val satsUsed: Int,
    val satsView: Int,
    val hdop: Double?,
    val lat: Double?,
    val lon: Double?,
    val src: Int,
    val spoofMask: Int,
    val altGps: Double?,
    val speedKmh: Double,
    val courseDeg: Double,
    val tempRaw: Double?,
    val tempCorr: Double?,
    val humidity: Double,
    val pressureHpa: Double,
    val altBaro: Double?,
    val trend3h: Double?,
    val battMv: Int,
    val battMa: Double,
    val battPct: Int,
    val usedMah: Int,
    val steps: Long,
    val headingDeg: Double,
    val distanceM: Long,
    val hoursLeft: Double,
    val seq: Int,
    val alerts: Int = 0,
    val relativeAltitudeM: Double? = null,
    val load: BatteryLoad? = null,
) : DeviceMsg {
    fun has(flag: Int) = flags and flag != 0
}

data class SatMsg(val system: Int, val prn: Int, val snr: Int, val used: Boolean)
data class SatsMsg(val sats: List<SatMsg>) : DeviceMsg

data class CheckMsg(val id: Int, val level: Int, val code: Int, val addr: Int)

data class DeviceOptions(
    val movingSec: Int, val campSec: Int, val headingOffset10: Int,
    val inverted: Boolean, val debug: Boolean,
)

data class InfoMsg(
    val fwMajor: Int,
    val fwMinor: Int,
    val fwPatch: Int,
    val chip: Int,
    val uptimeSec: Long,
    val sdTotalMb: Long,
    val sdFreeMb: Long,
    val gnssMask: Int,
    val hikeStartUtc: Long?,
    val checks: List<CheckMsg>,
    val gpsMode: Int = 0,
    val gpsPulseS: Int = 30,
    val beaconS: Int = 30,
    val tempOffset100: Int? = null,
    val strideCm: Int? = null,
    val options: DeviceOptions? = null,
) : DeviceMsg

data class MarkMsg(
    val id: Int,
    val timeUtc: Long,
    val type: Int,
    val lat: Double?,
    val lon: Double?,
    val text: String,
) : DeviceMsg

data class PointAltitude(
    val relativeM: Double?,
    val correctionM: Double?,
    val rawGpsM: Double?,
    val flags: Int,
    val fixType: Int,
    val vdop: Double?,
)

data class PointMsg(
    val timeUtc: Long,
    val lat: Double?,
    val lon: Double?,
    val src: Int,
    val spoof: Boolean,
    val spoofMask: Int,
    val spoofLat: Double?,
    val spoofLon: Double?,
    val tempRaw: Double?,
    val tempCorr: Double?,
    val humidity: Double,
    val pressureHpa: Double,
    val altBaro: Double?,
    val altGps: Double?,
    val battMv: Int,
    val battPct: Int,
    val sats: Int,
    val hdop: Double?,
    val steps: Long,
    val headingDeg: Double,
    val speedKmh: Double,
    val startAnchor: Boolean = false,
    val gpsPolicy:Int=1, val breakBefore:Boolean=false,val uncertain:Boolean=false,
    val altitude: PointAltitude? = null,
    val measurementGap: Boolean = false,
) : DeviceMsg

data class SyncDoneMsg(val what: Int, val count: Long) : DeviceMsg {
    // Failed SD read. The sentinel must still fail packet count validation.
    val incomplete: Boolean get() = count == 0xffff_ffffL
}
data class AckMsg(val cmd: Int, val result: Int) : DeviceMsg
data class AlertMsg(val timeUtc: Long, val alerts: Int, val fresh: Int, val battPct: Int, val spoofMask: Int) : DeviceMsg

/** Строка журнала гаджета. level: 0 ошибка, 1 внимание, 2 инфо, 3 отладка; timeUtc 0 — время неизвестно */
data class LogMsg(
    val seq: Long,
    val timeUtc: Long,
    val uptimeSec: Long,
    val level: Int,
    val timeOk: Boolean,
    val module: Int,
    val text: String,
) : DeviceMsg

/** Сводка маячка (данные производителя в рекламе, без company id). Координат нет намеренно. */
data class BeaconMsg(
    val mode: Int,
    val flags: Int,
    val alerts: Int,
    val tempCorr: Double?,
    val battPct: Int,
    val satsUsed: Int,
    val pressureHpa: Double?,
    val lastRecordUtc: Long,
    val hikeId: Int,
    val counter: Int,
)

// ---------------------------------------------------------------------------
// Команды телефона → устройство
// ---------------------------------------------------------------------------

data class HikeResultMsg(val cmd: Int, val result: Int, val hike: Long) : DeviceMsg

data class HikeStateMsg(val phase: Int, val result: Int, val revision: Long,
    val hike: Long, val endedAt: Long, val operation: Long) : DeviceMsg {
    companion object {
        const val IDLE=0; const val ACTIVE=1; const val RECOVERY=2; const val ENDED=3; const val ERROR=4
        const val START=1; const val FINISH=2; const val RESUME=3; const val SNAPSHOT=255; const val ARCHIVE=254
    }
}

sealed interface Cmd {
    data class HikeEnd(val hike: Long) : Cmd
    data class HikeAction(val action: Int, val expectedHike: Long, val revision: Long, val operation: Long) : Cmd
    data class NewHike(val expectedHike: Long) : Cmd
    data class DeleteHike(val hike: Long) : Cmd
    data class SetTime(val timeUtc: Long, val tzOffsetMin: Int) : Cmd
    data class PhoneEvidence(val lat:Double,val lon:Double,val accuracyM:Int,val ageMs:Long,val provider:Int):Cmd
    data class PhonePos(val lat: Double, val lon: Double, val accuracyM: Int) : Cmd
    data class Record(val on: Boolean) : Cmd
    data class Mark(val type: Int, val text: String) : Cmd
    data object Clap : Cmd
    data object Find : Cmd
    data object AchievementChime : Cmd
    data class SetIntervals(val movingSec: Int, val idleSec: Int) : Cmd
    data class CalibAlt(val altM: Double) : Cmd
    data class CalibCompass(val start: Boolean) : Cmd
    data class TemperatureOffset(val hundredths: Int) : Cmd
    sealed interface Target : Cmd {
        val hike: Long
        val revision: Long
        val position: Pair<Double, Double>?
    }
    data class HikeTarget(override val hike: Long, override val revision: Long,
        override val position: Pair<Double, Double>?) : Target
    data class ActiveTarget(override val hike: Long, override val revision: Long,
        override val position: Pair<Double, Double>?) : Target
    data class SetStart(val hike: Long, val lat: Double, val lon: Double) : Cmd
    data class SetStride(val cm: Int) : Cmd {
        init { require(cm in 30..150) }
    }
    data class PdrSettings(val strideCm: Int, val headingOffset10: Int, val inverted: Boolean) : Cmd
    data class Blacklist(val points: List<Entry>, val explicitRadius: Boolean = false) : Cmd {
        data class Entry(val lat: Double, val lon: Double, val radiusM: Int)
    }
    data object GetInfo : Cmd
    data object ReadOptions : Cmd
    data class Session(val live: Boolean, val includeAltitude: Boolean = false, val statusOnly: Boolean = false, val includePower: Boolean = false) : Cmd
    data object Bye : Cmd
    data class SetGpsMode(val pulse: Boolean, val pulseS: Int) : Cmd
    data class SetRadio(val beaconS: Int) : Cmd
    data class AckAlert(val mask: Int) : Cmd
    data class SyncTrack(val sinceUtc: Long) : Cmd
    data class SyncMarks(val sinceUtc: Long) : Cmd
    data class SyncLog(val sinceSeq: Long, val limit: Int? = null) : Cmd {
        init { require(limit == null || limit in 1..Proto.MAX_LOG_PAGE) }
    }
    data class SetDebug(val on: Boolean) : Cmd
}

// ---------------------------------------------------------------------------
// Кодирование / разбор
// ---------------------------------------------------------------------------

object Codec {

    // ---- Телефон: команды → байты ----

    fun encode(cmd: Cmd): ByteArray = when (cmd) {
        is Cmd.HikeEnd -> packet(Proto.CMD_GET_HIKE_END,4) { u32(cmd.hike) }
        is Cmd.HikeAction -> packet(Proto.CMD_HIKE_ACTION, 13) {
            require(cmd.action in 1..3 && cmd.operation in 1..0xffffffffL && cmd.revision in 1..0xffffffffL && cmd.expectedHike in 0..0xffffffffL)
            u8(cmd.action); u32(cmd.expectedHike); u32(cmd.revision); u32(cmd.operation)
        }
        is Cmd.NewHike -> packet(Proto.CMD_NEW_HIKE, 4) { u32(cmd.expectedHike) }
        is Cmd.DeleteHike -> packet(Proto.CMD_DELETE_HIKE, 4) { u32(cmd.hike) }
        is Cmd.SetTime -> packet(Proto.CMD_SET_TIME, 6) { u32(cmd.timeUtc); i16(cmd.tzOffsetMin) }
        is Cmd.PhoneEvidence -> packet(Proto.CMD_PHONE_POS_V2,15) {coord(cmd.lat);coord(cmd.lon);u16(cmd.accuracyM);u32(cmd.ageMs);u8(cmd.provider)}
        is Cmd.PhonePos -> packet(Proto.CMD_PHONE_POS, 10) { coord(cmd.lat); coord(cmd.lon); u16(cmd.accuracyM) }
        is Cmd.Record -> packet(Proto.CMD_RECORD, 1) { u8(if (cmd.on) 1 else 0) }
        is Cmd.Mark -> {
            val t = utf8Limited(cmd.text)
            packet(Proto.CMD_MARK, 2 + t.size) { u8(cmd.type); u8(t.size); bytes(t) }
        }
        Cmd.Clap -> packet(Proto.CMD_CLAP, 0) {}
        Cmd.Find -> packet(Proto.CMD_FIND, 0) {}
        is Cmd.SetIntervals -> packet(Proto.CMD_SET_INTERVALS, 4) { u16(cmd.movingSec); u16(cmd.idleSec) }
        is Cmd.CalibAlt -> packet(Proto.CMD_CALIB_ALT, 2) { i16(scaled(cmd.altM, 10.0)) }
        is Cmd.TemperatureOffset -> packet(Proto.CMD_TEMP_OFFSET, 2) { i16(cmd.hundredths) }
        is Cmd.Target -> packet(if (cmd is Cmd.ActiveTarget) Proto.CMD_ACTIVE_TARGET else Proto.CMD_HIKE_TARGET, 17) {
            require(cmd !is Cmd.ActiveTarget || cmd.hike > 0)
            require(cmd.hike in 0..0xffffffffL && cmd.revision in 1..0xffffffffL)
            val (lat, lon) = cmd.position ?: (0.0 to 0.0)
            require(lat in -90.0..90.0 && lon in -180.0..180.0)
            u32(cmd.hike); u32(cmd.revision); u8(if (cmd.position == null) 0 else 1); coord(lat); coord(lon)
        }
        is Cmd.SetStart -> packet(Proto.CMD_SET_START, 12) { u32(cmd.hike); coord(cmd.lat); coord(cmd.lon) }
        is Cmd.SetStride -> packet(Proto.CMD_SET_STRIDE, 2) { u16(cmd.cm) }
        is Cmd.PdrSettings -> packet(Proto.CMD_PDR_SETTINGS, 5) { u16(cmd.strideCm); i16(cmd.headingOffset10); u8(if (cmd.inverted) 1 else 0) }
        is Cmd.CalibCompass -> packet(Proto.CMD_CALIB_COMPASS, 1) { u8(if (cmd.start) 1 else 0) }
        is Cmd.Blacklist -> {
            require(cmd.points.size <= Proto.MAX_BLACKLIST) { "Чёрный список: не больше ${Proto.MAX_BLACKLIST} точек" }
            packet(if (cmd.explicitRadius) Proto.CMD_BLACKLIST_V2 else Proto.CMD_BLACKLIST, 1 + 10 * cmd.points.size) {
                u8(cmd.points.size)
                cmd.points.forEach { coord(it.lat); coord(it.lon); u16(it.radiusM) }
            }
        }
        Cmd.AchievementChime -> packet(Proto.CMD_ACHIEVEMENT, 0) {}
        Cmd.GetInfo -> packet(Proto.CMD_GET_INFO, 0) {}
        Cmd.ReadOptions -> packet(Proto.CMD_GET_INFO, 1) { u8(1) }
        is Cmd.Session -> packet(Proto.CMD_SESSION, 1) {
            u8((if (cmd.live) Proto.SESSION_LIVE else 0) or (if (cmd.includeAltitude) Proto.SESSION_ALTITUDE else 0)
                or (if (cmd.statusOnly) Proto.SESSION_STATUS_ONLY else 0)
                or (if (cmd.includePower) Proto.SESSION_POWER else 0))
        }
        Cmd.Bye -> packet(Proto.CMD_BYE, 0) {}
        is Cmd.SetGpsMode -> packet(Proto.CMD_SET_GPS_MODE, 3) { u8(if (cmd.pulse) 1 else 0); u16(cmd.pulseS) }
        is Cmd.SetRadio -> packet(Proto.CMD_SET_RADIO, 2) { u16(cmd.beaconS) }
        is Cmd.AckAlert -> packet(Proto.CMD_ACK_ALERT, 1) { u8(cmd.mask) }
        is Cmd.SyncTrack -> packet(Proto.CMD_SYNC_TRACK, 4) { u32(cmd.sinceUtc) }
        is Cmd.SyncMarks -> packet(Proto.CMD_SYNC_MARKS, 4) { u32(cmd.sinceUtc) }
        is Cmd.SyncLog -> packet(Proto.CMD_SYNC_LOG, if (cmd.limit == null) 4 else 5) {
            u32(cmd.sinceSeq)
            cmd.limit?.let { u8(it) }
        }
        is Cmd.SetDebug -> packet(Proto.CMD_SET_DEBUG, 1) { u8(if (cmd.on) 1 else 0) }
    }

    // ---- Устройство: байты → команда ----

    fun decodeCmd(data: ByteArray): Cmd {
        val r = reader(data)
        return when (val code = r.u8()) {
            Proto.CMD_GET_HIKE_END -> Cmd.HikeEnd(r.u32())
            Proto.CMD_HIKE_ACTION -> Cmd.HikeAction(r.u8(),r.u32(),r.u32(),r.u32()).also {
                if (it.action !in 1..3 || it.operation==0L || it.revision==0L) throw ProtocolException("Неверная операция похода")
            }
            Proto.CMD_NEW_HIKE -> Cmd.NewHike(r.u32())
            Proto.CMD_DELETE_HIKE -> Cmd.DeleteHike(r.u32())
            Proto.CMD_SET_TIME -> Cmd.SetTime(r.u32(), r.i16())
            Proto.CMD_PHONE_POS_V2 -> Cmd.PhoneEvidence(r.coordRaw(),r.coordRaw(),r.u16(),r.u32(),r.u8()).also {if(it.ageMs>30000 || it.provider !in 0..3 || it.accuracyM !in 1..1000)throw ProtocolException("Invalid phone evidence")}
            Proto.CMD_PHONE_POS -> Cmd.PhonePos(r.coordRaw(), r.coordRaw(), r.u16())
            Proto.CMD_RECORD -> Cmd.Record(r.u8() != 0)
            Proto.CMD_MARK -> {
                val type = r.u8()
                val len = r.u8()
                if (len > Proto.MAX_TEXT) throw ProtocolException("Текст метки длиннее ${Proto.MAX_TEXT} байт")
                Cmd.Mark(type, r.string(len))
            }
            Proto.CMD_CLAP -> Cmd.Clap
            Proto.CMD_FIND -> Cmd.Find
            Proto.CMD_ACHIEVEMENT -> Cmd.AchievementChime
            Proto.CMD_SET_INTERVALS -> Cmd.SetIntervals(r.u16(), r.u16())
            Proto.CMD_CALIB_ALT -> Cmd.CalibAlt(r.i16() / 10.0)
            Proto.CMD_TEMP_OFFSET -> Cmd.TemperatureOffset(r.i16())
            Proto.CMD_HIKE_TARGET, Proto.CMD_ACTIVE_TARGET -> {
                val hike = r.u32()
                val revision = r.u32()
                val flag = r.u8()
                val lat = r.coordRaw()
                val lon = r.coordRaw()
                if (revision == 0L || flag !in 0..1 || lat !in -90.0..90.0 || lon !in -180.0..180.0 ||
                    (flag == 0 && (lat != 0.0 || lon != 0.0))
                ) throw ProtocolException("Invalid hike target")
                val position = if (flag == 1) lat to lon else null
                if (code == Proto.CMD_ACTIVE_TARGET) {
                    if (hike == 0L) throw ProtocolException("Missing active hike")
                    Cmd.ActiveTarget(hike, revision, position)
                } else Cmd.HikeTarget(hike, revision, position)
            }
            Proto.CMD_SET_START -> Cmd.SetStart(r.u32(), r.coordRaw(), r.coordRaw())
            Proto.CMD_SET_STRIDE -> {
                val cm = r.u16()
                if (cm !in 30..150) throw ProtocolException("Неверная длина шага")
                Cmd.SetStride(cm)
            }
            Proto.CMD_PDR_SETTINGS -> Cmd.PdrSettings(r.u16(), r.i16(), r.u8() != 0)
            Proto.CMD_CALIB_COMPASS -> Cmd.CalibCompass(r.u8() != 0)
            Proto.CMD_BLACKLIST, Proto.CMD_BLACKLIST_V2 -> {
                val n = r.u8()
                if (n > Proto.MAX_BLACKLIST) throw ProtocolException("Слишком длинный чёрный список: $n")
                Cmd.Blacklist(List(n) { Cmd.Blacklist.Entry(r.coordRaw(), r.coordRaw(), r.u16()) }, code == Proto.CMD_BLACKLIST_V2)
            }
            Proto.CMD_GET_INFO -> when {
                !r.buf.hasRemaining() -> Cmd.GetInfo
                r.u8() == 1 -> Cmd.ReadOptions
                else -> throw ProtocolException("Неверный формат запроса настроек")
            }
            Proto.CMD_SESSION -> r.u8().let { flags ->
                Cmd.Session(flags and Proto.SESSION_LIVE != 0, flags and Proto.SESSION_ALTITUDE != 0, flags and Proto.SESSION_STATUS_ONLY != 0,
                    flags and Proto.SESSION_POWER != 0)
            }
            Proto.CMD_BYE -> Cmd.Bye
            Proto.CMD_SET_GPS_MODE -> Cmd.SetGpsMode(r.u8() != 0, r.u16())
            Proto.CMD_SET_RADIO -> Cmd.SetRadio(r.u16())
            Proto.CMD_ACK_ALERT -> Cmd.AckAlert(r.u8())
            Proto.CMD_SYNC_TRACK -> Cmd.SyncTrack(r.u32())
            Proto.CMD_SYNC_MARKS -> Cmd.SyncMarks(r.u32())
            Proto.CMD_SYNC_LOG -> {
                val since = r.u32()
                val limit = if (r.buf.hasRemaining()) r.u8() else null
                if (limit != null && limit !in 1..Proto.MAX_LOG_PAGE) throw ProtocolException("Неверный размер порции журнала")
                Cmd.SyncLog(since, limit)
            }
            Proto.CMD_SET_DEBUG -> Cmd.SetDebug(r.u8() != 0)
            else -> throw ProtocolException("Неизвестная команда 0x%02X".format(code))
        }.also { r.expectEnd() }
    }

    /** Код команды из сырого пакета (для ACK, даже если аргументы битые). */
    fun cmdCode(data: ByteArray): Int = if (data.size >= 2) data[1].toInt() and 0xFF else 0

    // ---- Устройство: сообщения → байты ----

    fun encode(m: DeviceMsg): ByteArray = when (m) {
        is StatusMsg -> packet(Proto.MSG_STATUS, when {
            m.load != null -> Proto.STATUS_POWER_SIZE
            m.relativeAltitudeM != null -> Proto.STATUS_ALT_SIZE
            else -> Proto.STATUS_SIZE
        } - 2) {
            u32(m.timeUtc); u8(m.mode); u8(m.flags); u8(m.fix)
            u8(m.satsUsed); u8(m.satsView); u8(hdop(m.hdop))
            coord(m.lat); coord(m.lon)
            u8(m.src); u8(m.spoofMask)
            i16(absoluteHeightDm(m.altGps))
            u16(scaled(m.speedKmh, 10.0)); u16(scaled(m.courseDeg, 10.0))
            i16(scaledOrNa(m.tempRaw, 100.0)); i16(scaledOrNa(m.tempCorr, 100.0))
            climate(m.humidity, m.pressureHpa)
            i16(absoluteHeightDm(m.altBaro)); i16(scaledOrNa(m.trend3h, 100.0))
            u16(m.battMv); i16(scaled(m.battMa, 10.0)); u8(m.battPct); u16(m.usedMah)
            u32(m.steps); u16(if (m.headingDeg.isFinite()) scaled(m.headingDeg, 10.0) else 65535); u32(m.distanceM)
            u16(scaled(m.hoursLeft, 10.0)); u16(m.seq); u8(m.alerts)
            if (m.relativeAltitudeM != null || m.load != null)
                i16(scaledOrNa(m.relativeAltitudeM?.takeIf(Double::isFinite), 1.0))
            m.load?.let {
                u8(it.state.code)
                u16(scaled(it.averageMa ?: 0.0, 10.0))
                u16(scaled(it.movingMa ?: 0.0, 10.0))
                u16(scaled(it.restingMa ?: 0.0, 10.0))
                u16(scaled(it.bluetoothMa ?: 0.0, 10.0))
                u32(it.sleepSeconds)
            }
        }
        is SatsMsg -> {
            val sats = m.sats.take(Proto.MAX_SATS)
            packet(Proto.MSG_SATS, 1 + 4 * sats.size) {
                u8(sats.size)
                sats.forEach { u8(it.system); u8(it.prn); u8(it.snr); u8(if (it.used) 1 else 0) }
            }
        }
        is InfoMsg -> packet(Proto.MSG_INFO, 27 + 4 * m.checks.size + when {
            m.options != null -> 11
            m.tempOffset100 != null && m.strideCm != null -> 4
            else -> 0
        }) {
            u8(m.fwMajor); u8(m.fwMinor); u8(m.fwPatch); u8(m.chip)
            u32(m.uptimeSec); u32(m.sdTotalMb); u32(m.sdFreeMb); u8(m.gnssMask)
            u32(m.hikeStartUtc ?: 0)
            u8(m.gpsMode); u16(m.gpsPulseS); u16(m.beaconS)
            u8(m.checks.size)
            m.checks.forEach { u8(it.id); u8(it.level); u8(it.code); u8(it.addr) }
            if (m.tempOffset100 != null && m.strideCm != null) { i16(m.tempOffset100); u16(m.strideCm) }
            m.options?.let {
                require(m.tempOffset100 != null && m.strideCm != null && m.gnssMask and Proto.INFO_DEVICE_OPTIONS != 0)
                u16(it.movingSec); u16(it.campSec); i16(it.headingOffset10)
                u8((if (it.debug) 1 else 0) or (if (it.inverted) 2 else 0))
            }
        }
        is MarkMsg -> {
            val t = utf8Limited(m.text)
            packet(Proto.MSG_MARK, 16 + t.size) {
                u16(m.id); u32(m.timeUtc); u8(m.type); coord(m.lat); coord(m.lon); u8(t.size); bytes(t)
            }
        }
        is PointMsg -> packet(Proto.MSG_POINT, (if (m.altitude != null) Proto.POINT_ALT_SIZE else Proto.POINT_SIZE) - 2) {
            u32(m.timeUtc); coord(m.lat); coord(m.lon)
            u8((m.src and 0x03) or (if (m.spoof) 0x04 else 0) or (if (m.startAnchor) 0x08 else 0) or
                (if (m.gpsPolicy >= 2) 0x10 else 0) or (if (m.breakBefore) 0x20 else 0) or
                (if (m.uncertain) 0x40 else 0) or (if (m.measurementGap) 0x80 else 0))
            u8(m.spoofMask)
            coord(m.spoofLat); coord(m.spoofLon)
            i16(scaledOrNa(m.tempRaw, 100.0)); i16(scaledOrNa(m.tempCorr, 100.0))
            climate(m.humidity, m.pressureHpa)
            i16(absoluteHeightDm(m.altBaro)); i16(absoluteHeightDm(m.altGps))
            u16(m.battMv); u8(m.battPct); u8(m.sats); u8(hdop(m.hdop))
            u32(m.steps); u16(if (m.headingDeg.isFinite()) scaled(m.headingDeg, 10.0) else 65535); u16(scaled(m.speedKmh, 10.0))
            m.altitude?.let {
                i16(scaledOrNa(it.relativeM, 1.0)); i16(scaledOrNa(it.correctionM, 10.0)); i16(scaledOrNa(it.rawGpsM, 1.0))
                u8(it.flags); u8(it.fixType); u8(hdop(it.vdop))
            }
        }
        is SyncDoneMsg -> packet(Proto.MSG_SYNC_DONE, 5) { u8(m.what); u32(m.count) }
        is HikeStateMsg -> packet(Proto.MSG_HIKE_STATE,18) {
            u8(m.phase); u8(m.result); u32(m.revision); u32(m.hike); u32(m.endedAt); u32(m.operation)
        }
        is HikeResultMsg -> packet(Proto.MSG_HIKE_RESULT, 6) { u8(m.cmd); u8(m.result); u32(m.hike) }
        is AckMsg -> packet(Proto.MSG_ACK, 2) { u8(m.cmd); u8(m.result) }
        is AlertMsg -> packet(Proto.MSG_ALERT, 8) { u32(m.timeUtc); u8(m.alerts); u8(m.fresh); u8(m.battPct); u8(m.spoofMask) }
        is LogMsg -> {
            val t = utf8Limited(m.text, Proto.MAX_LOG_TEXT)
            packet(Proto.MSG_LOG, 15 + t.size) {
                u32(m.seq); u32(m.timeUtc); u32(m.uptimeSec)
                u8((m.level and 0x03) or (if (m.timeOk) 0x80 else 0)); u8(m.module); u8(t.size); bytes(t)
            }
        }
    }

    // ---- Телефон: байты → сообщение ----

    fun decodeMsg(data: ByteArray): DeviceMsg {
        val r = reader(data)
        return when (val type = r.u8()) {
            Proto.MSG_STATUS -> {
                val power = data.size == Proto.STATUS_POWER_SIZE
                val extended = data.size == Proto.STATUS_ALT_SIZE
                if (!power) r.expectSize(if (extended) Proto.STATUS_ALT_SIZE else Proto.STATUS_SIZE)
                StatusMsg(
                    timeUtc = r.u32(), mode = r.u8(), flags = r.u8(), fix = r.u8(),
                    satsUsed = r.u8(), satsView = r.u8(), hdop = r.hdop(),
                    lat = r.coord(), lon = r.coord(), src = r.u8(), spoofMask = r.u8(),
                    altGps = r.i16OrNull(10.0), speedKmh = r.u16() / 10.0, courseDeg = r.u16() / 10.0,
                    tempRaw = r.i16OrNull(100.0), tempCorr = r.i16OrNull(100.0),
                    humidity = r.u16() / 100.0, pressureHpa = r.u32() / 100.0,
                    altBaro = r.i16OrNull(10.0), trend3h = r.i16OrNull(100.0),
                    battMv = r.u16(), battMa = r.i16() / 10.0, battPct = r.u8(), usedMah = r.u16(),
                    steps = r.u32(), headingDeg = r.u16().let { if (it == 65535) Double.NaN else it / 10.0 }, distanceM = r.u32(),
                    hoursLeft = r.u16() / 10.0, seq = r.u16(), alerts = r.u8(),
                    relativeAltitudeM = when {
                        power -> r.i16OrNull(1.0)
                        extended -> r.i16OrNull(1.0) ?: Double.NaN
                        else -> null
                    },
                    load = if (power) {
                        val code = r.u8()
                        val state = ForecastState.entries.firstOrNull { it.code == code } ?: ForecastState.MISSING
                        // Only the overall and resting profiles include deep sleep.
                        // Zero means no sample. Awake readings start at 1 mA.
                        fun mean(minTenths: Int) = r.u16().takeIf { it in minTenths..32000 }?.div(10.0)
                        BatteryLoad(state, mean(1), mean(10), mean(1), mean(10), r.u32())
                    } else null,
                ).let {
                    val source = it.src and 0x0f
                    // With GPS off or searching, firmware retains the last accepted pair
                    // with source NONE. Reconstruct the zero axis without promoting it to a fix.
                    val retained = (it.src == 0 || it.src == 0x80) && it.fix <= 1 &&
                        !it.has(Proto.F_SPOOF) && it.spoofMask == 0 &&
                        (it.lat ?: 0.0) in -90.0..90.0 && (it.lon ?: 0.0) in -180.0..180.0
                    // Only an explicit manual anchor permits the origin.
                    if (source == 4 || ((source in 1..2 || retained) && (it.lat != null || it.lon != null)))
                        it.copy(lat = it.lat ?: 0.0, lon = it.lon ?: 0.0)
                    else it
                }
            }
            Proto.MSG_SATS -> {
                val n = r.u8()
                if (n > Proto.MAX_SATS) throw ProtocolException("Слишком много спутников: $n")
                SatsMsg(List(n) { SatMsg(r.u8(), r.u8(), r.u8(), r.u8() and 1 != 0) })
            }
            Proto.MSG_INFO -> {
                val ma = r.u8(); val mi = r.u8(); val pa = r.u8(); val chip = r.u8()
                val up = r.u32(); val tot = r.u32(); val free = r.u32(); val gnss = r.u8()
                val hike = r.u32().takeIf { it != 0L }
                val gpsMode = r.u8(); val pulse = r.u16(); val beacon = r.u16()
                val n = r.u8()
                if (n > 12) throw ProtocolException("Слишком много проверок")
                val checks = List(n) { CheckMsg(r.u8(), r.u8(), r.u8(), r.u8()) }
                // Both values are on the wire together. Discard only the damaged
                // field so its neighbour and the rest of the report remain usable.
                val full = r.buf.remaining() == 11 && gnss and Proto.INFO_DEVICE_OPTIONS != 0
                val extended = full || r.buf.remaining() == 4
                val offset = if (extended) r.i16().takeIf { it in -2000..2000 } else null
                val stride = if (extended) r.u16().takeIf { it in 30..150 } else null
                val options = if (full) {
                    val moving = r.u16()
                    val camp = r.u16()
                    val heading = r.i16()
                    val flags = r.u8()
                    if (moving in 1..3600 && camp in 1..3600 && heading in -1800..1800 && flags in 0..3)
                        DeviceOptions(moving, camp, heading, flags and 2 != 0, flags and 1 != 0)
                    else null
                } else null
                InfoMsg(ma, mi, pa, chip, up, tot, free, gnss, hike, checks, gpsMode, pulse, beacon, offset, stride, options)
            }
            Proto.MSG_MARK -> {
                val id = r.u16(); val t = r.u32(); val mt = r.u8()
                // For MARK, only the pair (0, 0) means no GPS. A single zero is valid.
                val la = r.coordRaw(); val lo = r.coordRaw()
                val located = la != 0.0 || lo != 0.0
                val len = r.u8()
                MarkMsg(id, t, mt, la.takeIf { located }, lo.takeIf { located }, r.string(len))
            }
            Proto.MSG_POINT -> {
                val extended = data.size == Proto.POINT_ALT_SIZE
                r.expectSize(if (extended) Proto.POINT_ALT_SIZE else Proto.POINT_SIZE)
                val t = r.u32(); val la = r.coord(); val lo = r.coord()
                val fl = r.u8()
                PointMsg(
                    timeUtc = t, lat = la, lon = lo,gpsPolicy=if(fl and 0x10!=0)2 else 1,breakBefore=fl and 0x20!=0,uncertain=fl and 0x40!=0, src = fl and 0x03, spoof = fl and 0x04 != 0, startAnchor = fl and 0x08 != 0,
                    measurementGap = fl and 0x80 != 0,
                    spoofMask = r.u8(), spoofLat = r.coord(), spoofLon = r.coord(),
                    tempRaw = r.i16OrNull(100.0), tempCorr = r.i16OrNull(100.0),
                    humidity = r.u16() / 100.0, pressureHpa = r.u32() / 100.0,
                    altBaro = r.i16OrNull(10.0), altGps = r.i16OrNull(10.0),
                    battMv = r.u16(), battPct = r.u8(), sats = r.u8(), hdop = r.hdop(),
                    steps = r.u32(), headingDeg = r.u16().let { if (it == 65535) Double.NaN else it / 10.0 }, speedKmh = r.u16() / 10.0,
                    altitude = if (extended) PointAltitude(
                        r.i16OrNull(1.0), r.i16OrNull(10.0), r.i16OrNull(1.0), r.u8(), r.u8(), r.hdop(),
                    ) else null,
                ).let {
                    if (it.startAnchor || (it.src in 1..2 && (it.lat != null || it.lon != null)))
                        it.copy(lat = it.lat ?: 0.0, lon = it.lon ?: 0.0)
                    else it
                }
            }
            Proto.MSG_SYNC_DONE -> SyncDoneMsg(r.u8(), r.u32())
            Proto.MSG_HIKE_STATE -> HikeStateMsg(r.u8(),r.u8(),r.u32(),r.u32(),r.u32(),r.u32()).also {
                if (it.phase !in 0..4 || it.revision==0L || (it.phase in 1..3 && it.hike==0L) ||
                    (it.result !in 0..4 && it.result !in 254..255)) throw ProtocolException("Неверное состояние похода")
            }
            Proto.MSG_HIKE_RESULT -> HikeResultMsg(r.u8(), r.u8(), r.u32())
            Proto.MSG_ACK -> AckMsg(r.u8(), r.u8())
            Proto.MSG_ALERT -> AlertMsg(r.u32(), r.u8(), r.u8(), r.u8(), r.u8())
            Proto.MSG_LOG -> {
                val seq = r.u32(); val t = r.u32(); val up = r.u32(); val lv = r.u8(); val mod = r.u8()
                val len = r.u8()
                if (len > Proto.MAX_LOG_TEXT) throw ProtocolException("Строка журнала длиннее ${Proto.MAX_LOG_TEXT} байт")
                LogMsg(seq, t, up, lv and 0x03, lv and 0x80 != 0, mod, r.string(len))
            }
            else -> throw ProtocolException("Неизвестный тип сообщения 0x%02X".format(type))
        }.also { r.expectEnd() }
    }

    // ---- Маячок ----

    fun encodeBeacon(m: BeaconMsg): ByteArray {
        val buf = ByteBuffer.allocate(Proto.BEACON_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        val w = Writer(buf)
        w.u8(Proto.VERSION); w.u8(Proto.BEACON_TAG)
        w.u8(m.mode); w.u8(m.flags); w.u8(m.alerts)
        w.i16(scaledOrNa(m.tempCorr, 100.0)); w.u8(m.battPct); w.u8(m.satsUsed)
        w.u16(m.pressureHpa?.takeIf(Double::isFinite)?.let { scaled(it, 10.0) } ?: 0)
        w.u32(m.lastRecordUtc); w.u16(m.hikeId); w.u8(m.counter)
        return buf.array()
    }

    /** Разбор сводки из данных производителя (без company id). null — не наш маячок. */
    fun decodeBeacon(data: ByteArray): BeaconMsg? {
        if (data.size != Proto.BEACON_SIZE) return null
        val r = Reader(data)
        if (r.u8() != Proto.VERSION || r.u8() != Proto.BEACON_TAG) return null
        return BeaconMsg(
            mode = r.u8(), flags = r.u8(), alerts = r.u8(), tempCorr = r.i16OrNull(100.0),
            battPct = r.u8(), satsUsed = r.u8(), pressureHpa = r.u16().takeIf { it != 0 }?.let { it / 10.0 },
            lastRecordUtc = r.u32(), hikeId = r.u16(), counter = r.u8(),
        )
    }

    // ---- Внутреннее ----

    private class Writer(val buf: ByteBuffer) {
        fun u8(v: Int) { buf.put((v and 0xFF).toByte()) }
        fun u16(v: Int) { buf.putShort((v.coerceIn(0, 0xFFFF) and 0xFFFF).toShort()) }
        fun i16(v: Int) { buf.putShort(v.coerceIn(-32768, 32767).toShort()) }
        fun u32(v: Long) { buf.putInt((v.coerceIn(0, 0xFFFFFFFFL) and 0xFFFFFFFFL).toInt()) }
        fun coord(v: Double?) { buf.putInt(if (v == null) 0 else (v * 1e7).roundToLong().toInt()) }
        fun bytes(b: ByteArray) { buf.put(b) }
    }

    private inline fun packet(type: Int, payload: Int, body: Writer.() -> Unit): ByteArray {
        val buf = ByteBuffer.allocate(2 + payload).order(ByteOrder.LITTLE_ENDIAN)
        val w = Writer(buf)
        w.u8(Proto.VERSION); w.u8(type)
        w.body()
        check(buf.position() == buf.capacity()) { "Размер пакета 0x%02X: ${buf.position()} вместо ${buf.capacity()}".format(type) }
        return buf.array()
    }

    private class Reader(val data: ByteArray) {
        val buf: ByteBuffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        private fun need(n: Int) {
            if (buf.remaining() < n) throw ProtocolException("Пакет короче ожидаемого (${data.size} байт)")
        }
        fun u8(): Int { need(1); return buf.get().toInt() and 0xFF }
        fun u16(): Int { need(2); return buf.short.toInt() and 0xFFFF }
        fun i16(): Int { need(2); return buf.short.toInt() }
        fun u32(): Long { need(4); return buf.int.toLong() and 0xFFFFFFFFL }
        fun i32(): Int { need(4); return buf.int }
        fun coordRaw(): Double = i32() / 1e7
        fun coord(): Double? = i32().takeIf { it != 0 }?.let { it / 1e7 }
        fun i16OrNull(scale: Double): Double? = i16().takeIf { it != Proto.NA16 }?.let { it / scale }
        fun hdop(): Double? = u8().takeIf { it != Proto.HDOP_NA }?.let { it / 10.0 }
        fun string(len: Int): String {
            need(len)
            val b = ByteArray(len); buf.get(b)
            return String(b, Charsets.UTF_8)
        }
        fun expectSize(n: Int) {
            if (data.size != n) throw ProtocolException("Неверная длина пакета 0x%02X: ${data.size} вместо $n".format(data[1]))
        }
        fun expectEnd() {
            if (buf.remaining() != 0) throw ProtocolException("Лишние ${buf.remaining()} байт в пакете")
        }
    }

    private fun reader(data: ByteArray): Reader {
        if (data.size < 2) throw ProtocolException("Пакет слишком короткий: ${data.size} байт")
        val r = Reader(data)
        val ver = r.u8()
        if (ver != Proto.VERSION) throw ProtocolException("Версия протокола $ver, ожидается ${Proto.VERSION}")
        return r
    }

    private fun scaled(v: Double, k: Double): Int = (v * k).roundToInt()
    private fun Writer.climate(humidity: Double, pressure: Double) {
        u16(if (humidity.isFinite()) scaled(humidity, 100.0) else 0)
        u32(if (pressure.isFinite()) (pressure * 100).roundToLong() else 0L)
    }

    private fun absoluteHeightDm(metres: Double?): Int =
        scaledOrNa(metres?.takeIf { it in -3276.7..3276.7 }, 10.0)

    private fun scaledOrNa(v: Double?, k: Double): Int =
        if (v == null || !v.isFinite()) Proto.NA16 else (v * k).roundToInt().coerceIn(-32767, 32767)
    private fun hdop(v: Double?): Int = if (v == null) Proto.HDOP_NA else (v * 10).roundToInt().coerceIn(0, 254)

    /** Точный размер перед отправкой. Незавершённую пару UTF-16 не заменяем знаком вопроса. */
    fun markTextBytes(text: String): Int? = try {
        text.encodeToByteArray(throwOnInvalidSequence = true).size
    } catch (_: java.nio.charset.CharacterCodingException) {
        null
    }

    /** Ограничение пакета по целым кодовым точкам UTF-8, включая символы вне BMP. */
    fun utf8Limited(s: String, max: Int = Proto.MAX_TEXT): ByteArray {
        require(max >= 0)
        val bytes = s.encodeToByteArray()
        if (bytes.size <= max) return bytes
        var end = max
        // Если первый исключённый байт продолжает символ, исключаем весь символ.
        while (end > 0 && (bytes[end].toInt() and 0xc0) == 0x80) end--
        return bytes.copyOf(end)
    }
}

/** Байты в hex для журнала обмена. */
fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }
