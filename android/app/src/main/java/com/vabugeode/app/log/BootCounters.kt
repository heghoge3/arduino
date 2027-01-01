package com.vabugeode.app.log

import java.io.InputStream

/** Two cumulative observations, no assumption about how long a reset lasted.
 * Neither input contains a device identity. Only compare files chosen as a pair. */
internal data class BootCounters(
    val number: Long,
    val power: Long,
    val crashes: Long?,
    val watchdogs: Long?,
    val brownouts: Long?,
) : java.io.Serializable {
    private fun consistent(): Boolean {
        val values = listOfNotNull(power, crashes, watchdogs, brownouts)
        return number in 1..0xffff_ffffL && values.all { it in 0..number } && values.sum() <= number
    }

    fun until(newer: BootCounters): BootChange? {
        if (!consistent() || !newer.consistent() || newer.number < number) return null
        fun delta(before: Long?, after: Long?) = if (after != null && before != null) after - before else null
        val change = BootChange(number, newer.number, newer.power - power, delta(crashes, newer.crashes),
            delta(watchdogs, newer.watchdogs), delta(brownouts, newer.brownouts))
        val differences = listOfNotNull(change.power, change.crashes, change.watchdogs, change.brownouts)
        return change.takeIf { differences.none { it < 0 } && differences.sum() <= it.total }
    }

    companion object {
        fun from(report: CardReport): BootCounters? {
            val n = report.boot ?: return null
            val power = report.powerStarts ?: return null
            return BootCounters(n, power, report.panics, report.watchdogs, report.brownouts).takeIf { it.consistent() }
        }

        private const val HEADER = "ПОЛИМЕР · ESP32-S3"
        private val names = listOf("Всего включений", "Подача питания", "Просадка питания", "Сбой прошивки",
            "Сторожевой таймер прерываний", "Сторожевой таймер задачи", "Другой сторожевой таймер",
            "Программный сброс", "Выход из глубокого сна при холодной инициализации",
            "Неизвестная причина", "Внешний сброс", "SDIO")
        private val numberPattern = Regex("0|[1-9][0-9]{0,9}")

        // The service TXT is deliberately restricted to the complete, known
        // counter-only export. Do not accept a flash image or guess absent values.
        private fun text(bytes: ByteArray): BootCounters? {
            val lines = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").replace("\r\n", "\n")
                .removeSuffix("\n").split('\n')
            if (lines.size != names.size + 1 || lines[0] != HEADER) return null
            val values = names.mapIndexed { index, name ->
                val line = lines[index + 1]
                if (!line.startsWith("$name ")) return null
                val value = line.substring(name.length).trim(' ')
                if (value == "нет записи") null else {
                    if (!numberPattern.matches(value)) return null
                    value.toLong().takeIf { it <= 0xffff_ffffL } ?: return null
                }
            }
            val n = values.first() ?: return null
            if (values.drop(1).filterNotNull().sum() > n) return null
            val timers = values.subList(4,7).filterNotNull().takeIf { it.size == 3 }?.sum()
            return BootCounters(n, values[1] ?: return null, values[3], timers, values[2]).takeIf { it.consistent() }
        }

        fun read(input: InputStream, active: () -> Unit = {}): BootCounters? {
            val stream = input.buffered()
            val sample = ByteArray(4097)
            stream.mark(sample.size)
            var used = 0
            while (used < sample.size) {
                active()
                val count = stream.read(sample, used, sample.size - used)
                if (count < 0) break
                if (count == 0) return null
                used += count
            }
            if (used < sample.size) text(sample.copyOf(used))?.let { return it }
            stream.reset()
            return CardLog.read(stream, active).pairedCounters
        }
    }
}

internal data class BootChange(
    val before: Long,
    val after: Long,
    val power: Long,
    val crashes: Long?,
    val watchdogs: Long?,
    val brownouts: Long?,
) : java.io.Serializable {
    val total: Long get() = after - before
}
