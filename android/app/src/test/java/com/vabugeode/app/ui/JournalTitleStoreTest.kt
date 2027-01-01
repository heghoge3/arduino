package com.vabugeode.app.ui

import androidx.room.withTransaction
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.store.HikeRow
import com.vabugeode.app.store.HikeStateRow
import com.vabugeode.app.store.PointRow
import com.vabugeode.app.store.StoreDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JournalTitleStoreTest {
    @Test fun writeFailureRetryConflictAndDeletionOnlyAffectTheIntendedHike() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("backups", 0).edit().putBoolean("enabled", false).commit()
        val vm = AppViewModel(app)
        val db = StoreDb.get(app)
        val dao = db.dao()
        val a = HikeSummary("unit-a", 77, "Озеро", 77000, 97000, 0.1, 7.0, 9.0, 0, 0, 3)
        val b = a.copy(device = "unit-b", name = "Лес")
        runBlocking(Dispatchers.IO) {
            db.withTransaction {
                dao.putPoints(listOf(PointRow(a.device, a.hike, a.hike, byteArrayOf(1))))
                dao.putHikeState(HikeStateRow(b.device, b.hike, 1, byteArrayOf(2)))
                for (h in listOf(a, b)) dao.putHike(HikeRow(h.device, h.hike, h.name!!))
            }
            suspend fun titles() = dao.hikeNames().first().filter { it.hike == 77L }.associate { it.device to it.name }
            val sql = db.openHelper.writableDatabase
            suspend fun failed(operation: String, h: HikeSummary, text: String) {
                val previous = titles()
                sql.execSQL("CREATE TRIGGER blocked BEFORE $operation ON hikes BEGIN SELECT RAISE(FAIL,'disk'); END")
                try {
                    assertFalse(vm.renameHike(h, text))
                    assertEquals(previous, titles())
                } finally {
                    sql.execSQL("DROP TRIGGER blocked")
                }
            }
            failed("INSERT", a, "Тропа")
            failed("DELETE", a, "   ")
            assertFalse(vm.renameHike(a, "x".repeat(com.vabugeode.app.backup.MAX_HIKE_TITLE + 1)))
            assertTrue(vm.renameHike(a, " Тропа "))
            assertTrue(vm.renameHike(a, "Тропа"))
            assertFalse(vm.renameHike(a, "Устаревший редактор"))
            assertEquals(mapOf(a.device to "Тропа", b.device to "Лес"), titles())
            assertTrue(vm.renameHike(b, "   "))
            assertEquals(mapOf(a.device to "Тропа"), titles())
            dao.deleteHike(a.device, a.hike)
            assertFalse(vm.renameHike(a.copy(name = "Тропа"), "Поздний ответ"))
            assertEquals(emptyMap<String, String>(), titles())
        }
    }
}
