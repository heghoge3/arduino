package com.vabugeode.app.data

import com.vabugeode.app.protocol.Proto

/**
 * Пакет LOG не содержит номера запроса. Одновременно ждём одну выдачу.
 * SYNC_LOG(0) возвращает хвост журнала, поэтому его первая строка может иметь любой номер.
 */
internal class LogTransfer(
    val since: Long,
    var lastActivityMs: Long,
    val retry: Boolean = false,
    private val recheckGap: Long? = null,
    val limit: Int? = null,
) {
    private var last = since
    var received = 0L
        private set
    private var ordered = true
    private var firstMissing: Long? = null

    fun receive(seq: Long, nowMs: Long) {
        lastActivityMs = nowMs
        if (seq <= last) ordered = false
        if (last != 0L && seq > last + 1 && firstMissing == null) firstMissing = last + 1
        last = seq
        received++
    }

    data class Result(val through: Long, val repeat: Boolean, val gap: Long? = null, val incomplete: Boolean = false)

    fun largeLegacyBatch(sent: Long) = limit == null && maxOf(sent, received) > Proto.MAX_LOG_PAGE

    fun finish(sent: Long): Result {
        // Дубликат не может компенсировать потерянный пакет. При несовпадении счётчиков
        // нельзя быть уверенным даже в начале первой выдачи.
        if (!ordered || received != sent || (limit != null && sent > limit)) {
            return Result(since, !retry && !largeLegacyBatch(sent), incomplete = true)
        }
        val missing = firstMissing ?: return Result(last, false)
        // Old firmware cannot bound a retry. If every emitted packet arrived in order,
        // a missing SD number is not a missing BLE packet. Do not replay a whole night.
        if (missing == recheckGap || largeLegacyBatch(sent)) {
            // На SD возможны вытеснение старых записей и нечитаемые строки.
            return Result(last, false, gap = missing)
        }
        return Result(missing - 1, !retry, gap = missing, incomplete = true)
    }
}
