package com.vabugeode.app.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream

/**
 * Офлайн-карты: два файла в памяти приложения.
 *  - SCHEME — схема, векторный .pmtiles (выжимка Protomaps из OpenStreetMap), стиль и шрифты в APK;
 *  - SATELLITE — спутник, растровый .pmtiles или .mbtiles (JPEG/PNG/WebP).
 * Пользователь выбирает файл в телефоне, мы копируем его к себе. Интернет не нужен.
 */
object OfflineMap {

    enum class Kind(val title: String, val fileName: String) {
        SCHEME("Схема", "region.pmtiles"),
        SATELLITE("Спутник", "satellite"),
    }

    /** Формат файла по заголовку */
    enum class Format { PMTILES_VECTOR, PMTILES_RASTER, MBTILES }

    /** Что с файлом: нет / копируем (доля 0..1) / есть (размер в байтах) */
    sealed interface State {
        data object None : State
        data class Copying(val fraction: Float) : State
        data class Ready(val bytes: Long, val format: Format, val info: String? = null, val revision: Long = 0) : State
    }

    private val imports = Kind.entries.associateWith { Mutex() }
    // A replacement may have the same size, modification time and zoom range.
    private val revisions = Kind.entries.associateWith { AtomicLong() }
    private val states = Kind.entries.associateWith { MutableStateFlow<State?>(null) }
    fun state(kind: Kind): StateFlow<State?> = states.getValue(kind)

    private fun dir(ctx: Context) = File(ctx.filesDir, "maps")
    private fun file(ctx: Context, kind: Kind) = File(dir(ctx), kind.fileName)

    fun refresh(ctx: Context) = Kind.entries.forEach { refresh(ctx, it) }

    private fun refresh(ctx: Context, kind: Kind) {
        val st = states.getValue(kind)
        if (st.value is State.Copying) return
        val revision = revisions.getValue(kind).get()
        val f = file(ctx, kind)
        val fmt = if (f.isFile && f.length() > 0) runCatching { detect(f.inputStream().use { readHead(it) }) }.getOrNull() else null
        val result = if (fmt != null) State.Ready(f.length(), fmt, describe(f, fmt), revision) else State.None
        synchronized(SatTiles) {
            if (st.value !is State.Copying && revision == revisions.getValue(kind).get()) st.value = result
        }
    }

    /** Подпись для настроек: какие уровни приближения есть в файле */
    private fun describe(f: File, fmt: Format): String? = when (fmt) {
        Format.MBTILES -> MbTiles.inspect(f)?.let { "уровни ${it.minZoom}–${it.maxZoom} | ${it.tiles} тайлов | ${it.format}" }
        else -> null
    }

    fun available(ctx: Context, kind: Kind = Kind.SCHEME): Boolean = file(ctx, kind).let { it.isFile && it.length() > 0 }

    /** Стиль схемы; null — файла нет, показываем онлайн-карту */
    fun styleJson(ctx: Context): String? {
        val f = file(ctx, Kind.SCHEME)
        if (!f.isFile) return null
        return schemeTemplate(ctx).replace("__PMTILES__", "pmtiles://file://" + f.absolutePath)
    }

    /**
     * Стиль «спутник»: только снимок. hybrid — гибрид: поверх снимка дороги, тропы,
     * границы и подписи из схемы (если она загружена).
     */
    fun satelliteStyleJson(
        ctx: Context,
        hybrid: Boolean = false,
        tileUrl: (File) -> String? = SatTiles::urlTemplate,
    ): String? {
        val f = file(ctx, Kind.SATELLITE)
        val revision = revisions.getValue(Kind.SATELLITE).get()
        if (!f.isFile) return null
        val fmt = runCatching { detect(f.inputStream().use { readHead(it) }) }.getOrNull() ?: return null
        // A full MBTiles inspection can be slow. Do it outside the publication lock.
        val info = if (fmt == Format.MBTILES) MbTiles.inspect(f) ?: return null else null
        val sat = synchronized(SatTiles) {
            if (revision != revisions.getValue(Kind.SATELLITE).get()) return null
            if (info != null) {
                JSONObject().put("type", "raster")
                    .put("tiles", JSONArray().put(tileUrl(f) ?: return null))
                    .put("minzoom", info.minZoom).put("maxzoom", info.maxZoom)
            } else JSONObject().put("type", "raster").put("url", "pmtiles://file://" + f.absolutePath)
        }.put("tileSize", 256)
        val style = JSONObject()
            .put("version", 8)
            .put("name", "vabuGEOde satellite")
            .put("glyphs", "asset://fonts/{fontstack}/{range}.pbf")
        val sources = JSONObject().put("sat", sat)
        val layers = JSONArray()
            .put(JSONObject().put("id", "background").put("type", "background").put("paint", JSONObject().put("background-color", "#060A12")))
            .put(JSONObject().put("id", "sat").put("type", "raster").put("source", "sat"))
        if (hybrid) styleJson(ctx)?.let { scheme ->
            val s = JSONObject(scheme)
            sources.put("protomaps", s.getJSONObject("sources").getJSONObject("protomaps"))
            val all = s.getJSONArray("layers")
            for (i in 0 until all.length()) {
                val l = all.getJSONObject(i)
                val id = l.optString("id")
                when {
                    l.optString("type") == "symbol" -> layers.put(l)
                    // Линии дорог и троп без «обводок» — на снимке обводка выглядит грязью
                    l.optString("type") == "line" && (id.startsWith("roads") || id.startsWith("boundaries")) && !id.contains("casing") -> {
                        val paint = l.optJSONObject("paint") ?: JSONObject().also { l.put("paint", it) }
                        paint.put("line-opacity", 0.75)
                        layers.put(l)
                    }
                }
            }
        }
        return style.put("sources", sources).put("layers", layers).toString()
    }

    private fun schemeTemplate(ctx: Context) = ctx.assets.open("map/style.json").bufferedReader().use { it.readText() }

    private fun readHead(input: java.io.InputStream): ByteArray {
        val head = ByteArray(127)
        var n = 0
        while (n < head.size) {
            val r = input.read(head, n, head.size - n)
            if (r < 0) break
            if (r == 0) throw IOException("Не удалось прочитать карту")
            n += r
        }
        return head.copyOf(n)
    }

    /** PMTiles v3: «PMTiles», версия 3, тип тайлов в байте 99 (1 — вектор). MBTiles — это SQLite */
    internal fun detect(head: ByteArray): Format? {
        if (head.size >= 100 && String(head, 0, 7, Charsets.US_ASCII) == "PMTiles" && head[7].toInt() == 3) {
            return when (head[99].toInt()) {
                1 -> Format.PMTILES_VECTOR
                2, 3, 4, 5 -> Format.PMTILES_RASTER
                else -> null
            }
        }
        if (head.size >= 16 && String(head, 0, 15, Charsets.US_ASCII) == "SQLite format 3") return Format.MBTILES
        return null
    }

    // PMTiles v3 has four (offset, length) pairs. The root directory must fit
    // in the initial 16 KiB. Check the actual file before replacing a usable map.
    internal fun validPmTiles(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { input ->
            val head = ByteArray(127)
            input.readFully(head)
            val header = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            val minZoom = head[100].toInt() and 0xff
            val maxZoom = head[101].toInt() and 0xff
            require(minZoom <= maxZoom && maxZoom <= 31)
            // PMTiles v3 assigns 4^z consecutive tile IDs to each level starting at z=0.
            val idLimit = (0..maxZoom).sumOf { 1L shl (2 * it) }
            val size = input.length()
            val sections = (0..3).map { i ->
                val start = header.getLong(8 + i * 16)
                val length = header.getLong(16 + i * 16)
                require(length >= 0 && (length == 0L || start in 127..(size - length)))
                start until start + length
            }
            val root = sections.first()
            require(!root.isEmpty() && root.last < 16384 && !sections.last().isEmpty())
            val ranges = sections.filterNot { it.isEmpty() }.sortedBy { it.first }
            require(ranges.zipWithNext().all { (a, b) -> a.last < b.first })
            input.seek(root.first)
            val bytes = ByteArray(root.count())
            input.readFully(bytes)
            // Only decode the directory for encodings we can read on Android.
            val directory = when (head[97].toInt()) {
                1 -> bytes.inputStream()
                2 -> GZIPInputStream(bytes.inputStream())
                3, 4 -> return@use true  // Brotli / Zstd. Section bounds have already been checked.
                else -> return@use false
            }
            directory.use { stream ->
                fun number(): Long {
                    var value = 0L
                    for (shift in 0..56 step 7) {
                        val b = stream.read()
                        require(b != -1)
                        value = value or ((b and 127).toLong() shl shift)
                        if (b < 128) return value
                    }
                    error("Invalid directory entry")
                }
                val count = number().also { require(it in 1..1_000_000L) }.toInt()
                if (head[97].toInt() == 1) require(count <= bytes.size / 4)
                var previous = 0L
                val ids = LongArray(count) { i ->
                    val delta = number()
                    require((i == 0 || delta > 0) && delta < idLimit - previous)
                    previous += delta
                    previous
                }
                val leaves = BooleanArray(count) { i ->
                    val run = number()
                    val next = if (i + 1 < count) ids[i + 1] else idLimit
                    require(run <= next - ids[i])
                    run == 0L
                }
                val lengths = ids // IDs are no longer needed. Reuse the directory buffer.
                repeat(count) { lengths[it] = number() }
                var end = 0L
                repeat(count) { i ->
                    val encoded = number()
                    val offset = if (encoded == 0L && i > 0) end else encoded - 1
                    val available = header.getLong(if (leaves[i]) 48 else 64)
                    require(lengths[i] > 0 && offset in 0..(available - lengths[i]))
                    end = offset + lengths[i]
                }
                stream.read() == -1
            }
        }
    }.getOrDefault(false)

    suspend fun import(ctx: Context, kind: Kind, uri: Uri): Result<Long> = withContext(Dispatchers.IO) {
        imports.getValue(kind).withLock { copyAndValidate(ctx, kind, uri) }
    }

    private suspend fun copyAndValidate(ctx: Context, kind: Kind, uri: Uri): Result<Long> {
        val st = states.getValue(kind)
        val tmp = File(dir(ctx), kind.fileName + ".tmp")
        return runCatching {
            val resolver = ctx.contentResolver
            val dst = file(ctx, kind)
            dir(ctx).mkdirs()
            st.value = State.Copying(0f)
            var imported: MbTiles.Info? = null
            val copying = currentCoroutineContext()
            val fmt = readMapDocument(resolver, uri) { input, total ->
                val head = readHead(input)
                val fmt = detect(head)
                when (kind) {
                    Kind.SCHEME -> if (fmt != Format.PMTILES_VECTOR) throw IOException("Для схемы нужен векторный файл .pmtiles")
                    Kind.SATELLITE -> if (fmt != Format.PMTILES_RASTER && fmt != Format.MBTILES) {
                        throw IOException("Для спутника нужен растровый .pmtiles или .mbtiles")
                    }
                }
                tmp.outputStream().use { out ->
                    out.write(head)
                    val buf = ByteArray(1 shl 16)
                    var done = head.size.toLong()
                    var lastShown = 0L
                    while (true) {
                        copying.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) throw IOException("Не удалось прочитать карту")
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0 && done - lastShown > (1 shl 22)) {
                            lastShown = done
                            st.value = State.Copying(done.toFloat() / total)
                        }
                    }
                    out.fd.sync()
                }
                if (total > 0 && tmp.length() != total) throw IOException("Файл карты скопирован не полностью")
                fmt
            }
            if (fmt == Format.MBTILES && !containsRaster(tmp)) {
                throw IOException("В карте нет доступных снимков. Проверьте исходный файл")
            }
            val valid = if (fmt == Format.MBTILES) {
                imported = MbTiles.fix(tmp)
                imported != null
            } else validPmTiles(tmp)
            if (!valid) throw IOException("Карта повреждена или пуста. Проверьте исходный файл")
            currentCoroutineContext().ensureActive()
            publishCopy(kind, tmp, dst, imported)
            dst.length()
        }.also {
            tmp.delete()
            st.value = null
            refresh(ctx, kind)
        }
    }

    /** The file and the readers change together. Failed rename leaves the running layer intact. */
    internal fun publishCopy(kind: Kind, tmp: File, dst: File, imported: MbTiles.Info?) {
        synchronized(SatTiles) {
            if (!tmp.renameTo(dst)) throw IOException("Не удалось сохранить карту")
            revisions.getValue(kind).incrementAndGet()
            if (kind == Kind.SATELLITE) {
                SatTiles.close()
                MbTiles.installed(dst, imported)
            }
        }
    }

    fun delete(ctx: Context, kind: Kind) {
        val target = file(ctx, kind)
        synchronized(SatTiles) {
            if (target.delete()) {
                revisions.getValue(kind).incrementAndGet()
                if (kind == Kind.SATELLITE) {
                    SatTiles.close()
                    MbTiles.installed(target, null)
                }
            }
        }
        refresh(ctx, kind)
    }
}
