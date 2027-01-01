package com.vabugeode.app.ui.screens

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Size

// Limit the longest side even for very wide panoramas. Bound the source as in photo import.
internal fun ContentResolver.decodeJournalSample(uri: Uri): Bitmap? {
    return try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        val longest = maxOf(options.outWidth, options.outHeight)
        if (minOf(options.outWidth, options.outHeight) <= 0 ||
            options.outWidth.toLong() * options.outHeight > 200_000_000L) return null
        options.inJustDecodeBounds = false
        options.inScaled = false
        options.inSampleSize = 1
        while (longest > 768L * options.inSampleSize) options.inSampleSize *= 2
        openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}

internal data class JournalExif(val orientation: Int = 1, val coordinates: Boolean = false)

// Only keep presence of the tags, never the coordinates themselves. A provider may redact EXIF.
internal fun ContentResolver.journalExif(uri: Uri): JournalExif = try {
    openInputStream(uri)?.use { input ->
        val exif = ExifInterface(input)
        JournalExif(
            exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1),
            exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE) != null &&
                exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE) != null,
        )
    } ?: JournalExif()
} catch (_: Exception) {
    JournalExif()
} catch (_: OutOfMemoryError) {
    JournalExif()
}

// Providers can return a ready-to-display thumbnail. Never rotate one a second time.
// Imported files and providers without thumbnails need sampling and EXIF correction.
internal fun ContentResolver.journalThumbnail(
    uri: Uri, provider: Boolean, metadata: JournalExif = journalExif(uri),
): Bitmap? {
    if (provider && Build.VERSION.SDK_INT >= 29) {
        try {
            return loadThumbnail(uri, Size(768, 768), null)
        } catch (_: Exception) {
            // A stream can still be readable when there is no thumbnail.
        } catch (_: OutOfMemoryError) {
            return null
        }
    }
    val raw = decodeJournalSample(uri) ?: return null
    val transform = Matrix()
    when (metadata.orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            transform.setRotate(90f)
            transform.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            transform.setRotate(-90f)
            transform.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(-90f)
        else -> return raw
    }
    return try {
        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, transform, false)
            .also { if (it !== raw) raw.recycle() }
    } catch (_: OutOfMemoryError) {
        raw.recycle()
        null
    }
}
