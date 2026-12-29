package com.vabugeode.app.data

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.Socket

/**
 * Тайлы спутника из MBTiles через маленький HTTP-сервер на 127.0.0.1.
 * Зачем: в выгрузках бывают дыры (на z17 скачалась только часть). Карта сама не берёт
 * снимок уровнем ниже — там, где тайла нет, получается пустота. Здесь вместо пустого тайла
 * отдаём увеличенный кусок «родителя» (до 6 уровней вверх).
 */
object SatTiles {

    private const val MAX_UP = 6

    private var server: LocalTileServer? = null
    private val clients = mutableSetOf<Client>()

    /** Each visible map owns a lease. An abandoned style load cannot reopen a closed layer. */
    internal class Client : AutoCloseable {
        private var closed = false

        fun urlTemplate(file: File): String? = synchronized(SatTiles) {
            if (closed) return@synchronized null
            clients += this
            SatTiles.urlTemplate(file)
        }

        override fun close() = synchronized(SatTiles) {
            closed = true
            if (clients.remove(this) && clients.isEmpty()) SatTiles.close()
        }
    }

    private class Layer(val file: File, val modified: Long, val bytes: Long, val id: Long, val db: SQLiteDatabase) {
        // A delayed decode must only populate the cache of its own file.
        val parents = LruCache<String, Bitmap>(24)

        fun close() {
            db.close()
            parents.evictAll()
        }
    }

    @Volatile private var current: Layer? = null
    private var generation = 0L

    /** Адрес тайлов для стиля карты; поднимает сервер при первом вызове */
    @Synchronized
    fun urlTemplate(file: File): String {
        val layer = open(file)
        val s = server?.takeUnless { it.isClosed } ?: LocalTileServer(::handle).also { server = it }
        // Метка файла в адресе: заменили файл — карта не возьмёт старые тайлы из кэша
        return "http://127.0.0.1:${s.localPort}/${layer.id}/{z}/{x}/{y}"
    }

    @Synchronized
    private fun open(file: File): Layer {
        val modified = file.lastModified()
        val bytes = file.length()
        val previous = current
        if (previous != null && previous.file == file && previous.modified == modified && previous.bytes == bytes) {
            return previous
        }
        // Open first. A failed replacement must leave the previous layer usable.
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY) { }
        val fresh = Layer(file, modified, bytes, ++generation, db)
        current = fresh
        previous?.close()
        return fresh
    }

    @Synchronized
    fun close() {
        server?.close()
        server = null
        val previous = current
        current = null
        previous?.close()
    }

    /** Тайл в схеме XYZ (как просит карта); в MBTiles строки снизу вверх */
    private fun Layer.raw(z: Int, x: Int, y: Int): ByteArray? {
        val row = (1 shl z) - 1 - y
        return runCatching {
            db.rawQuery(
                "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
                arrayOf(z.toString(), x.toString(), row.toString()),
            ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
        }.getOrNull()
    }

    /** Тайл или увеличенный кусок ближайшего предка; null — снимка нет совсем */
    fun tileOrParent(z: Int, x: Int, y: Int): ByteArray? = current?.load(z, x, y)

    private fun Layer.load(z: Int, x: Int, y: Int): ByteArray? {
        if (z !in 0..30 || x !in 0 until (1 shl z) || y !in 0 until (1 shl z)) return null
        raw(z, x, y)?.let { return it }
        for (up in 1..MAX_UP) {
            val pz = z - up
            if (pz < 0) break
            val px = x shr up
            val py = y shr up
            val key = "$pz/$px/$py"
            val src = parents.get(key) ?: raw(pz, px, py)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.also { parents.put(key, it) }
                ?: continue
            val part = src.width shr up
            if (part < 1) return null
            val ox = (x - (px shl up)) * part
            val oy = (y - (py shl up)) * part
            val crop = Bitmap.createBitmap(src, ox, oy, part, part)
            val scaled = Bitmap.createScaledBitmap(crop, src.width, src.height, true)
            return ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                out.toByteArray()
            }
        }
        return null
    }

    private fun handle(sock: Socket) = sock.use { s ->
        runCatching {
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.US_ASCII))
            val request = reader.readLine() ?: return@use
            while (true) { val h = reader.readLine(); if (h.isNullOrEmpty()) break }
            // GET /<метка>/<z>/<x>/<y> HTTP/1.1
            val parts = request.split(" ").getOrNull(1)?.trim('/')?.split("/")
            val z = parts?.getOrNull(1)?.toIntOrNull()
            val x = parts?.getOrNull(2)?.toIntOrNull()
            val y = parts?.getOrNull(3)?.substringBefore('.')?.toIntOrNull()
            val layer = current?.takeIf { it.id == parts?.firstOrNull()?.toLongOrNull() }
            val body = if (layer != null && z != null && x != null && y != null) {
                layer.load(z, x, y)?.takeIf { current === layer }
            } else null
            val out = s.getOutputStream()
            if (body == null) {
                out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray())
            } else {
                val type = if (body.size > 1 && body[0] == 0x89.toByte()) "image/png" else "image/jpeg"
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
                        "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(),
                )
                out.write(body)
            }
            out.flush()
        }
    }
}
