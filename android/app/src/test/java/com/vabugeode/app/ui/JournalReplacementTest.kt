package com.vabugeode.app.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.vabugeode.app.ui.screens.JournalPhoto
import com.vabugeode.app.ui.screens.PhotoChange
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34, 35])
class JournalReplacementTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val resolver get() = app.contentResolver
    private val prefs get() = app.getSharedPreferences("journal-photos", 0)
    private val first = "unit-a/77"
    private val photo get() = JournalPhoto(app, "unit-a", 77)
    private val other get() = JournalPhoto(app, "unit-b", 77)
    private val replacement = Uri.parse("content://gallery/forest")
    private lateinit var file: File
    private lateinit var old: Uri
    private fun png() = ByteArrayOutputStream().use { out ->
        Bitmap.createBitmap(3, 5, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }

    @Before fun setUp() {
        val authority = app.packageName + ".files"
        val info = app.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)
        FileProvider().attachInfo(app, requireNotNull(info))
        file = File.createTempFile("forest", ".png", File(app.filesDir, "restored-photos").apply { mkdirs() })
        file.writeBytes(png())
        old = FileProvider.getUriForFile(app, authority, file)
        prefs.edit().putString(first, old.toString()).commit()
        val data = png()
        shadowOf(resolver).registerInputStreamSupplier(replacement) { data.inputStream() }
    }

    @After fun close() { file.delete() }

    @Test fun brokenOrInaccessibleDocumentCannotReplaceTheLastGoodPhoto() {
        val bad = Uri.parse("content://gallery/missing")
        for (invalid in listOf(byteArrayOf(), "not a photo".toByteArray(), png().copyOf(14))) {
            shadowOf(resolver).registerInputStreamSupplier(bad) { invalid.inputStream() }
            assertFalse(photo.replace(bad))
            assertEquals(old, photo.read())
            assertArrayEquals(png(), file.readBytes())
            assertFalse(resolver.persistedUriPermissions.any { it.uri == bad })
        }
        shadowOf(resolver).registerInputStreamSupplier(bad) { throw SecurityException() }
        assertFalse(photo.replace(bad))
        assertEquals(old, photo.read())
        assertTrue(file.exists())
    }

    @Test fun fullDiskDoesNotDropTheOriginalFileOrKeepANewGrant() {
        val failing = JournalPhoto(noSpace(), "unit-a", 77)
        assertFalse(failing.replace(replacement))
        assertEquals(old, photo.read())
        assertArrayEquals(png(), file.readBytes())
        assertFalse(resolver.persistedUriPermissions.any { it.uri == replacement })
        assertFalse(failing.replace(null))
        assertEquals(old, photo.read())
        assertTrue(file.exists())
    }

    @Test fun failedWriteLeavesAReadGrantHeldByAnotherFeatureAlone() {
        resolver.takePersistableUriPermission(replacement, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertFalse(JournalPhoto(noSpace(), "unit-a", 77).replace(replacement))
        assertEquals(old, photo.read())
        assertTrue(file.exists())
        assertTrue(resolver.persistedUriPermissions.any { it.uri == replacement && it.isReadPermission })
    }

    @Test fun sameTimeOnTwoDevicesKeepsTheSharedFileUntilTheLastLinkIsRemoved() {
        prefs.edit().putString("unit-b/77", old.toString()).commit()
        assertTrue(photo.replace(replacement))
        assertEquals(replacement, photo.read())
        assertEquals(old, other.read())
        assertTrue(file.exists())
        assertTrue(other.replace(null))
        assertFalse(file.exists())
        assertEquals(replacement, photo.read())
        assertNull(other.read())
        assertTrue(resolver.persistedUriPermissions.any { it.uri == replacement && it.isReadPermission })
        assertTrue(photo.replace(null))
        assertFalse(resolver.persistedUriPermissions.any { it.uri == replacement })
    }

    @Test fun delayedResultAfterRotationOrAnotherEditDoesNotChangeTheNewSelection() {
        assertEquals(PhotoChange.CHANGED, photo.change(old, replacement) { false })
        assertEquals(old, photo.read())
        assertTrue(file.exists())
        val newest = Uri.parse("content://gallery/river")
        prefs.edit().putString(first, newest.toString()).commit()
        assertEquals(PhotoChange.CHANGED, photo.change(old, replacement))
        assertEquals(PhotoChange.CHANGED, photo.change(old, null))
        assertEquals(newest, photo.read())
        assertFalse(resolver.persistedUriPermissions.any { it.uri == replacement })
    }

    // Android may update its in-memory map before a write to disk fails.
    private fun noSpace(): Context = object : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val real = app.getSharedPreferences(name, mode)
            return object : SharedPreferences by real {
                override fun edit(): SharedPreferences.Editor {
                    val realEdit = real.edit()
                    return object : SharedPreferences.Editor by realEdit {
                        override fun putString(key: String, value: String?) = apply { realEdit.putString(key, value) }
                        override fun remove(key: String) = apply { realEdit.remove(key) }
                        override fun commit(): Boolean { realEdit.apply(); return false }
                    }
                }
            }
        }
    }
}
