package com.vabugeode.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal enum class ClockProblem { INPUT, SKIPPED, OUTSIDE }
internal data class ReplayTimes(val choices: List<Long> = emptyList(), val problem: ClockProblem? = null)

private val clockText = Regex("""(?:([0-9]{1,2})[:.]([0-9]{2})(?::([0-9]{2}))?|([0-9]{3,6}))""")

/** The display uses the phone zone. A repeated local hour can match two instants. */
internal fun replayTimes(
    date: LocalDate, input: String, start: Long, end: Long, zone: ZoneId,
): ReplayTimes {
    val invalid = ReplayTimes(problem = ClockProblem.INPUT)
    val fields = clockText.matchEntire(input.trim())?.groupValues ?: return invalid
    val digits = fields[4]
    val seconds = if (digits.isEmpty()) fields[3].isNotEmpty() else digits.length > 4
    val tail = if (seconds) 4 else 2
    val hour = if (digits.isEmpty()) fields[1].toInt() else digits.dropLast(tail).toInt()
    val minute = if (digits.isEmpty()) fields[2].toInt() else digits.takeLast(tail).take(2).toInt()
    val second = when {
        !seconds -> 0
        digits.isEmpty() -> fields[3].toInt()
        else -> digits.takeLast(2).toInt()
    }
    if (hour > 23 || minute > 59 || second > 59) return invalid
    val local = date.atTime(LocalTime.of(hour, minute, second))
    val offsets = zone.rules.getValidOffsets(local)
    if (offsets.isEmpty()) return ReplayTimes(problem = ClockProblem.SKIPPED)
    val earliest = Instant.ofEpochMilli(start)
    val latest = Instant.ofEpochMilli(end)
    val matches = offsets.mapNotNull { offset ->
        val requested = local.toInstant(offset)
        val until = requested.plusSeconds(if (seconds) 1 else 60)
        val actual = maxOf(earliest, requested)
        // The hike can start part-way through the requested minute.
        if (actual < until && actual <= latest) actual.toEpochMilli() else null
    }.distinct().sorted()
    return if (matches.isEmpty()) ReplayTimes(problem = ClockProblem.OUTSIDE) else ReplayTimes(matches)
}
