package com.vabugeode.app.data

import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal data class PictureMoment(val date: LocalDate, val time: String, val instant: Long?)

private val recordedAt = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private val clockTextExif = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
private val exifZone = Regex("""[+-][0-9]{2}:[0-9]{2}""")

/** Never substitute an image edit, import or filesystem modification timestamp. */
internal fun pictureMoment(original: String?, offset: String?, zone: ZoneId): PictureMoment? {
    if (original == null) return null
    return try {
        val cameraTime = LocalDateTime.parse(original.trim(), recordedAt)
        if (cameraTime.year !in 1970..9999) return null
        val hint = offset?.trim()
        val instant = when {
            hint.isNullOrEmpty() || hint == "-00:00" -> null
            !exifZone.matches(hint) -> return null
            else -> cameraTime.toInstant(ZoneOffset.of(hint))
        }
        val display = instant?.atZone(zone)?.toLocalDateTime() ?: cameraTime
        PictureMoment(display.toLocalDate(), clockTextExif.format(display), instant?.toEpochMilli())
    } catch (_: DateTimeException) {
        null
    }
}
