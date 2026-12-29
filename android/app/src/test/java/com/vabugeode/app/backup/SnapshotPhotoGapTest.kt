package com.vabugeode.app.backup

import android.graphics.Bitmap
import android.net.Uri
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
class SnapshotPhotoGapTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val photos get() = context.getSharedPreferences("journal-photos", 0)
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(context, StoreDb::class.java).allowMainThreadQueries().build()
    }
    private val dao get() = db.dao()
    private val file by lazy { File.createTempFile("photo", ".polymer", context.cacheDir) }
    private val snapshot by lazy { HikeSnapshot(context, db) }
    private val start = 1_798_000_000L
    private val source = "camera"
    private val local = "restored:camera"
    private val staged = mutableListOf<File>()

    // Robolectric changes the application directory between tests in the same JVM.
    // Reattach the declared provider to forget the previous test's cached file root.
    @Before fun attachProvider() {
        val info = context.packageManager.resolveContentProvider(context.packageName + ".files",
            android.content.pm.PackageManager.GET_META_DATA)
        androidx.core.content.FileProvider().attachInfo(context, requireNotNull(info))
    }

    @After fun close() {
        db.close()
        file.delete()
        staged.forEach { it.delete() }
        attachProvider()
    }

    private fun image(n: Int): File = File.createTempFile("photo", ".png", context.cacheDir).also { file ->
        staged += file
        file.outputStream().use {
            Bitmap.createBitmap(n + 2, n + 2, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private suspend fun seed(n: Int, picture: File? = null) {
        val h = start + n
        val point = PointMsg(h, null, null, 0, false, 0, null, null, 20.0, 20.0, 50.0, 1000.0,
            null, null, 3200, 3, 0, null, 0, 0.0, 0.0)
        dao.putPoints(listOf(PointRow(source, h, h, Codec.encode(point))))
        dao.putMarks(listOf(MarkRow(source, h, 1, Codec.encode(MarkMsg(1, h, 0, null, null, "Лес")))))
        val end = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, h, h + 30, 0)
        dao.putHikeState(HikeStateRow(source, h, 1, Codec.encode(end)))
        if (picture != null) photos.edit().putString("$source/$h", Uri.fromFile(picture).toString()).commit()
    }

    private fun checkPhoto(n: Int, picture: File) {
        val key = "$local/${start + n}"
        val uri = Uri.parse(requireNotNull(photos.getString(key, null)))
        assertArrayEquals(picture.readBytes(), context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun onlyPhotoMissingAfterDeviceSyncCanBeRestoredWithoutChangingDeviceRows() = runBlocking {
        val image = image(1)
        seed(1, image)
        assertEquals(0, snapshot.save(file).missingPhotos)
        photos.edit().clear().commit()
        assertEquals(1, snapshot.restore(file, false).added)
        checkPhoto(1, image)
        val h = start + 1
        assertFalse(photos.contains("$source/$h"))
        assertArrayEquals(dao.points(source, h).single().data, dao.points(local, h).single().data)
        assertArrayEquals(dao.marks(source, h).single().data, dao.marks(local, h).single().data)
        assertEquals(h, dao.latestHikeState(local)?.hike)
        assertEquals(1, snapshot.restore(file, false).existing)
        assertEquals(1, snapshot.save(file).hikes)
    }

    @Test fun imagesAtBothEndsOfTheFileStayWithTheCorrectHike() = runBlocking {
        val first = image(1)
        val third = image(3)
        seed(1, first)
        seed(2)
        seed(3, third)
        snapshot.save(file)
        photos.edit().clear().commit()
        assertEquals(HikeSnapshot.Restored(2, 1, 0), snapshot.restore(file, false))
        checkPhoto(1, first)
        checkPhoto(3, third)
        assertFalse(photos.contains("$local/${start + 2}"))
        assertTrue(dao.points(local, start + 2).isEmpty())
    }

    @Test fun existingPhotoAndExplicitDeletionAreRespected() = runBlocking {
        val image = image(1)
        seed(1, image)
        snapshot.save(file)
        assertEquals(1, snapshot.restore(file, false).existing)
        assertTrue(dao.points(local, start + 1).isEmpty())
        assertTrue(dao.confirmDeletion(local, start + 1, localOnly = true))
        photos.edit().clear().commit()
        assertEquals(1, snapshot.restore(file, false).deleted)
        assertFalse(photos.contains("$local/${start + 1}"))
        assertEquals(1, snapshot.restore(file, true).added)
        assertFalse(dao.deletedForBackup(local, start + 1))
        checkPhoto(1, image)
    }
}
