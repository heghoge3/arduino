package com.vabugeode.app.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class HikeGoalKey(val device: String, val hike: Long) {
    val preferenceKey get() = "$device/$hike"
    val recoveryKey get() = "recovery/$preferenceKey"
}

internal enum class GoalIcon(val title: String, val glyph: String) {
    CIRCLE("Круг", "●"),
    DIAMOND("Ромб", "◆"),
}

internal const val GOAL_NAME_LIMIT = 48

internal fun goalName(input: String): String {
    val clean = input.trim().replace(Regex("\\s+"), " ")
    return clean.take(GOAL_NAME_LIMIT).dropLastWhile { it.isHighSurrogate() }
}

internal data class HikeGoal(
    val id: Int, val lat: Double, val lon: Double, val icon: GoalIcon,
    val reached: Boolean = false, val name: String = "",
)

internal data class HikeGoalPlan(
    val key: HikeGoalKey? = null, val goals: List<HikeGoal> = emptyList(), val recovered: Boolean = false,
) {
    val activeId get() = goals.firstOrNull { !it.reached }?.id
}

internal data class GoalFix(val timeMs: Long, val lat: Double, val lon: Double, val sequence: Int? = null)

/** Local waypoints for a single recording. All edits and fixes arrive on the main thread. */
internal class HikeGoals(private val prefs: SharedPreferences) {
    private val current = MutableStateFlow(HikeGoalPlan())
    val plan = current.asStateFlow()
    private var nearbyFix: GoalFix? = null
    private var lastFix: GoalFix? = null

    fun select(key: HikeGoalKey?) {
        if (key == current.value.key) return
        nearbyFix = null
        lastFix = null
        current.value = key?.let(::read) ?: HikeGoalPlan()
    }

    fun add(key: HikeGoalKey, lat: Double, lon: Double, icon: GoalIcon, name: String = "") {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        edit(key) { goals ->
            val id = (goals.maxOfOrNull { it.id } ?: 0) + 1
            if (id <= 0) return@edit goals
            goals + HikeGoal(id, lat, lon, icon, name = goalName(name))
        }
    }

    fun rename(key: HikeGoalKey, id: Int, name: String) =
        edit(key) { goals -> goals.map { if (it.id == id) it.copy(name = goalName(name)) else it } }

    fun navigateTo(key: HikeGoalKey, id: Int) = edit(key) { goals ->
        val point = goals.firstOrNull { it.id == id } ?: return@edit goals
        listOf(point.copy(reached = false)) + goals.filterNot { it.id == id }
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
        prefs.edit().remove(key.preferenceKey).remove(key.recoveryKey).apply()
    }

    fun accept(fix: GoalFix?) {
        val plan = current.value
        val key = plan.key ?: return
        if (fix == null || !fix.valid) {
            nearbyFix = null
            lastFix = null
            return
        }
        val target = plan.goals.firstOrNull { !it.reached } ?: return
        val last = lastFix
        if (last != null) {
            val ordered = last.sequence != null && fix.sequence != null
            if (ordered && ((fix.sequence - last.sequence) and 0xffff) !in 1..32767) return
            if (fix.timeMs == last.timeMs) return
            if (fix.timeMs < last.timeMs) {
                if (!ordered) return
                // A later radio packet can carry an earlier UTC after a clock correction.
                // Never combine candidates across that discontinuity.
                nearbyFix = null
            }
        }
        lastFix = fix
        if (distanceM(fix.lat, fix.lon, target.lat, target.lon) > GOAL_RADIUS_M) {
            nearbyFix = null
            return
        }
        val previous = nearbyFix
        if (previous == null || fix.timeMs - previous.timeMs > 30_000) {
            nearbyFix = fix
            return
        }
        // STATUS is sent every second and may repeat the same GPS solution for three
        // seconds. An unchanged position must outlive that window to count twice.
        if (fix.lat == previous.lat && fix.lon == previous.lon && fix.timeMs - previous.timeMs < 4_000) return
        edit(key) { goals -> goals.map { if (it.id == target.id) it.copy(reached = true) else it } }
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
            if (goal.name.isNotEmpty()) put("name", goal.name)
        })
        prefs.edit().putString(key.preferenceKey, json.toString()).apply()
        current.value = old.copy(goals = goals)
    }

    private fun read(key: HikeGoalKey): HikeGoalPlan {
        val raw = prefs.getString(key.preferenceKey, null) ?: return HikeGoalPlan(key)
        val rows = runCatching { JSONArray(raw) }.getOrNull()
        val ids = mutableSetOf<Int>()
        var recovered = rows == null
        val goals = buildList {
            if (rows == null) return@buildList
            for (i in 0 until rows.length()) {
                val point = runCatching {
                    val row = rows.getJSONObject(i)
                    val id = row.getLong("id")
                    val lat = row.getDouble("lat")
                    val lon = row.getDouble("lon")
                    require(id in 1L until Int.MAX_VALUE.toLong() && lat in -90.0..90.0 && lon in -180.0..180.0)
                    val icon = GoalIcon.entries.firstOrNull { it.name == row.optString("icon") }
                    if (icon == null) recovered = true
                    HikeGoal(id.toInt(), lat, lon, icon ?: GoalIcon.CIRCLE, row.optBoolean("reached"),
                        goalName(row.optString("name")))
                }.getOrNull()
                if (point != null && ids.add(point.id)) add(point) else recovered = true
            }
        }
        // Keep the original payload, even when the next edit rewrites the readable rows.
        if (recovered && !prefs.contains(key.recoveryKey)) {
            prefs.edit().putString(key.recoveryKey, raw).apply()
        }
        return HikeGoalPlan(key, goals, recovered)
    }
}
