package com.vabugeode.app.data

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

/** Called on Dispatchers.IO. A document provider may offer only one read, or open very slowly. */
internal suspend fun <T> readMapDocument(
    resolver: ContentResolver,
    uri: Uri,
    copy: (InputStream, Long) -> T,
): T = suspendCancellableCoroutine { waiting ->
    val signal = CancellationSignal()
    val reading = AtomicReference<InputStream?>()
    waiting.invokeOnCancellation {
        runCatching { signal.cancel() }
        runCatching { reading.getAndSet(null)?.close() }
    }
    try {
        waiting.context.ensureActive()
        val result = resolver.openAssetFileDescriptor(uri, "r", signal).use { descriptor ->
            val total = descriptor?.length?.takeIf { it > 0 } ?: -1L
            val stream = descriptor?.createInputStream() ?: resolver.openInputStream(uri)
                ?: throw IOException("Не удалось открыть файл")
            stream.use { input ->
                reading.set(input)
                try {
                    waiting.context.ensureActive()
                    copy(input, total)
                } finally {
                    reading.compareAndSet(input, null)
                }
            }
        }
        waiting.resume(result)
    } catch (e: Exception) {
        if (waiting.isActive) waiting.resumeWithException(e)
    }
}
