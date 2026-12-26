package com.vabugeode.app.data

/**
 * Пакет LOG не содержит номера запроса. Одновременно ждём одну выдачу.
 * SYNC_LOG(0) возвращает хвост журнала, поэтому его первая строка может иметь любой номер.
 */
internal class LogTransfer(
    val since: Long,
    var lastActivityMs: Long,
    val retry: Boolean = false,
    private val recheckGap: Long? = null,
) {
    private var last = since
    private var received = 0L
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

    fun finish(sent: Long): Result {
        // Дубликат не может компенсировать потерянный пакет. При несовпадении счётчиков
        // нельзя быть уверенным даже в начале первой выдачи.
        if (!ordered || received != sent) return Result(since, !retry, incomplete = true)
        val missing = firstMissing ?: return Result(last, false)
        if (missing == recheckGap) {
            // Прибор дважды подтвердил число строк и дважды пропустил тот же номер.
            // На SD возможны вытеснение старых записей и нечитаемые строки.
            return Result(last, false, gap = missing)
        }
        return Result(missing - 1, !retry, gap = missing, incomplete = true)
    }
}
