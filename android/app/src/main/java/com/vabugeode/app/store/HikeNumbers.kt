package com.vabugeode.app.store

import android.content.SharedPreferences
import com.vabugeode.app.transport.VIRTUAL_ID

/** Номер по умолчанию закрепляется за походом при первом появлении в истории. */
internal class HikeNumbers(private val prefs: SharedPreferences) {
    fun existing(device: String, hike: Long) =
        prefs.getInt(key(device, hike), 0).takeIf { it > 0 }

    fun assign(keys: List<HikeKey>): Map<Pair<String, Long>, Int> = synchronized(prefs) {
        val result = HashMap<Pair<String, Long>, Int>(keys.size)
        val unnumbered = mutableListOf<HikeKey>()
        for (hike in keys) {
            val number = prefs.getInt(key(hike.device, hike.hike), 0)
            if (number > 0) result[hike.device to hike.hike] = number
            else unnumbered += hike
        }
        if (unnumbered.isNotEmpty()) {
            val edit = prefs.edit()
            for ((demo, hikes) in unnumbered.groupBy { it.device == VIRTUAL_ID }) {
                val counter = if (demo) "last-demo" else "last-recorded"
                var last = prefs.getInt(counter, 0)
                for (hike in hikes.sortedWith(compareBy(HikeKey::hike, HikeKey::device))) {
                    last += 1
                    result[hike.device to hike.hike] = last
                    edit.putInt(key(hike.device, hike.hike), last)
                }
                edit.putInt(counter, last)
            }
            edit.apply()
        }
        result
    }

    fun forget(device: String, hike: Long) = synchronized(prefs) {
        prefs.edit().remove(key(device, hike)).apply()
    }

    private fun key(device: String, hike: Long) = "hike/$device/$hike"
}
