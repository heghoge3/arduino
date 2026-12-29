package com.vabugeode.app.store

import androidx.room.Room
import com.vabugeode.app.data.HikeGoalKey
import com.vabugeode.app.data.previousHikes
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.MarkMsg
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class PastPinSourcesTest {
    @Test fun queriesOnlyEarlierHeadersOfThisDeviceIncludingPhoneOnlySources() = runBlocking {
        val reads = mutableListOf<String>()
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDb::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }
            .setQueryCallback({ sql, _ ->
                if (sql.trimStart().startsWith("SELECT", true)) reads.add(sql)
            }, { it.run() }).build()
        try {
            val dao = db.dao()
            val active = HikeGoalKey("real", 600L)
            for ((device, hike) in listOf("real" to 600L, "real" to 800L, "virtual" to 500L,
                    "real" to 400L, "real" to 100L)) {
                dao.putHike(HikeRow(device, hike, "Имя $hike"))
                dao.putMarks(listOf(MarkRow(device, hike, 1, Codec.encode(MarkMsg(1, hike, 0, 60.0, 30.0, "Ручей")))))
            }
            dao.putHike(HikeRow("virtual", 400L, "Демо"))
            for (hike in listOf(400L, 300L, 200L)) {
                val state = HikeStateMsg(HikeStateMsg.ENDED, 0, 1L, hike, hike + 20, 2L)
                dao.putHikeState(HikeStateRow("real", hike, 1, Codec.encode(state)))
            }
            reads.clear()
            val rows = dao.pastPinSources(active.device, active.hike).first()
            assertEquals(listOf(400L, 300L, 200L, 100L), rows.map { it.hike })
            val choices = previousHikes(rows, active, { it == HikeGoalKey("real", 300L) }) { _, _ -> 12 }
            assertEquals(listOf("Имя 400", "Поход 12", "Имя 100"), choices.map { it.title })
            assertTrue(reads.any { it.contains("hike_states", true) })
            assertFalse(reads.any { it.contains("points", true) })
        } finally {
            db.close()
        }
    }
}
