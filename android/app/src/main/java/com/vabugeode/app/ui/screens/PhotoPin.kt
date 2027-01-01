package com.vabugeode.app.ui.screens

import android.content.ContentResolver
import android.media.ExifInterface
import android.net.Uri
import com.vabugeode.app.log.readCardInput
import java.util.Locale

// ExifInterface.getLatLong returns floats and can treat unknown directions
// as north/east. Require both references and all three unsigned rationals.
internal fun photoCoordinates(
    lat: String?, north: String?, lon: String?, east: String?,
    datum: String? = null, status: String? = null,
): Pair<Double, Double>? {
    if (status != null && !status.trim().equals("A", ignoreCase = true)) return null
    if (datum != null && datum.trim().uppercase(Locale.ROOT) !in listOf("WGS84", "WGS 84", "WGS-84")) return null
    fun fraction(text: String): Double? {
        val fields = text.trim().split('/')
        if (fields.size != 2 || fields.any { field -> field.isEmpty() || field.any { it !in '0'..'9' } }) return null
        val top = fields[0].toUIntOrNull() ?: return null
        val bottom = fields[1].toUIntOrNull()?.takeIf { it > 0u } ?: return null
        return top.toDouble() / bottom.toDouble()
    }
    fun axis(raw: String?, ref: String?, positive: String, negative: String, limit: Int): Double? {
        val parts = raw?.takeIf { it.length <= 96 }?.split(',') ?: return null
        if (parts.size != 3) return null
        val degrees = fraction(parts[0]) ?: return null
        val minutes = fraction(parts[1]) ?: return null
        val seconds = fraction(parts[2]) ?: return null
        if (minutes >= 60 || seconds >= 60 || degrees > limit ||
            degrees == limit.toDouble() && (minutes != 0.0 || seconds != 0.0)) return null
        val result = degrees + (minutes + seconds / 60) / 60
        if (result > limit) return null
        return when (ref?.trim()?.uppercase(Locale.ROOT)) {
            positive -> result
            negative -> -result
            else -> null
        }
    }
    val a = axis(lat, north, "N", "S", 90) ?: return null
    val b = axis(lon, east, "E", "W", 180) ?: return null
    // Zero after rounding to the precision of the saved mark means no position.
    if (a.goalText().toDouble() == 0.0 && b.goalText().toDouble() == 0.0) return null
    return a to b
}

// Used only after selecting "Место съёмки". No gallery scan, retained URI,
// thumbnail, fallback to live position or request for unredacted media.
internal suspend fun ContentResolver.photoPin(uri: Uri): Pair<Double, Double>? {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    return readCardInput(this, uri) { stream ->
        val exif = ExifInterface(stream)
        photoCoordinates(
            exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE),
            exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE_REF),
            exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE),
            exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF),
            exif.getAttribute(ExifInterface.TAG_GPS_MAP_DATUM),
            exif.getAttribute(ExifInterface.TAG_GPS_STATUS),
        )
    }
}
