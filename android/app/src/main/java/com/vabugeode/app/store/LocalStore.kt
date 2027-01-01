package com.vabugeode.app.store

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Локальная база телефона. Храним сырые пакеты протокола (POINT, MARK, STATUS, INFO) —
 * разбираются тем же кодеком, что и по радио, и формат не надо дублировать.
 * device — MAC гаджета или «virtual»; hike — hike_start похода (Unix-с).
 */
@Entity(tableName = "points", primaryKeys = ["device", "hike", "ts"])
class PointRow(val device: String, val hike: Long, val ts: Long, val data: ByteArray)

@Entity(tableName = "marks", primaryKeys = ["device", "hike", "id"])
class MarkRow(val device: String, val hike: Long, val id: Int, val data: ByteArray)

/** Своё название похода («Урбекс Кронштадт»). Без строки используется порядковое название. */
@Entity(tableName = "hikes", primaryKeys = ["device", "hike"])
class HikeRow(val device: String, val hike: Long, val name: String)

@Entity(tableName = "hike_states", primaryKeys = ["device", "hike"])
class HikeStateRow(val device: String, val hike: Long, val revision: Long, val data: ByteArray)

@Entity(tableName = "hike_pending", primaryKeys = ["device"])
class HikePendingRow(val device: String, val data: ByteArray)

/** Последняя точка из полностью полученной и сохранённой выгрузки трека. */
@Entity(tableName = "track_sync", primaryKeys = ["device", "hike"])
data class TrackSyncRow(val device: String, val hike: Long, val throughUtc: Long)

/** Новая ревизия на партию изменений, в том числе при замене точки в ту же секунду. */
@Entity(tableName = "hike_content", indices = [androidx.room.Index(value = ["device", "hike"], unique = true)])
data class HikeContent(
    val device: String,
    val hike: Long,
    @androidx.room.PrimaryKey(autoGenerate = true) val revision: Long = 0,
)

@Entity(tableName = "log_sync", primaryKeys = ["device"])
data class LogSyncRow(val device: String, val throughSeq: Long)

/** Строка журнала гаджета (пакет LOG как есть, разобранные поля — для фильтров) */
@Entity(tableName = "gadget_log", primaryKeys = ["device", "seq"],
    indices = [androidx.room.Index(value = ["timeMs", "seq"])])
class GadgetLogRow(
    val device: String,
    val seq: Long,
    val timeMs: Long,      // 0 — время неизвестно
    val uptimeSec: Long,
    val level: Int,
    val timeOk: Boolean,
    val module: Int,
    val text: String,
)

data class LogProblems(val errors: Int, val warnings: Int)

/** Строка журнала приложения: подключения, обрывы, ошибки Bluetooth, работа в фоне */
@Entity(tableName = "app_log")
class AppLogRow(
    @androidx.room.PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timeMs: Long,
    val level: Int,
    val tag: String,
    val text: String,
)

data class PastPinSource(val hike: Long, val name: String?, val state: ByteArray?, val revision: Long, val recorded: Boolean)

/** Поход в базе: сколько точек и за какое время (ts — Unix-с) */
data class HikeKey(val device: String, val hike: Long, val n: Int, val first: Long, val last: Long, val remoteDeleted: Boolean = false, val revision: Long = 0)

/** Только явно выбранные пользователем походы участвуют в достижениях. */
@Entity(tableName = "achievement_selections", primaryKeys = ["device", "hike"])
data class AchievementSelection(val device: String, val hike: Long, val enabled: Boolean)

@Entity(tableName = "achievement_unlocks", primaryKeys = ["id"])
data class AchievementUnlock(val id: String, val unlockedMs: Long, val seenMs: Long = 0)

data class AchievementKey(val device: String, val hike: Long, val n: Int, val last: Long, val marks: Int, val lastMark: Int, val revision: Long = 0)

/** Последнее известное состояние гаджета + где его последний раз слышали */
@Entity(tableName = "gadgets", primaryKeys = ["device"])
class GadgetRow(
    val device: String,
    val hike: Long?,
    val status: ByteArray?,
    val sats: ByteArray?,
    val info: ByteArray?,
    val lastSeenMs: Long,
    // Последний маячок и позиция телефона в этот момент («где гаджет»)
    val beacon: ByteArray? = null,
    val beaconMs: Long = 0,
    val phoneLat: Double? = null,
    val phoneLon: Double? = null,
    val phoneAcc: Int? = null,
)

@Entity(tableName = "archive_sync", primaryKeys = ["device", "hike"])
data class ArchiveRow(
    val device: String,
    val hike: Long,
    val revision: Long,
    val ended: Long,
    val points: Int,
    val marks: Int,
    val received: Int,
    val complete: Boolean,
    val acknowledged: Boolean,
)

@Entity(tableName = "archive_stage", primaryKeys = ["device", "hike", "seq"])
data class ArchiveRecord(
    val device: String,
    val hike: Long,
    val seq: Int,
    val kind: Int,
    val recordKey: Long,
    val anchor: Boolean,
    val data: ByteArray,
)

@Entity(tableName = "archive_deletes", primaryKeys = ["device", "hike"])
data class DeletionRow(
    val device: String,
    val hike: Long,
    val sending: Boolean,
    val deleted: Boolean,
)

@Dao
interface StoreDao {
    @Query("SELECT * FROM archive_deletes WHERE deleted=0")
    fun pendingDeletions(): kotlinx.coroutines.flow.Flow<List<DeletionRow>>

    @Query("SELECT * FROM archive_deletes WHERE device=:device AND hike=:hike")
    suspend fun deletion(device: String, hike: Long): DeletionRow?

    @Query("SELECT EXISTS(SELECT 1 FROM archive_deletes WHERE device=:device AND hike=:hike)")
    suspend fun deletedForBackup(device: String, hike: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun queueDeletion(row: DeletionRow)

    @Query("DELETE FROM archive_deletes WHERE device=:device AND hike=:hike AND sending=0 AND deleted=0")
    suspend fun cancelDeletion(device: String, hike: Long)

    @Query("UPDATE archive_deletes SET sending=1 WHERE device=:device AND hike=:hike AND deleted=0 AND NOT EXISTS (SELECT 1 FROM achievement_selections WHERE device=:device AND hike=:hike AND enabled=1)")
    suspend fun claimDeletion(device: String, hike: Long): Int

    @Query("UPDATE archive_deletes SET sending=0 WHERE device=:device AND hike=:hike AND sending=1 AND deleted=0")
    suspend fun releaseUnsentDeletion(device: String, hike: Long)

    @Query("DELETE FROM archive_deletes WHERE device=:device AND hike=:hike AND device LIKE 'restored:%' AND deleted=1")
    suspend fun clearRestoredDeletion(device: String, hike: Long)

    @Query("SELECT COUNT(*) FROM archive_deletes WHERE device=:device AND deleted=0")
    suspend fun pendingDeletionCount(device: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveDeletion(row: DeletionRow)

    @Query("DELETE FROM achievement_selections WHERE device=:device AND hike=:hike")
    suspend fun removeSelection(device: String, hike: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM hikes WHERE device=:device AND hike=:hike AND name!='')")
    suspend fun hasHikeName(device: String, hike: Long): Boolean

    // A remote tombstone stops reimport. It cannot revoke a local selection or discard a local journal.
    // Return true only when the caller should also release the note and photo.
    @Transaction
    suspend fun confirmDeletion(
        device: String, hike: Long, hasJournal: Boolean = false, localOnly: Boolean = false,
    ): Boolean {
        val selected = isAchievementHike(device, hike)
        if (localOnly && selected) return false
        val requestedHere = localOnly || device.startsWith("restored:") || deletion(device, hike)?.deleted == false
        saveDeletion(DeletionRow(device, hike, sending=false, deleted=true))
        if (selected) return false
        if (!requestedHere && (hasJournal || hasHikeName(device, hike))) return false
        deleteHike(device, hike)
        return true
    }

    // Only immutable receipts without any pending or confirmed deletion can be skipped.
    @Query("""SELECT a.* FROM archive_sync a WHERE a.device=:device AND a.hike IN (:hikes)
        AND a.complete=1 AND a.acknowledged=1 AND a.received=a.points+a.marks
        AND NOT EXISTS (SELECT 1 FROM archive_deletes d WHERE d.device=a.device AND d.hike=a.hike)""")
    suspend fun settledArchives(device: String, hikes: List<Long>): List<ArchiveRow>

    @Query("SELECT * FROM archive_sync WHERE device=:device AND hike=:hike")
    suspend fun archive(device: String, hike: Long): ArchiveRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveArchive(row: ArchiveRow)

    @Insert
    suspend fun stageRecords(rows: List<ArchiveRecord>)

    @Query("DELETE FROM archive_stage WHERE device=:device AND hike=:hike")
    suspend fun clearStage(device: String, hike: Long)

    @Query("DELETE FROM archive_sync WHERE device=:device AND hike=:hike")
    suspend fun clearArchive(device: String, hike: Long)

    // A reply may be delayed while the owner cancels, deletes or imports another
    // revision. Never advance or recreate a cursor that this page no longer owns.
    @Query("""UPDATE archive_sync SET received=:next
        WHERE device=:device AND hike=:hike AND revision=:revision AND ended=:ended
        AND points=:points AND marks=:marks AND received=:expected AND complete=0 AND acknowledged=0
        AND NOT EXISTS (SELECT 1 FROM archive_deletes d WHERE d.device=:device AND d.hike=:hike)""")
    suspend fun advancePage(device: String, hike: Long, revision: Long, ended: Long,
        points: Int, marks: Int, expected: Int, next: Int): Int

    @Transaction
    suspend fun savePage(row: ArchiveRow, records: List<ArchiveRecord>, initial: ArchiveRow?) {
        val expected = row.received - records.size
        if (expected == 0) {
            check(initial?.complete != true && archive(row.device, row.hike) == initial)
            check(!deletedForBackup(row.device, row.hike))
            clearStage(row.device, row.hike)
            saveArchive(row)
        } else {
            check(advancePage(row.device, row.hike, row.revision, row.ended,
                row.points, row.marks, expected, row.received) == 1)
        }
        if (records.isNotEmpty()) stageRecords(records)
    }

    @Query("""UPDATE archive_sync SET acknowledged=1
        WHERE device=:device AND hike=:hike AND revision=:revision AND ended=:ended
        AND points=:points AND marks=:marks AND received=points+marks AND complete=1
        AND NOT EXISTS (SELECT 1 FROM archive_deletes d WHERE d.device=:device AND d.hike=:hike)""")
    suspend fun acknowledgeArchive(device: String, hike: Long, revision: Long, ended: Long,
        points: Int, marks: Int): Int

    // Exclude the losing ordinary sample before comparing bytes, even if the
    // winning manual anchor already exists. The archive has already passed
    // duplicate checks for (recordKey,anchor) and for mark IDs.
    @Query("""INSERT OR REPLACE INTO points(device,hike,ts,data)
        SELECT s.device,s.hike,s.recordKey,s.data FROM archive_stage s
        WHERE s.device=:device AND s.hike=:hike AND s.kind=0
        AND (s.anchor=1 OR s.recordKey NOT IN (SELECT recordKey FROM archive_stage
            WHERE device=:device AND hike=:hike AND kind=0 AND anchor=1))
        AND NOT EXISTS (SELECT 1 FROM points p WHERE p.device=s.device AND p.hike=s.hike
            AND p.ts=s.recordKey AND p.data=s.data)""")
    suspend fun publishPoints(device: String, hike: Long): Long

    @Query("""INSERT OR REPLACE INTO marks(device,hike,id,data)
        SELECT s.device,s.hike,s.recordKey,s.data FROM archive_stage s
        WHERE s.device=:device AND s.hike=:hike AND s.kind=1
        AND NOT EXISTS (SELECT 1 FROM marks m WHERE m.device=s.device AND m.hike=s.hike
            AND m.id=s.recordKey AND m.data=s.data)""")
    suspend fun publishMarks(device: String, hike: Long): Long

    @Query("SELECT COUNT(*) FROM archive_stage WHERE device=:device AND hike=:hike")
    suspend fun stagedCount(device: String, hike: Long): Int

    // Keyset paging keeps the working set bounded, including malformed oversized blobs.
    @Query("""SELECT device,hike,seq,kind,recordKey,anchor,
        CASE WHEN length(data)<=512 THEN data ELSE X'' END AS data FROM archive_stage
        WHERE device=:device AND hike=:hike AND seq>=:first ORDER BY seq LIMIT :pageSize""")
    suspend fun stagedPackets(device: String, hike: Long, first: Int, pageSize: Int): List<ArchiveRecord>

    @Query("SELECT COUNT(DISTINCT recordKey) FROM archive_stage WHERE device=:device AND hike=:hike AND kind=1")
    suspend fun stagedMarks(device: String, hike: Long): Int

    // A manual anchor may supersede one sample in its second. Two ordinary samples
    // with the same key would silently collapse in the destination table.
    @Query("SELECT EXISTS(SELECT 1 FROM archive_stage WHERE device=:device AND hike=:hike AND kind=0 GROUP BY recordKey,anchor HAVING COUNT(*)>1)")
    suspend fun hasDuplicateSamples(device: String, hike: Long): Boolean

    @Transaction
    suspend fun publishArchive(row: ArchiveRow, state: HikeStateRow): Boolean {
        check(archive(row.device, row.hike) == row && !deletedForBackup(row.device, row.hike))
        check(row.received == row.points + row.marks && stagedCount(row.device, row.hike) == row.received)
        if (stagedMarks(row.device, row.hike) != row.marks || hasDuplicateSamples(row.device, row.hike)) {
            // Discard only the invalid staging area. A later sync must fetch fresh pages.
            clearStage(row.device, row.hike)
            clearArchive(row.device, row.hike)
            return false
        }
        // SQLiteStatement.executeInsert returns -1 when no row was inserted.
        val point = publishPoints(row.device, row.hike)
        val mark = publishMarks(row.device, row.hike)
        if (point != -1L || mark != -1L) touchHikes(listOf(HikeContent(row.device, row.hike)))
        putHikeState(state)
        saveArchive(row.copy(complete=true))
        clearStage(row.device, row.hike)
        return true
    }

    @Query("INSERT OR IGNORE INTO achievement_selections(device,hike,enabled) SELECT :device,:hike,1 WHERE :device != 'virtual' AND EXISTS(SELECT 1 FROM points WHERE device=:device AND hike=:hike)")
    suspend fun includeAchievementHike(device: String, hike: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM achievement_selections WHERE device=:device AND hike=:hike AND enabled=1)")
    suspend fun isAchievementHike(device: String, hike: Long): Boolean

    @Query("SELECT * FROM achievement_selections WHERE enabled = 1")
    fun achievementSelections(): kotlinx.coroutines.flow.Flow<List<AchievementSelection>>

    @Query("SELECT p.device, p.hike, COUNT(*) AS n, MAX(p.ts) AS last, (SELECT COUNT(*) FROM marks m WHERE m.device=p.device AND m.hike=p.hike) AS marks, COALESCE((SELECT MAX(m.id) FROM marks m WHERE m.device=p.device AND m.hike=p.hike),0) AS lastMark, COALESCE((SELECT revision FROM hike_content c WHERE c.device=p.device AND c.hike=p.hike),0) AS revision FROM points p INNER JOIN achievement_selections s ON p.device=s.device AND p.hike=s.hike WHERE s.enabled=1 AND p.device != 'virtual' GROUP BY p.device,p.hike ORDER BY p.hike")
    fun achievementKeys(): kotlinx.coroutines.flow.Flow<List<AchievementKey>>

    @Query("SELECT * FROM achievement_unlocks")
    suspend fun achievementUnlocks(): List<AchievementUnlock>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAchievementUnlocks(rows: List<AchievementUnlock>)

    @Query("UPDATE achievement_unlocks SET seenMs=:now WHERE id=:id")
    suspend fun seeAchievement(id: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun touchHikes(rows: List<HikeContent>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replacePoints(rows: List<PointRow>)

    @Query("SELECT * FROM points WHERE device=:device AND hike=:hike AND ts IN (:times)")
    suspend fun pointBatch(device: String, hike: Long, times: List<Long>): List<PointRow>

    @Query("""INSERT OR IGNORE INTO points(device,hike,ts,data)
        SELECT :device,:hike,:ts,:data WHERE NOT EXISTS (SELECT 1 FROM archive_deletes d
            WHERE d.device=:device AND d.hike=:hike AND d.deleted=1)""")
    suspend fun insertNewPoint(device: String, hike: Long, ts: Long, data: ByteArray): Long

    @Transaction
    suspend fun putPoints(rows: List<PointRow>) {
        // One new live sample needs no separate lookups. A conflict falls through
        // to the normal path, preserving its replacement and deletion rules.
        if (rows.size == 1) {
            val row = rows.first()
            if (insertNewPoint(row.device, row.hike, row.ts, row.data) != -1L) {
                touchHikes(listOf(HikeContent(row.device, row.hike)))
                return
            }
        }
        saveChanges(rows, { HikeContent(it.device, it.hike) }, PointRow::ts, PointRow::data,
            ::pointBatch, ::replacePoints) { old, new -> old.isAnchor() && !new.isAnchor() }
    }

    @Query("SELECT throughUtc FROM track_sync WHERE device=:device AND hike=:hike")
    suspend fun trackSyncThrough(device: String, hike: Long): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTrackSync(row: TrackSyncRow)

    @Transaction
    suspend fun saveTrackSync(points: List<PointRow>, checkpoint: TrackSyncRow) {
        if (points.isNotEmpty()) putPoints(points)
        if (deletion(checkpoint.device, checkpoint.hike)?.deleted != true &&
            trackSyncThrough(checkpoint.device, checkpoint.hike) != checkpoint.throughUtc) {
            putTrackSync(checkpoint)
        }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceMarks(rows: List<MarkRow>)

    @Query("SELECT * FROM marks WHERE device=:device AND hike=:hike AND id IN (:ids)")
    suspend fun markBatch(device: String, hike: Long, ids: List<Int>): List<MarkRow>

    @Query("""INSERT OR IGNORE INTO marks(device,hike,id,data)
        SELECT :device,:hike,:id,:data WHERE NOT EXISTS (SELECT 1 FROM archive_deletes d
            WHERE d.device=:device AND d.hike=:hike AND d.deleted=1)""")
    suspend fun insertNewMark(device: String, hike: Long, id: Int, data: ByteArray): Long

    @Transaction
    suspend fun putMarks(rows: List<MarkRow>) {
        // One new live sample needs no separate lookups. A conflict falls through
        // to the normal path, preserving its replacement and deletion rules.
        if (rows.size == 1) {
            val row = rows.first()
            if (insertNewMark(row.device, row.hike, row.id, row.data) != -1L) {
                touchHikes(listOf(HikeContent(row.device, row.hike)))
                return
            }
        }
        saveChanges(rows, { HikeContent(it.device, it.hike) }, MarkRow::id, MarkRow::data,
            ::markBatch, ::replaceMarks)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putGadget(row: GadgetRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putHike(row: HikeRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putHikeState(row: HikeStateRow)
    @Query("SELECT * FROM hike_states WHERE device=:device ORDER BY revision DESC LIMIT 1")
    suspend fun latestHikeState(device: String): HikeStateRow?
    @Query("SELECT * FROM hike_states WHERE device=:device")
    suspend fun deviceHikeStates(device: String): List<HikeStateRow>
    @Query("SELECT * FROM hike_states")
    fun hikeStates(): kotlinx.coroutines.flow.Flow<List<HikeStateRow>>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putHikePending(row: HikePendingRow)
    @Query("SELECT * FROM hike_pending WHERE device=:device")
    suspend fun hikePending(device: String): HikePendingRow?
    @Query("DELETE FROM hike_pending WHERE device=:device")
    suspend fun clearHikePending(device: String)

    /** Пары ключей берём из реестра, без группировки всех точек в памяти SQLite. */
    @Query("""SELECT k.device, k.hike,
        (SELECT COUNT(*) FROM points p WHERE p.device=k.device AND p.hike=k.hike) AS n,
        COALESCE((SELECT MIN(ts) FROM points p WHERE p.device=k.device AND p.hike=k.hike), k.hike) AS first,
        COALESCE((SELECT MAX(ts) FROM points p WHERE p.device=k.device AND p.hike=k.hike), k.hike) AS last,
        EXISTS(SELECT 1 FROM archive_deletes d WHERE d.device=k.device AND d.hike=k.hike AND d.deleted=1) AS remoteDeleted,
        COALESCE(c.revision,0) AS revision
        FROM (SELECT device,hike FROM hike_content v WHERE EXISTS
            (SELECT 1 FROM points p WHERE p.device=v.device AND p.hike=v.hike)
            UNION SELECT device,hike FROM hike_states WHERE hike>0) k
        LEFT JOIN hike_content c ON c.device=k.device AND c.hike=k.hike ORDER BY k.hike DESC""")
    fun hikeKeys(): kotlinx.coroutines.flow.Flow<List<HikeKey>>

    // Header only. Reading a saved pin must not materialize old point arrays or compute hike totals.
    @Query("""SELECT k.hike, h.name, s.data AS state, COALESCE(c.revision,0) AS revision,
        EXISTS(SELECT 1 FROM marks m WHERE m.device=:device AND m.hike=k.hike) AS recorded
        FROM (SELECT hike FROM hike_content WHERE device=:device AND hike>0 AND hike<:before
              UNION SELECT hike FROM hike_states WHERE device=:device AND hike>0 AND hike<:before) k
        LEFT JOIN hikes h ON h.device=:device AND h.hike=k.hike
        LEFT JOIN hike_states s ON s.device=:device AND s.hike=k.hike
        LEFT JOIN hike_content c ON c.device=:device AND c.hike=k.hike
        ORDER BY k.hike DESC""")
    fun pastPinSources(device: String, before: Long): kotlinx.coroutines.flow.Flow<List<PastPinSource>>

    @Query("SELECT * FROM hikes")
    fun hikeNames(): kotlinx.coroutines.flow.Flow<List<HikeRow>>

    @Query("DELETE FROM points WHERE device = :device AND hike = :hike")
    suspend fun deletePoints(device: String, hike: Long)

    @Query("DELETE FROM marks WHERE device = :device AND hike = :hike")
    suspend fun deleteMarks(device: String, hike: Long)

    @Query("DELETE FROM hike_content WHERE device=:device AND hike=:hike")
    suspend fun clearContent(device: String, hike: Long)

    @Query("DELETE FROM hikes WHERE device = :device AND hike = :hike")
    suspend fun deleteHikeName(device: String, hike: Long)

    @Query("DELETE FROM hike_states WHERE device=:device AND hike=:hike")
    suspend fun deleteHikeState(device: String, hike: Long)

    @Query("DELETE FROM track_sync WHERE device=:device AND hike=:hike")
    suspend fun deleteTrackSync(device: String, hike: Long)

    /** Удалить поход только из телефона — файл на SD гаджета остаётся копией */
    @Transaction
    suspend fun deleteHike(device: String, hike: Long) {
        if (isAchievementHike(device, hike)) return
        clearStage(device, hike)
        clearArchive(device, hike)
        deletePoints(device, hike)
        deleteMarks(device, hike)
        clearContent(device, hike)
        deleteHikeName(device, hike)
        deleteHikeState(device, hike)
        deleteTrackSync(device, hike)
    }

    // ---- Журналы ----

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGadgetLog(rows: List<GadgetLogRow>)

    @Query("SELECT COUNT(*) FROM gadget_log")
    suspend fun gadgetLogSize(): Int

    @Transaction
    suspend fun putGadgetLog(rows: List<GadgetLogRow>) {
        insertGadgetLog(rows)
        val excess = gadgetLogSize() - 50_000
        if (excess > 0) removeOldestLogs(excess)
    }

    @Query("SELECT throughSeq FROM log_sync WHERE device = :device")
    suspend fun logThrough(device: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveLogThrough(row: LogSyncRow)

    @Query("SELECT MAX(seq) FROM gadget_log WHERE device = :device")
    suspend fun maxLogSeq(device: String): Long?

    @Insert
    suspend fun putAppLog(rows: List<AppLogRow>)

    @Query("""SELECT * FROM gadget_log WHERE device=:device AND (:problems=0 OR level IN (0,1))
        ORDER BY timeMs DESC, seq DESC LIMIT :limit""")
    fun gadgetLogFlow(device: String?, problems: Boolean, limit: Int): kotlinx.coroutines.flow.Flow<List<GadgetLogRow>>

    @Query("SELECT * FROM app_log WHERE :problems=0 OR level IN (0,1) ORDER BY id DESC LIMIT :limit")
    fun appLogFlow(limit: Int, problems: Boolean = false): kotlinx.coroutines.flow.Flow<List<AppLogRow>>

    @Query("""SELECT COUNT(CASE WHEN level=0 THEN 1 END) AS errors,
                     COUNT(CASE WHEN level=1 THEN 1 END) AS warnings FROM (
        SELECT level FROM gadget_log WHERE device=:device AND timeMs>:now-86400000 AND timeMs<=:now AND timeMs>0 AND level IN (0,1)
        UNION ALL
        SELECT level FROM app_log WHERE timeMs>:now-86400000 AND timeMs<=:now AND timeMs>0 AND level IN (0,1))""")
    suspend fun logProblems(device: String?, now: Long): LogProblems

    /** Сортировка в SQLite, без загрузки обеих таблиц и готового файла в кучу Android. */
    @Query("""SELECT timeMs, 1 AS gadget, level, module AS tag, text, timeOk, uptimeSec, seq AS serial, device FROM gadget_log
        UNION ALL SELECT timeMs, 0, level, tag, text, 1, NULL, id, NULL FROM app_log
        ORDER BY timeMs, gadget, serial, device""")
    fun logExportCursor(): android.database.Cursor

    @Query("SELECT * FROM gadget_log ORDER BY timeMs, seq")
    suspend fun allGadgetLog(): List<GadgetLogRow>

    @Query("SELECT * FROM app_log ORDER BY id")
    suspend fun allAppLog(): List<AppLogRow>

    /** Держим журналы в разумных размерах: старые строки удаляем */
    @Query("DELETE FROM gadget_log WHERE rowid IN (SELECT rowid FROM gadget_log ORDER BY timeMs, seq LIMIT :count)")
    suspend fun removeOldestLogs(count: Int)

    @Query("DELETE FROM app_log WHERE id IN (SELECT id FROM app_log ORDER BY id DESC LIMIT -1 OFFSET :keep)")
    suspend fun trimAppLog(keep: Int)

    // Backups use the device record plus any samples/marks only present in the local copy.
    @Query("""SELECT COUNT(*) FROM points p WHERE p.device=:other AND p.hike=:hike
        AND NOT EXISTS (SELECT 1 FROM points q WHERE q.device=:device AND q.hike=:hike AND q.ts=p.ts)""")
    suspend fun extraPoints(device: String, other: String, hike: Long): Int

    @Query("""SELECT * FROM points WHERE device=:device AND hike=:hike AND ts>:after
        UNION ALL SELECT p.* FROM points p WHERE p.device=:other AND p.hike=:hike AND p.ts>:after
        AND NOT EXISTS (SELECT 1 FROM points q WHERE q.device=:device AND q.hike=:hike AND q.ts=p.ts)
        ORDER BY ts LIMIT :size""")
    suspend fun backupPoints(device: String, other: String?, hike: Long, after: Long, size: Int): List<PointRow>

    @Query("""SELECT COUNT(*) FROM marks m WHERE m.device=:other AND m.hike=:hike
        AND NOT EXISTS (SELECT 1 FROM marks n WHERE n.device=:device AND n.hike=:hike AND n.id=m.id)""")
    suspend fun extraMarks(device: String, other: String, hike: Long): Int

    @Query("""SELECT * FROM marks WHERE device=:device AND hike=:hike AND id>:after
        UNION ALL SELECT m.* FROM marks m WHERE m.device=:other AND m.hike=:hike AND m.id>:after
        AND NOT EXISTS (SELECT 1 FROM marks n WHERE n.device=:device AND n.hike=:hike AND n.id=m.id)
        ORDER BY id LIMIT :size""")
    suspend fun backupMarks(device: String, other: String?, hike: Long, after: Long, size: Int): List<MarkRow>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingPoints(rows: List<PointRow>)

    @Transaction
    suspend fun addMissingPoints(rows: List<PointRow>) {
        insertMissingPoints(rows)
        touchHikes(rows.mapTo(linkedSetOf()) { HikeContent(it.device, it.hike) }.toList())
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingMarks(rows: List<MarkRow>)

    @Transaction
    suspend fun addMissingMarks(rows: List<MarkRow>) {
        insertMissingMarks(rows)
        touchHikes(rows.mapTo(linkedSetOf()) { HikeContent(it.device, it.hike) }.toList())
    }

    // Import compares strictly sorted packet keys in batches small enough for SQLite.
    @Query("SELECT ts FROM points WHERE device=:device AND hike=:hike AND ts IN (:keys)")
    suspend fun existingPointKeys(device: String, hike: Long, keys: List<Long>): List<Long>

    @Query("SELECT id FROM marks WHERE device=:device AND hike=:hike AND id IN (:keys)")
    suspend fun existingMarkKeys(device: String, hike: Long, keys: List<Int>): List<Int>

    @Query("SELECT revision FROM hike_content WHERE device=:device AND hike=:hike LIMIT 1")
    suspend fun exportRevision(device: String, hike: Long): Long?

    @Query("SELECT EXISTS(SELECT 1 FROM hike_states WHERE device=:device AND hike=:hike)")
    suspend fun hasHikeState(device: String, hike: Long): Boolean

    @Query("SELECT COUNT(*) FROM marks WHERE device=:device AND hike=:hike")
    suspend fun markCount(device: String, hike: Long): Int

    @Query("SELECT * FROM points WHERE device = :device AND hike = :hike ORDER BY ts")
    suspend fun points(device: String, hike: Long): List<PointRow>

    @Query("SELECT * FROM marks WHERE device = :device AND hike = :hike ORDER BY id")
    suspend fun marks(device: String, hike: Long): List<MarkRow>

    @Query("SELECT * FROM gadgets WHERE device = :device")
    suspend fun gadget(device: String): GadgetRow?

    @Query("SELECT DISTINCT hike FROM points WHERE device = :device ORDER BY hike DESC")
    suspend fun hikes(device: String): List<Long>

    @Query("SELECT * FROM gadgets WHERE device = :device")
    fun gadgetFlow(device: String): kotlinx.coroutines.flow.Flow<GadgetRow?>

    // Состояние и маячок пишут разные части приложения (экран и фоновое наблюдение) —
    // обновляем только свои поля, чтобы не затереть чужие
    @Query("UPDATE gadgets SET hike = :hike, status = :status, sats = :sats, info = :info, lastSeenMs = :seen WHERE device = :device")
    suspend fun updateState(device: String, hike: Long?, status: ByteArray?, sats: ByteArray?, info: ByteArray?, seen: Long): Int

    @Query("UPDATE gadgets SET beacon = :beacon, beaconMs = :ms, phoneLat = :lat, phoneLon = :lon, phoneAcc = :acc WHERE device = :device AND beaconMs <= :ms")
    suspend fun updateBeacon(device: String, beacon: ByteArray, ms: Long, lat: Double?, lon: Double?, acc: Int?): Int
}

suspend fun StoreDao.saveState(device: String, hike: Long?, status: ByteArray?, sats: ByteArray?, info: ByteArray?, seen: Long) {
    if (updateState(device, hike, status, sats, info, seen) == 0) {
        // A concurrent INSERT may have created the beacon row. Never replace its fields.
        putGadget(GadgetRow(device, hike, status, sats, info, seen))
        updateState(device, hike, status, sats, info, seen)
    }
}

/** Маячок + где был телефон в этот момент («где гаджет») */
suspend fun StoreDao.saveBeacon(device: String, beacon: ByteArray, ms: Long, lat: Double?, lon: Double?, acc: Int?) {
    if (updateBeacon(device, beacon, ms, lat, lon, acc) == 0) {
        putGadget(GadgetRow(device, null, null, null, null, 0, beacon, ms, lat, lon, acc))
        updateBeacon(device, beacon, ms, lat, lon, acc)
    }
}

/** v2: таблица названий походов */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `hikes` (`device` TEXT NOT NULL, `hike` INTEGER NOT NULL, `name` TEXT NOT NULL, PRIMARY KEY(`device`, `hike`))")
    }
}

/** v3: журналы гаджета и приложения */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `gadget_log` (`device` TEXT NOT NULL, `seq` INTEGER NOT NULL, `timeMs` INTEGER NOT NULL, " +
                "`uptimeSec` INTEGER NOT NULL, `level` INTEGER NOT NULL, `timeOk` INTEGER NOT NULL, `module` INTEGER NOT NULL, " +
                "`text` TEXT NOT NULL, PRIMARY KEY(`device`, `seq`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `app_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timeMs` INTEGER NOT NULL, " +
                "`level` INTEGER NOT NULL, `tag` TEXT NOT NULL, `text` TEXT NOT NULL)",
        )
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `achievement_selections` (`device` TEXT NOT NULL, `hike` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, PRIMARY KEY(`device`, `hike`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `achievement_unlocks` (`id` TEXT NOT NULL, `unlockedMs` INTEGER NOT NULL, `seenMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `hike_states` (`device` TEXT NOT NULL, `hike` INTEGER NOT NULL, `revision` INTEGER NOT NULL, `data` BLOB NOT NULL, PRIMARY KEY(`device`, `hike`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `hike_pending` (`device` TEXT NOT NULL, `data` BLOB NOT NULL, PRIMARY KEY(`device`))")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `track_sync` (`device` TEXT NOT NULL, `hike` INTEGER NOT NULL, `throughUtc` INTEGER NOT NULL, PRIMARY KEY(`device`, `hike`))")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS archive_sync (device TEXT NOT NULL, hike INTEGER NOT NULL, revision INTEGER NOT NULL, ended INTEGER NOT NULL, points INTEGER NOT NULL, marks INTEGER NOT NULL, received INTEGER NOT NULL, complete INTEGER NOT NULL, acknowledged INTEGER NOT NULL, PRIMARY KEY(device,hike))")
        db.execSQL("CREATE TABLE IF NOT EXISTS archive_stage (device TEXT NOT NULL, hike INTEGER NOT NULL, seq INTEGER NOT NULL, kind INTEGER NOT NULL, recordKey INTEGER NOT NULL, anchor INTEGER NOT NULL, data BLOB NOT NULL, PRIMARY KEY(device,hike,seq))")
        db.execSQL("CREATE TABLE IF NOT EXISTS archive_deletes (device TEXT NOT NULL, hike INTEGER NOT NULL, sending INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(device,hike))")
    }
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE hike_content (device TEXT NOT NULL, hike INTEGER NOT NULL, revision INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX index_hike_content_device_hike ON hike_content(device,hike)")
        db.execSQL("INSERT INTO hike_content(device,hike) SELECT DISTINCT device,hike FROM points")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_gadget_log_timeMs_seq ON gadget_log(timeMs,seq)")
        db.execSQL("CREATE TABLE log_sync (device TEXT NOT NULL, throughSeq INTEGER NOT NULL, PRIMARY KEY(device))")
        // Первая строка без непосредственного продолжения, до первого пропуска или конца.
        db.execSQL("""INSERT INTO log_sync(device,throughSeq)
            SELECT g.device, MIN(g.seq) FROM gadget_log g WHERE NOT EXISTS
            (SELECT 1 FROM gadget_log n WHERE n.device=g.device AND n.seq=g.seq+1) GROUP BY g.device""")
    }
}

@Database(
    entities = [HikeContent::class, LogSyncRow::class, PointRow::class, MarkRow::class, GadgetRow::class, HikeRow::class, GadgetLogRow::class, AppLogRow::class, AchievementSelection::class, AchievementUnlock::class, HikeStateRow::class, HikePendingRow::class, TrackSyncRow::class, ArchiveRow::class, ArchiveRecord::class, DeletionRow::class],
    version = 8,
    exportSchema = false,
)
abstract class StoreDb : RoomDatabase() {
    abstract fun dao(): StoreDao

    companion object {
        @Volatile private var instance: StoreDb? = null

        /** Одна база на процесс: её пишут и экраны, и фоновое наблюдение */
        fun get(context: Context): StoreDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, StoreDb::class.java, "vabugeode.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                .build().also { instance = it }
        }
    }
}
