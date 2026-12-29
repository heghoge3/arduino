package com.vabugeode.app.store

import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.protocol.ProtocolException

internal fun PointRow.isAnchor(): Boolean = try {
    (Codec.decodeMsg(data) as? PointMsg)?.startAnchor == true
} catch (_: ProtocolException) {
    false
}

/**
 * Called inside the DAO transaction. A retried flush can contain several devices,
 * a deleted hike and already durable data. Check each owner once, compare actual
 * payload bytes in bounded batches and invalidate only changed hikes.
 */
internal suspend fun <T : Any, K> StoreDao.saveChanges(
    rows: List<T>, owner: (T) -> HikeContent, key: (T) -> K, bytes: (T) -> ByteArray,
    read: suspend (String, Long, List<K>) -> List<T>, write: suspend (List<T>) -> Unit,
    keep: (T, T) -> Boolean = { _, _ -> false },
) {
    val touched = mutableListOf<HikeContent>()
    for ((hike, group) in rows.groupBy(owner)) {
        // A pending deletion can still be cancelled. A confirmed one is final.
        if (deletion(hike.device, hike.hike)?.deleted == true) continue
        var changed = false
        for (batch in group.asSequence().chunked(512)) {
            val stored = read(hike.device, hike.hike, batch.map(key)).associateBy(key)
            val updates = linkedMapOf<K, T>()
            for (row in batch) {
                val id = key(row)
                val old = updates[id] ?: stored[id]
                if (old != null && (bytes(row).contentEquals(bytes(old)) || keep(old, row))) continue
                if (id in updates && stored[id]?.let { bytes(row).contentEquals(bytes(it)) } == true) {
                    updates.remove(id)
                } else updates[id] = row
            }
            if (updates.isEmpty()) continue
            write(updates.values.toList())
            changed = true
        }
        if (changed) touched += hike
    }
    if (touched.isNotEmpty()) touchHikes(touched)
}
