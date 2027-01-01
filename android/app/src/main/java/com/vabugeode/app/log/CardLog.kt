package com.vabugeode.app.log

import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.LogMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.protocol.ProtocolException
import java.io.InputStream
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Local, read-only snapshot. Keep only typed numbers, never private messages or positions. */
internal data class CardReport(
    val rows: Int = 0,
    val damaged: Int = 0,
    val lastUtc: Long? = null,
    val clockTrusted: Boolean = false,
    val boot: Long? = null,
    val reset: Int? = null,
    val recording: Boolean? = null,
    val voltageMv: Int? = null,
    val battery: Int? = null,
    val sdErrors: Long? = null,
    val brownouts: Long? = null,
    val powerStarts: Long? = null,
    val panics: Long? = null,
    val watchdogs: Long? = null,
    val romCode: Int? = null,
    val delayCount: Int = 0,
    val lastDelay: LoopDelay? = null,
    val longestDelay: LoopDelay? = null,
    val wakes: CardWakes? = null,
    val gaps: BootGaps? = null,
    val probe: CardProbe? = null,
    val pairedCounters: BootCounters? = null,
    val panel: CardPanel? = null,
) : java.io.Serializable

/** Only explicit outcomes. Older '?' and numeric fields cannot identify a failed probe. */
internal enum class CardProbe { SKIPPED, MOUNT_FAILED, READ_FAILED }

/** Only the explicit startup mode, never a diagnosis of LCD health. */
internal enum class CardPanel { ACK_3E, ACK_3F, WRITE_ONLY }

/** Only gaps between two observed numbers in this file. No timing or cause inferred. */
internal data class BootGaps(val missing: Long, val lastStart: Long, val lastEnd: Long) : java.io.Serializable

/** all.bin/old.bin contain 100-byte slots. Daily logs are UTF-8 UTC, not phone local time. */
internal object CardLog {
    class Unknown : Exception()
    class TooLarge : Exception()

    private const val LIMIT = 8 * 1024 * 1024
    private val date = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", java.util.Locale.ROOT)
        .withResolverStyle(java.time.format.ResolverStyle.STRICT)
    private val daily = Regex("""(----|[0-9-]{10} [0-9:]{8})(\??) \+\d{1,10} [EWID] ([A-Z]{2,6}) (.*)""")
    private val bootPattern = Regex("""^включение #(\d{1,10}): .*?(?:\(код (\d{1,3})\)|\[(\d{1,3})])""")
    private val rawCode = Regex(""" ROM=([0-9A-Fa-f]{2})$""")
    private val noCounters = Regex("""^сброс \[(\d{1,3})] """)
    private val old = Regex("""^перезагрузки: питание (\d+), сбой (\d+), сторож (\d+)(?:, просадка (\d+))?""")
    private val totals = Regex("""^пит (\d+) сбой (\d+) WDT (\d+) спад U (\d+)$""")
    private val state = Regex("""^ST mode=\d+ rec=([01])(?: |$)""")
    private val batteryPattern = Regex(""" U=(\d)\.(\d{3}) I=\S+ (\d{1,3})%""")
    private val busPattern = Regex(
        """I2C: LCD=(0x3E|0x3F|без ACK) (?:SENS=(?:пауза|тест)|""" +
            """BME280=(?:да|нет|ID[?]) INA219=(?:да|нет) MPU6050=(?:да|нет|0x72) QMC=(?:да|нет))"""
    )
    private val probePattern = Regex("""SYS heap=\d{1,10}K min=\d{1,10}K psram=\d{1,10}K sd=(idle|mount|io) up=\d{1,10}s boots=\d{1,10}""")
    private val sd = Regex(""" sd=(\d{1,10})(?: |$)""")

    fun read(input: InputStream, checkActive: () -> Unit = {}): CardReport {
        val stream = input.buffered()
        // A length byte can be an ASCII digit. If the first slot has a
        // damaged version, look for a complete log record before falling
        // back to lines. Keep alignment and never search inside a payload.
        val sniff = ByteArray(100)
        stream.mark(401)
        var binary = false
        for (index in 0 until 4) {
            var filled = 0
            while (filled < sniff.size) {
                val n = stream.read(sniff, filled, sniff.size - filled)
                if (n <= 0) break
                filled += n
            }
            if (filled < sniff.size) break
            if (unpack(sniff, filled) != null) {
                binary = true
                break
            }
            if (sniff[1].toInt() == Proto.VERSION && sniff[2].toInt() == Proto.MSG_LOG) binary = true
        }
        stream.reset()
        val slot = if (binary) sniff else ByteArray(256)
        var used = 0
        var tooLong = false
        var bytes = 0
        var report = CardReport()
        val wakes = WakeBlock()
        var awaitingTotals = false
        var paired: BootCounters? = null
        var gaps: BootGaps? = null
        var inOrder = true
        var awaitBus = false

        fun accept() {
            val row = if (tooLong) null else if (binary) unpack(slot, used) else parse(slot, used)
            wakes.accept(row)
            val previous = report.boot
            report = if (row == null) report.copy(damaged = report.damaged + 1) else report.append(row)
            // Never subtract numbers from different launches. Each supported
            // boot writes its cumulative totals immediately after its header.
            val header = row != null && row.module == 0 && bootHeader(row.text)
            if (header) {
                paired = null
                awaitBus = report.reset != null
            }
            // A missing row might have been another boot. Don't attach
            // a later mode to an earlier header across a damaged slot.
            if (row == null) {
                awaitBus = false
                if (report.panel != null) report = report.copy(panel = null)
            } else if (awaitBus && row.module == 4 && row.text.startsWith("I2C:")) {
                awaitBus = false
                report = report.copy(panel = when (busPattern.matchEntire(row.text)?.groupValues?.get(1)) {
                    "0x3E" -> CardPanel.ACK_3E
                    "0x3F" -> CardPanel.ACK_3F
                    "без ACK" -> CardPanel.WRITE_ONLY
                    else -> null
                })
            }
            if (row != null && row.module == 0 &&
                (row.text.startsWith("перезагрузки:") || row.text.startsWith("пит "))) {
                paired = if (awaitingTotals) BootCounters.from(report) else null
            }
            awaitingTotals = header
            // With a corrupt slot, an unnumbered boot, a reset counter or a
            // shuffled file, a missing number could have been seen already.
            if (inOrder && (row == null || row.module == 0 && bootHeader(row.text))) {
                val current = report.boot
                if (row == null || current == null || current !in 1..0xffff_ffffL ||
                    (previous != null && previous >= current)) {
                    gaps = null
                    inOrder = false
                } else if (previous != null && current - previous > 1) {
                    gaps = BootGaps((gaps?.missing ?: 0L) + (current - previous - 1), previous + 1, current - 1)
                }
            }
            used = 0
            tooLong = false
        }
        while (true) {
            if (bytes % 8192 == 0) checkActive()
            val byte = stream.read()
            if (byte == -1) break
            if (++bytes > LIMIT) throw TooLarge()
            if (!binary && byte == 10) accept()
            else {
                if (used < slot.size) slot[used++] = byte.toByte() else tooLong = true
                if (binary && used == slot.size) accept()
            }
        }
        if (used > 0) accept()
        if (report.rows == 0) throw Unknown()
        return report.copy(wakes = wakes.result, gaps = gaps, pairedCounters = paired.takeIf { inOrder })
    }

    private fun unpack(buf: ByteArray, size: Int): LogMsg? {
        val length = buf[0].toInt()
        if (size != 100 || length !in 17..(17 + Proto.MAX_LOG_TEXT) ||
            buf[1].toInt() != Proto.VERSION || buf[2].toInt() != Proto.MSG_LOG ||
            buf[15].toInt() and 0x7c != 0 || buf[16].toInt() !in LogText.MODULES.indices
        ) return null
        return try {
            (Codec.decodeMsg(buf.copyOfRange(1, length + 1)) as? LogMsg)?.takeUnless { '\uFFFD' in it.text }
        } catch (_: ProtocolException) { null }
    }

    private fun parse(buf: ByteArray, size: Int): LogMsg? {
        val line = String(buf, 0, size, Charsets.UTF_8).removePrefix("\uFEFF").removeSuffix("\r")
        if ('\uFFFD' in line) return null
        val (stamp, doubt, tag, body) = daily.matchEntire(line)?.destructured ?: return null
        val module = LogText.MODULES.indexOf(tag)
        if (module < 0) return null
        val utc = if (stamp == "----") 0L else try {
            LocalDateTime.parse(stamp, date).toEpochSecond(ZoneOffset.UTC)
        } catch (_: DateTimeException) { return null }
        return LogMsg(0, utc, 0, 0, doubt.isEmpty() && utc > 0, module, body)
    }

    private fun bootHeader(text: String) = text.startsWith("включение #") || text.startsWith("сброс [")

    private fun CardReport.append(row: LogMsg): CardReport {
        val line = row.text
        val next = copy(rows = rows + 1, lastUtc = row.timeUtc.takeIf { it > 0 }, clockTrusted = row.timeOk)
        if (row.module == 4 && line.startsWith("ENV ")) {
            val fields = batteryPattern.find(line)?.groupValues
            val mv = fields?.let { it[1].toInt() * 1000 + it[2].toInt() }
            return next.copy(voltageMv = mv, battery = fields?.get(3)?.toInt()?.takeIf { it <= 100 })
        }
        if (row.module != 0) return next
        // Never combine a current boot with readings left over from an older one.
        if (bootHeader(line)) {
            val fields = bootPattern.find(line)?.groupValues
            val cause = fields?.let { it[2].ifEmpty { it[3] }.toIntOrNull() }
                ?: noCounters.find(line)?.groupValues?.get(1)?.toIntOrNull()
            return CardReport(next.rows, next.damaged, next.lastUtc, next.clockTrusted,
                boot = fields?.get(1)?.toLongOrNull(), reset = cause,
                romCode = if (cause == null) null else rawCode.find(line)?.groupValues?.get(1)?.toIntOrNull(16))
        }
        LoopDelay.parse(row)?.let { delay ->
            return next.copy(delayCount = delayCount + 1, lastDelay = delay,
                longestDelay = if (longestDelay == null || delay.totalMs >= longestDelay.totalMs) delay else longestDelay)
        }
        val short = totals.matchEntire(line)
        val fields = short ?: old.find(line)
        if (fields != null) {
            // Legacy totals often exceed the device's 80-byte limit. Keep
            // earlier complete fields, never infer a number from its prefix.
            val capped = short == null && line.toByteArray().size >= Proto.MAX_LOG_TEXT
            fun count(index: Int): Long? {
                val field = fields.groups[index] ?: return null
                if (capped && field.range.last == line.lastIndex) return null
                return field.value.toLongOrNull()
            }
            return next.copy(powerStarts = count(1), panics = count(2), watchdogs = count(3), brownouts = count(4))
        }
        if (line.startsWith("ST ")) return next.copy(recording = state.find(line)?.let { it.groupValues[1] == "1" },
            voltageMv = null, battery = null, sdErrors = null, probe = null)
        if (line.startsWith("SYS heap=")) {
            return next.copy(probe = when (probePattern.matchEntire(line)?.groupValues?.get(1)) {
                "idle" -> CardProbe.SKIPPED
                "mount" -> CardProbe.MOUNT_FAILED
                "io" -> CardProbe.READ_FAILED
                else -> null
            })
        }
        if (line.startsWith("ERR ")) return next.copy(sdErrors = sd.find(line)?.groupValues?.get(1)?.toLongOrNull())
        return next
    }
}
