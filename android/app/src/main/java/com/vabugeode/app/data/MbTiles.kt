package com.vabugeode.app.data

import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlin.math.PI
import kotlin.math.atan


/**
 * Починка описания MBTiles. Выгрузки (например, SAS.Planet) часто не пишут в metadata
 * minzoom/maxzoom/format/bounds. Без maxzoom карта при приближении просит несуществующие
 * уровни и показывает пустоту вместо растянутого последнего уровня.
 * Считаем всё по самим тайлам и дописываем — файл уже наша копия.
 */
object MbTiles {

    /** Что лежит в файле: диапазон уровней (по стандартной нумерации), число тайлов, формат */
    data class Info(val minZoom: Int, val maxZoom: Int, val tiles: Long, val format: String)

    // Only one satellite layer is installed at a time. Never keep a database open here.
    private data class Snapshot(val file: File, val bytes: Long, val modified: Long, val info: Info)
    private var cached: Snapshot? = null

    @Synchronized
    internal fun inspect(file: File): Info? {
        val bytes = file.length()
        val modified = file.lastModified()
        cached?.let {
            if (it.file == file && it.bytes == bytes && it.modified == modified) return it.info
        }
        val info = analyze(file, repair = false) ?: return null
        if (file.length() == bytes && file.lastModified() == modified) {
            cached = Snapshot(file, bytes, modified, info)
        }
        return info
    }

    /** Explicitly replace the cache even when a new file has the same size and timestamp. */
    @Synchronized
    internal fun installed(file: File, info: Info?) {
        cached = info?.let { Snapshot(file, file.length(), file.lastModified(), it) }
    }

    /** Repair only the staging copy during import. Screen visits are read-only. */
    fun fix(file: File): Info? = analyze(file, repair = true)

    private fun analyze(file: File, repair: Boolean): Info? = runCatching {
        // Свой обработчик ошибок: стандартный при «повреждённой базе» удаляет файл — а это гигабайты карты
        val flags = if (repair) SQLiteDatabase.OPEN_READWRITE else SQLiteDatabase.OPEN_READONLY
        SQLiteDatabase.openDatabase(file.path, null, flags) { }.use { db ->
            if (repair) db.execSQL("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)")
            val meta = HashMap<String, String>()
            val hasMetadata = repair || db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE name = 'metadata' COLLATE NOCASE", null
            ).use { it.moveToFirst() }
            if (hasMetadata) db.rawQuery("SELECT name, value FROM metadata", null).use { c ->
                while (c.moveToNext()) meta[c.getString(0)] = c.getString(1) ?: ""
            }
            val (minZ, maxZ, count) = db.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level), COUNT(*) FROM tiles", null).use { c ->
                c.moveToFirst()
                Triple(c.getInt(0), c.getInt(1), c.getLong(2))
            }
            if (count == 0L) return@use null
            val format = meta["format"]?.takeIf { it.isNotBlank() } ?: db.rawQuery("SELECT tile_data FROM tiles LIMIT 1", null).use { c ->
                c.moveToFirst()
                sniff(c.getBlob(0))
            }
            if (!repair) return@use Info(minZ, maxZ, count, format)
            fun put(name: String, value: String) {
                db.execSQL("DELETE FROM metadata WHERE name = ?", arrayOf(name))
                db.execSQL("INSERT INTO metadata (name, value) VALUES (?, ?)", arrayOf(name, value))
            }
            // Диапазон уровней всегда по факту: в описании бывает «до 24», а тайлов столько нет
            put("minzoom", minZ.toString())
            put("maxzoom", maxZ.toString())
            put("format", format)
            if (meta["name"].isNullOrBlank()) put("name", "Спутник")
            if (meta["type"].isNullOrBlank()) put("type", "baselayer")
            if (meta["bounds"].isNullOrBlank()) {
                // Рамка по тайлам самого подробного уровня; строки в MBTiles снизу вверх (TMS)
                db.rawQuery(
                    "SELECT MIN(tile_column), MAX(tile_column), MIN(tile_row), MAX(tile_row) FROM tiles WHERE zoom_level = ?",
                    arrayOf(maxZ.toString()),
                ).use { c ->
                    c.moveToFirst()
                    val n = 1 shl maxZ
                    val west = c.getInt(0) * 360.0 / n - 180
                    val east = (c.getInt(1) + 1) * 360.0 / n - 180
                    val south = tileLat(n - 1 - c.getInt(2) + 1, n)
                    val north = tileLat(n - 1 - c.getInt(3), n)
                    put("bounds", "%.6f,%.6f,%.6f,%.6f".format(java.util.Locale.US, west, south, east, north))
                }
            }
            Info(minZ, maxZ, count, format)
        }
    }.getOrNull()

    /** Широта верхнего края тайла y (XYZ) при n тайлах по стороне */
    private fun tileLat(y: Int, n: Int): Double = Math.toDegrees(atan(kotlin.math.sinh(PI * (1 - 2.0 * y / n))))

    private fun sniff(b: ByteArray?): String = when {
        b == null || b.size < 4 -> "jpg"
        b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "png"
        b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() -> "webp"
        else -> "jpg"
    }

}
