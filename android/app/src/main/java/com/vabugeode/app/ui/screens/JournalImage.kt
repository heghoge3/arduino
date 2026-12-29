package com.vabugeode.app.ui.screens

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri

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
