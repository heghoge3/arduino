package com.vabugeode.app.backup

import android.content.Context
import android.net.Uri
import com.vabugeode.app.store.StoreDb
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** All writes and imports are serialized, including automatic snapshots during BLE catch-up. */
object HikeBackups {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = Channel<Context>(Channel.CONFLATED)
    private val lock = Mutex()
    internal val message = MutableStateFlow("")
    internal val busy = MutableStateFlow(false)
    internal val copies = MutableStateFlow<List<File>>(emptyList())

    init {
        worker.launch {
            for (context in pending) {
                delay(2000)
                pending.tryReceive()
                if (enabled(context)) runTask(context) { snapshot ->
                    val dir = folder(context)
                    val temp = File.createTempFile("snapshot", ".tmp", dir)
                    try {
                        val saved = snapshot.save(temp)
                        if (saved.hikes == 0) return@runTask "Нет походов для копирования."
                        if (!rotate(temp)) return@runTask saved.summary("Копия актуальна")
                        saved.summary("Автокопия")
                    } finally { temp.delete() }
                }
            }
        }
    }

    fun schedule(context: Context) {
        pending.trySend(context.applicationContext)
    }

    private fun folder(context: Context) = File(context.noBackupFilesDir, "hike-backups").apply { mkdirs() }
    private fun list(dir: File) = dir.listFiles().orEmpty().filter {
        it.extension == "polymer" && it.nameWithoutExtension.toLongOrNull() != null
    }.sortedByDescending { it.nameWithoutExtension.toLong() }

    /** Publish only after a successful write and verification. Keep the last three distinct files. */
    internal fun rotate(temp: File): Boolean {
        val dir = requireNotNull(temp.parentFile)
        val previous = list(dir).firstOrNull()
        if (previous != null && BackupFile.sameContents(temp, previous)) return false
        val stamp = maxOf(System.currentTimeMillis(), (previous?.nameWithoutExtension?.toLong() ?: 0L) + 1)
        check(temp.renameTo(File(dir, "$stamp.polymer")))
        list(dir).drop(3).forEach { check(it.delete()) }
        return true
    }

    internal fun enabled(context: Context) = context.getSharedPreferences("backups", 0).getBoolean("enabled", true)

    internal fun enable(context: Context, enabled: Boolean) {
        context.getSharedPreferences("backups", 0).edit().putBoolean("enabled", enabled).apply()
        if (enabled) schedule(context)
    }

    internal fun refresh(context: Context) {
        val app = context.applicationContext
        worker.launch { copies.value = list(folder(app)) }
    }

    private fun HikeSnapshot.Saved.summary(action: String) = "$action · походов $hikes" +
        (if (missingPhotos == 0) "" else " · фото пропущено $missingPhotos (нет доступа или больше 32 МБ)") +
        (if (shortenedNames == 0) "" else " · длинных названий сокращено в копии: $shortenedNames")

    private suspend fun runTask(context: Context, operation: suspend (HikeSnapshot) -> String) = lock.withLock {
        busy.value = true
        try {
            message.value = operation(HikeSnapshot(context, StoreDb.get(context)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: TooManyHikePoints) {
            message.value = e.explanation
        } catch (_: Exception) {
            message.value = "Не удалось обработать копию. Проверьте файл, доступ и свободное место. Лимит 512 МБ."
        } finally {
            busy.value = false
            copies.value = list(folder(context))
        }
    }

    internal fun export(context: Context, uri: Uri) {
        val app = context.applicationContext
        worker.launch {
            runTask(app) { snapshot ->
                val temp = File.createTempFile("export", ".tmp", app.cacheDir)
                try {
                    require(uri.scheme == "content" && uri.authority != app.packageName + ".files")
                    val saved = snapshot.save(temp)
                    checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { out ->
                        temp.inputStream().use { it.copyTo(out) }
                    }
                    saved.summary("Файл сохранён")
                } finally { temp.delete() }
            }
        }
    }

    internal fun restore(context: Context, local: File?, uri: Uri?, deleted: Boolean) {
        val app = context.applicationContext
        worker.launch {
            runTask(app) { snapshot ->
                val restored = if (local != null) {
                    require(local in list(folder(app)))
                    snapshot.restore(local, deleted)
                } else {
                    val temp = File.createTempFile("import", ".tmp", app.cacheDir)
                    try {
                        require(uri != null && uri.scheme == "content" && uri.authority != app.packageName + ".files")
                        checkNotNull(app.contentResolver.openInputStream(uri)).use { source ->
                            temp.outputStream().use { BackupFile.copy(source, it) }
                        }
                        snapshot.restore(temp, deleted)
                    } finally { temp.delete() }
                }
                "Восстановлено ${restored.added} · уже есть ${restored.existing} · пропущено удалённых ${restored.deleted}"
            }
        }
    }
}
