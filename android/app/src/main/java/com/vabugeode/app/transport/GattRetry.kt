package com.vabugeode.app.transport

/** Пауза принадлежит конкретному прибору. Сам транспорт новых подключений не запускает. */
internal interface GattRetry {
    fun retryInMs(): Long?
}

internal class GattBackoff(private val nowMs: () -> Long) : GattRetry {
    private var nextMs = 1_000L
    @Volatile private var retryAt: Long? = null

    fun failed(): Long {
        val wait = nextMs
        retryAt = nowMs() + wait
        nextMs = (wait * 2).coerceAtMost(8_000L)
        return wait
    }

    fun started() { retryAt = null }

    fun reset() {
        started()
        nextMs = 1_000L
    }

    override fun retryInMs(): Long? = retryAt?.let { (it - nowMs()).coerceAtLeast(0L) }
}
