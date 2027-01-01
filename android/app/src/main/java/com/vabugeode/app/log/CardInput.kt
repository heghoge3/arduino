package com.vabugeode.app.log

import android.content.ContentResolver
import android.net.Uri
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

/** Called on IO. Keep stream-only document providers usable. A cancelled
 * comparison must release a blocked read without blocking the UI in close(). */
internal suspend fun <T> readCardInput(
    resolver: ContentResolver, uri: Uri, read: (InputStream) -> T,
): T = suspendCancellableCoroutine { waiting ->
    try {
        waiting.context.ensureActive()
        val stream = checkNotNull(resolver.openInputStream(uri))
        val closing = AtomicBoolean()
        waiting.invokeOnCancellation {
            if (closing.compareAndSet(false, true)) {
                Dispatchers.IO.dispatch(EmptyCoroutineContext) { runCatching { stream.close() } }
            }
        }
        val result = try {
            waiting.context.ensureActive()
            read(stream)
        } finally {
            if (closing.compareAndSet(false, true)) stream.close()
        }
        waiting.resume(result)
    } catch (e: Exception) {
        if (waiting.isActive) waiting.resumeWithException(e)
    }
}
