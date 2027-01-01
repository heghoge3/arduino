package com.vabugeode.app.data

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.graphics.BitmapFactory
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * A nonempty SQLite table is insufficient evidence of an offline satellite map.
 * Require one decodable, addressable image before replacing a working local layer.
 */
internal suspend fun containsRaster(file: File): Boolean {
    val context = currentCoroutineContext()
    val sql = """SELECT tile_data FROM tiles
        WHERE zoom_level BETWEEN 0 AND 30
        AND tile_column >= 0 AND tile_column < (1 << zoom_level)
        AND tile_row >= 0 AND tile_row < (1 << zoom_level)
        AND typeof(tile_data) = 'blob' AND length(tile_data) > 0"""
    return try {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY) { }.use { db ->
            // SQLiteCursor may count the whole result on first access. Keep the usual path small.
            db.rawQuery("$sql LIMIT 1", null).use { first ->
                if (!first.moveToFirst()) return false
                if (readableImage(first.getBlob(0))) return true
            }
            // Partial downloads are common. Skip vector archives and placeholders in SQL
            // instead of invoking a native image decoder for every unsuitable row.
            val candidates = """$sql AND (substr(tile_data, 1, 2) IN (X'FFD8', X'8950')
                OR substr(tile_data, 9, 4) = X'57454250')"""
            db.rawQuery(candidates, null).use { rest ->
                while (rest.moveToNext()) {
                    context.ensureActive()
                    if (readableImage(rest.getBlob(0))) return true
                }
            }
            false
        }
    } catch (_: SQLiteException) { false }
}

private fun readableImage(bytes: ByteArray): Boolean {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    val size = maxOf(opts.outWidth, opts.outHeight)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return false
    val mime = opts.outMimeType
    if (mime != null && mime != "image/png" && mime != "image/jpeg" && mime != "image/webp") return false
    opts.inJustDecodeBounds = false
    opts.inSampleSize = Integer.highestOneBit(size / 64).coerceAtLeast(1)
    val preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return false
    preview.recycle()
    return true
}
