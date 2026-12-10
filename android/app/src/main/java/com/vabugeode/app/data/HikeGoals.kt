package com.vabugeode.app.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class HikeGoalKey(val device: String, val hike: Long) {
    val preferenceKey get() = "$device/$hike"
}

internal enum class GoalIcon(val title: String, val glyph: String) {
    CIRCLE("Круг", "●"),
    DIAMOND("Ромб", "◆"),
}

internal data class HikeGoal(val id: Int, val lat: Double, val lon: Double, val icon: GoalIcon, val reached: Boolean = false)

internal data class HikeGoalPlan(val key: HikeGoalKey? = null, val goals: List<HikeGoal> = emptyList()) {
    val activeId get() = goals.firstOrNull { !it.reached }?.id
}

internal data class GoalFix(val timeMs: Long, val lat: Double, val lon: Double)

/** Local waypoints for a single recording. All edits and fixes arrive on the main thread. */
internal class HikeGoals(private val prefs: SharedPreferences) {
    private val current = MutableStateFlow(HikeGoalPlan())
    val plan = current.asStateFlow()
    private var nearbyFix: GoalFix? = null
    private var lastReachedAt: Long? = null

    fun select(key: HikeGoalKey?) {
        if (key == current.value.key) return
        nearbyFix = null
        lastReachedAt = null
        current.value = HikeGoalPlan(key, key?.let(::read).orEmpty())
    }

    fun add(key: HikeGoalKey, lat: Double, lon: Double, icon: GoalIcon) {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        edit(key) { goals ->
            val id = (goals.maxOfOrNull { it.id } ?: 0) + 1
            goals + HikeGoal(id, lat, lon, icon)
        }
    }

    fun changeIcon(key: HikeGoalKey, id: Int, icon: GoalIcon) =
        edit(key) { goals -> goals.map { if (it.id == id) it.copy(icon = icon) else it } }

    fun move(key: HikeGoalKey, id: Int, offset: Int) = edit(key) { goals ->
        val index = goals.indexOfFirst { it.id == id }
        val destination = index + offset
        if (index < 0 || destination !in goals.indices) goals
        else goals.toMutableList().apply { add(destination, removeAt(index)) }
    }

    fun remove(key: HikeGoalKey, id: Int) = edit(key) { goals -> goals.filterNot { it.id == id } }

    fun forget(key: HikeGoalKey) {
        if (current.value.key == key) select(null)
        prefs.edit().remove(key.preferenceKey).apply()
    }

    fun accept(fix: GoalFix?) {
        val plan = current.value
        val key = plan.key ?: return
        val target = plan.goals.firstOrNull { !it.reached } ?: return
        val inRange = fix != null && distanceM(fix.lat, fix.lon, target.lat, target.lon) <= 25.0
        if (fix == null || !inRange) {
            nearbyFix = null
            return
        }
        if (fix.timeMs <= (lastReachedAt ?: Long.MIN_VALUE)) return
        val previous = nearbyFix
        if (previous?.timeMs == fix.timeMs) return
        nearbyFix = fix
        if (previous != null && fix.timeMs - previous.timeMs in 1..30_000) {
            lastReachedAt = fix.timeMs
            edit(key) { goals -> goals.map { if (it.id == target.id) it.copy(reached = true) else it } }
        }
    }

    private fun edit(key: HikeGoalKey, transform: (List<HikeGoal>) -> List<HikeGoal>) {
        val old = current.value
        if (old.key != key) return
        val goals = transform(old.goals)
        if (goals == old.goals) return
        if (old.activeId != goals.firstOrNull { !it.reached }?.id) nearbyFix = null
        val json = JSONArray()
        for (goal in goals) json.put(JSONObject().apply {
            put("id", goal.id)
            put("lat", goal.lat)
            put("lon", goal.lon)
            put("icon", goal.icon.name)
            put("reached", goal.reached)
        })
        prefs.edit().putString(key.preferenceKey, json.toString()).apply()
        current.value = HikeGoalPlan(key, goals)
    }

    private fun read(key: HikeGoalKey): List<HikeGoal> {
        val json = prefs.getString(key.preferenceKey, null) ?: return emptyList()
        return runCatching {
            val rows = JSONArray(json)
            buildList {
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    add(HikeGoal(row.getInt("id"), row.getDouble("lat"), row.getDouble("lon"),
                        GoalIcon.valueOf(row.getString("icon")), row.optBoolean("reached")))
                }
            }
        }.getOrDefault(emptyList())
    }
}
