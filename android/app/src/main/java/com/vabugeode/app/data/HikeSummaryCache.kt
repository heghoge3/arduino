package com.vabugeode.app.data

import com.vabugeode.app.model.BlacklistPoint
import com.vabugeode.app.store.HikeKey
import com.vabugeode.app.store.StoreDao

/** Один экземпляр на последовательный поток списка походов. Сырые точки не удерживаем. */
internal class HikeSummaryCache(private val dao: StoreDao) {
    private val cache = HashMap<Pair<String, Long>, HikeSummary>()
    private var config: Pair<List<BlacklistPoint>, Int>? = null

    suspend fun summaries(keys: List<HikeKey>, zones: List<BlacklistPoint>, strideCm: Int): List<HikeSummary> {
        val next = zones to strideCm
        if (next != config) {
            config = next
            cache.clear()
        }
        cache.keys.retainAll(keys.mapTo(hashSetOf()) { it.device to it.hike })
        return keys.map { key ->
            val id = key.device to key.hike
            val cached = cache[id]
            if (cached != null && cached.contentRevision == key.revision && cached.points == key.n) cached
            else {
                val track = excludeBlacklisted(dao.loadTrack(key.device, key.hike), zones)
                val marks = excludeBlacklistedMarks(dao.loadMarks(key.device, key.hike), zones)
                summarize(key.device, key.hike, null, track, marks, strideCm / 100.0)
                    .copy(contentRevision = key.revision).also { cache[id] = it }
            }
        }
    }
}
