package com.vabugeode.app.log

import android.os.Build
import android.database.Cursor
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.room.withTransaction
import com.vabugeode.app.store.StoreDb
import com.vabugeode.app.BuildConfig
import com.vabugeode.app.store.AppLogRow
import com.vabugeode.app.store.GadgetLogRow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Журналы гаджета и телефона в одном виде: для экрана и для файла «поделиться». */
object LogText {
    /** Модули прошивки по номеру (docs/protocol.md, LOG) */
    val MODULES = listOf("SYS", "PWR", "GPS", "SPOOF", "SENS", "SD", "RTC", "BLE", "UI", "CMD")

    data class Line(
        val timeMs: Long,         // 0 — время на гаджете было неизвестно
        val gadget: Boolean,
        val level: Int,
        val tag: String,
        val text: String,
        val timeOk: Boolean = true,
        val uptimeSec: Long? = null,
        val key: String,
    )

    fun levelChar(level: Int) = "EWID".getOrElse(level) { '?' }

    fun fromGadget(r: GadgetLogRow) = Line(
        r.timeMs, true, r.level, MODULES.getOrElse(r.module) { "M${r.module}" }, r.text, r.timeOk, r.uptimeSec,
        key = "g${r.device}#${r.seq}",
    )

    fun fromApp(r: AppLogRow) = Line(r.timeMs, false, r.level, r.tag, r.text, key = "a${r.id}")

    /** Обе ленты вместе, новые сверху */
    fun merge(g: List<GadgetLogRow>, a: List<AppLogRow>): List<Line> =
        (g.map(::fromGadget) + a.map(::fromApp)).sortedByDescending { it.timeMs }

    private val full = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** «2026-10-31 17:03:22 У W GPS фикс потерян»; У — устройство, Т — телефон; «?» — время устройства не проверено */
    fun format(l: Line, zone: ZoneId = ZoneId.systemDefault()): String {
        val ts = if (l.timeMs > 0) full.format(Instant.ofEpochMilli(l.timeMs).atZone(zone)) + (if (l.timeOk) "" else "?")
        else "---- +${l.uptimeSec ?: 0}с"
        return "$ts ${if (l.gadget) "У" else "Т"} ${levelChar(l.level)} ${l.tag} ${l.text}"
    }

    private val address = Regex("(?i)\\b(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\\b")
    private fun fileLine(line: Line, zone: ZoneId) = address.replace(format(line, zone), "[адрес скрыт]")

    /** Непустой параметр ленты задаёт снимок экрана. Только явный выбор полного файла передаёт null. */
    suspend fun writeFile(
        cacheDir: File, db: StoreDb, visible: List<Line>?, zone: ZoneId = ZoneId.systemDefault(),
    ): File {
        val dir = File(cacheDir, "logs")
        check(dir.isDirectory || dir.mkdirs())
        val expiry = System.currentTimeMillis() - 24 * 3_600_000L
        dir.listFiles()?.filter { it.name.startsWith("vabugeode-log-") && it.extension == "txt" &&
            it.lastModified() in 1 until expiry }?.forEach { it.delete() }
        val file = File.createTempFile("vabugeode-log-", ".txt", dir)
        try {
            file.bufferedWriter().use { out ->
                out.appendLine("Журнал ПОЛИМЕР")
                if (visible == null) {
                    out.appendLine("Приложение ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
                    out.appendLine("Выгружено ${full.format(Instant.now().atZone(zone))} ($zone)")
                } else out.appendLine("Строк в выбранной ленте — ${visible.size}")
                out.appendLine("У — устройство, Т — телефон. E ошибка, W внимание, I инфо, D отладка. «?» — время устройства не проверено.")
                out.appendLine()
                if (visible != null) {
                    for (line in visible.asReversed()) {
                        currentCoroutineContext().ensureActive()
                        out.appendLine(fileLine(line, zone))
                    }
                } else {
                    db.withTransaction {
                        db.dao().logExportCursor().use { cursor ->
                            val devices = mutableMapOf<String, Int>()
                            while (cursor.moveToNext()) {
                                currentCoroutineContext().ensureActive()
                                val line = cursor.readLine()
                                if (line.gadget) {
                                    val number = devices.getOrPut(cursor.getString(8)) { devices.size + 1 }
                                    out.append("№$number ")
                                }
                                out.appendLine(fileLine(line, zone))
                            }
                        }
                    }
                }
            }
            return file
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    // Столбцы запроса StoreDao.logExportCursor, по одной строке из окна SQLite.
    private fun Cursor.readLine(): Line {
        val gadget = getInt(1) == 1
        val tag = if (gadget) MODULES.getOrElse(getInt(3)) { "M${getInt(3)}" } else getString(3)
        return Line(getLong(0), gadget, getInt(2), tag, getString(4), getInt(5) != 0, getLong(6), "")
    }
}
