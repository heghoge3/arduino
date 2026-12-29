package com.vabugeode.app.data

import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream

/** One immutable MBTiles layer. Entries never cross file replacement or deletion. */
internal class SatelliteTileCache {
    // Limit memory by allocation size, not tile count. 24 ordinary 256² ARGB parents fit.
    private val parents = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount.coerceAtLeast(1)
    }
    private val encoded = object : LruCache<String, ByteArray>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size.coerceAtLeast(1024)
    }
    private val holes = LruCache<String, Unit>(512)

    fun clear() {
        parents.evictAll()
        encoded.evictAll()
        holes.evictAll()
    }

    fun tile(z: Int, x: Int, y: Int, query: (Int, Int, Int) -> ByteArray?): ByteArray? {
        if (z !in 0..30 || x !in 0 until (1 shl z) || y !in 0 until (1 shl z)) return null
        val key = "$z/$x/$y"
        encoded.get(key)?.let { return it }

        fun raw(id: String, level: Int, col: Int, row: Int): ByteArray? {
            if (holes.get(id) != null) return null
            val bytes = query(level, col, row)
            if (bytes != null && bytes.isNotEmpty()) return bytes
            holes.put(id, Unit)
            return null
        }

        try {
            raw(key, z, x, y)?.let {
                encoded.put(key, it)
                return it
            }
            for (up in 1..minOf(6, z)) {
                val pz = z - up
                val px = x shr up
                val py = y shr up
                val id = "$pz/$px/$py"
                val src = parents.get(id) ?: raw(id, pz, px, py)?.let(::decodeParent)
                    ?.also { parents.put(id, it) } ?: continue
                val width = src.width shr up
                val height = src.height shr up
                if (width < 1 || height < 1) continue
                val ox = (x - (px shl up)) * width
                val oy = (y - (py shl up)) * height
                val crop = Bitmap.createBitmap(src, ox, oy, width, height)
                val scaled = Bitmap.createScaledBitmap(crop, src.width, src.height, true)
                try {
                    val out = ByteArrayOutputStream()
                    if (!scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)) continue
                    return out.toByteArray().also { encoded.put(key, it) }
                } finally {
                    if (scaled !== crop && scaled !== src) scaled.recycle()
                    if (crop !== src) crop.recycle()
                }
            }
        } catch (_: SQLiteException) {
            // A read error is not proof of a persistent hole.
        } catch (_: IllegalStateException) {
            // The layer was closed while this request was in flight.
        }
        return null
    }

    private fun decodeParent(bytes: ByteArray): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        // The style uses 256px tiles. Bound only synthesized fallback images.
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1024) opts.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}

internal fun imageContentType(bytes: ByteArray): String = when {
    bytes.size >= 12 && bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
        bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
        bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte() -> "image/webp"
    bytes.firstOrNull() == 0x89.toByte() -> "image/png"
    else -> "image/jpeg"
}
