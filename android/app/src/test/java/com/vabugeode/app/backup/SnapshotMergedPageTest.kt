package com.vabugeode.app.backup

import androidx.room.Room
import com.vabugeode.app.protocol.*
import com.vabugeode.app.store.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class SnapshotMergedPageTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var watch = false
    private val pageSizes = mutableListOf<Int>()
    private var repeatedScans = 0
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries()
            .setQueryCallback({ sql, args ->
                val query = sql.trimStart().lowercase()
                if (watch && query.startsWith("select * from") && "union all" in query && " limit " in query) {
                    if (args[3] != null) repeatedScans++
                    pageSizes += (args.last() as Number).toInt()
                }
            }, { it.run() }).build()
    }
    private val dao get() = db.dao()
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val file by lazy { File.createTempFile("merge", ".polymer", context.cacheDir) }
    private val source = "mountain"
    private val local = "restored:mountain"
    private val h = 1_798_000_000L

    @After fun close() {
        db.close()
        file.delete()
    }

    private fun point(id: String, i: Int) = PointRow(id, h, h + i, Codec.encode(PointMsg(
        h + i, null, null, 0, false, 0, null, null, if (id == source) -2.5 else -3.2,
        -3.0, 60.0, 970.0, null, null, 3750, 61, 0, null, i.toLong(), 0.0, 0.0)))
    private fun mark(id: String, i: Int) =
        MarkRow(id, h, i, Codec.encode(MarkMsg(i, h + i, 2, null, null, if (id == source) "Скала" else "Камень")))

    @Test fun overlappingHikesReadOnlyTwoBoundedPagesPerTableAndPreferDevice() = runBlocking {
        val n = 2049
        for (id in listOf(source, local)) {
            dao.putPoints(List(n) { point(id, it) })
            dao.putMarks(List(n) { mark(id, it) })
        }
        watch = true
        assertEquals(1, snapshot.save(file).hikes)
        watch = false
        assertEquals(0, repeatedScans)
        assertEquals(2 * 2 * 5, pageSizes.size)
        assertEquals(n * 4, pageSizes.sum())
        assertTrue(pageSizes.all { it in 1..512 })
        db.clearAllTables()
        assertEquals(1, snapshot.restore(file, false).added)
        val rows = dao.points(local, h)
        val pins = dao.marks(local, h).sortedBy { it.id }
        assertEquals(n, rows.size)
        assertEquals(n, pins.size)
        rows.forEachIndexed { i, row -> assertArrayEquals(point(source, i).data, row.data) }
        pins.forEachIndexed { i, row -> assertArrayEquals(mark(source, i).data, row.data) }
    }

    @Test fun denseEarlyAndSparseLateKeysSurviveBothDirectionsOfTheMerge() = runBlocking {
        val all = (0..1536).toList()
        val dense = all.filter { it < 512 || it % 19 == 0 || it > 1430 }
        val sparse = all.filter { it !in dense || it % 5 == 0 }
        for ((a, b) in listOf(dense to sparse, sparse to dense)) {
            db.clearAllTables()
            dao.putPoints(a.map { point(source, it) } + b.map { point(local, it) })
            dao.putMarks(a.map { mark(source, it) } + b.map { mark(local, it) })
            assertEquals(1, snapshot.save(file).hikes)
            db.clearAllTables()
            assertEquals(1, snapshot.restore(file, false).added)
            val actual = dao.points(local, h)
            val pins = dao.marks(local, h).sortedBy { it.id }
            assertEquals(all.size, actual.size)
            assertEquals(all.size, pins.size)
            for (i in all) {
                val id = if (i in a) source else local
                assertArrayEquals(point(id, i).data, actual[i].data)
                assertArrayEquals(mark(id, i).data, pins[i].data)
            }
        }
    }
}
