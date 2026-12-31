package com.vabugeode.app.data

import android.content.SharedPreferences
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.TrackPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class HikeGoalKey(val device: String, val hike: Long) {
    val preferenceKey get() = "$device/$hike"
    val recoveryKey get() = "recovery/$preferenceKey"
    val reviewKey get() = "review/$preferenceKey"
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
    val reached: Boolean = false, val name: String = "", val markId: Int? = null,
)

internal data class HikeGoalPlan(
    val key: HikeGoalKey? = null, val goals: List<HikeGoal> = emptyList(), val recovered: Boolean = false,
    val savedMarks: List<Mark> = emptyList(),
    val clearPending: Boolean = false,
) {
    // A missing row could be the intended destination. Keep the readable points for review.
    val activeGoal get() = if (recovered) null else goals.firstOrNull { !it.reached }
    val activeId get() = activeGoal?.id
}

internal data class GoalFix(
    val timeMs: Long, val lat: Double, val lon: Double, val sequence: Int? = null,
    val nearbyGuide: Boolean = false,
)

/** Local waypoints for a single recording. All edits and fixes arrive on the main thread. */
internal class HikeGoals(private val prefs: SharedPreferences) {
    private val current = MutableStateFlow(HikeGoalPlan())
    val plan = current.asStateFlow()
    internal val targetState = MutableStateFlow(TargetState.NONE)

    fun cleared(key: HikeGoalKey) {
        val old = current.value
        if (key != old.key || old.recovered || !old.clearPending || old.activeId != null) return
        prefs.edit().remove("clear/" + key.preferenceKey).apply()
        current.value = old.copy(clearPending = false)
    }

    private var nearbyFix: GoalFix? = null
    private var lastFix: GoalFix? = null

    fun select(key: HikeGoalKey?) {
        if (key == current.value.key) return
        nearbyFix = null
        lastFix = null
        current.value = key?.let { read(it).copy(savedMarks = savedMarks(it)) } ?: HikeGoalPlan()
    }

    // The reader accepts 1 until Int.MAX_VALUE. A sparse restored route can already
    // contain the highest valid ID. Allocate above the maximum first, then fill gaps.
    private fun availableIds(goals: List<HikeGoal>) = sequence {
        val high = goals.maxOfOrNull { it.id } ?: 0
        yieldAll(high + 1 until Int.MAX_VALUE)
        val used = goals.mapTo(hashSetOf()) { it.id }
        for (id in 1..high) if (id !in used) yield(id)
    }

    fun add(key: HikeGoalKey, lat: Double, lon: Double, icon: GoalIcon, name: String = "") {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        edit(key) { goals ->
            val id = availableIds(goals).firstOrNull() ?: return@edit goals
            goals + HikeGoal(id, lat, lon, icon, name = goalName(name))
        }
    }

    private val edits = MutableStateFlow(0)
    val markEdits = edits.asStateFlow()

    fun hidden(key: HikeGoalKey) = prefs.readRouteField("hidden/" + key.preferenceKey, emptySet<String>()) {
        prefs.getStringSet(it, null).orEmpty().toSet()
    }

    fun restoreMarks(key: HikeGoalKey) {
        prefs.edit().remove("hidden/" + key.preferenceKey).apply()
        edits.value++
    }

    fun hasSavedMarks(key: HikeGoalKey) =
        runCatching { prefs.getString(key.markKey, null) }.getOrNull()?.let { it.isNotBlank() && it != "[]" } == true

    fun savedMarks(key: HikeGoalKey) = prefs.readRouteMarks(key)

    fun saveMark(key: HikeGoalKey, lat: Double, lon: Double, name: String, timeMs: Long = 0): Mark? {
        val old = current.value
        if (old.key != key) return null
        return appendPin(key, old, lat, lon, name, timeMs)
    }

    /** Do not select the archive as the active hike, even briefly. */
    fun saveReplayMark(key: HikeGoalKey, fix: TrackPoint, name: String): Mark? {
        if (!fix.validReplayFix()) return null
        val old = current.value.takeIf { it.key == key } ?: read(key).copy(savedMarks = savedMarks(key))
        if (old.recovered || old.savedMarks.any { it.tsUtcMs == fix.tsUtcMs }) return null
        val pin = appendPin(key, old, fix.lat, fix.lon, name, fix.tsUtcMs) ?: return null
        edits.value++
        return pin
    }

    private fun appendPin(key: HikeGoalKey, old: HikeGoalPlan, lat: Double, lon: Double, name: String, timeMs: Long): Mark? {
        // Do not reuse the ID of a deleted mark that still has a route entry.
        val used = old.savedMarks.mapTo(mutableSetOf()) { it.id }
        old.goals.mapNotNullTo(used) { it.markId }
        val id = (-1 downTo START_MARK + 1).firstOrNull { it !in used } ?: return null
        val mark = Mark(id, timeMs, MarkType.TEXT, goalName(name).ifEmpty { "Метка " + -id }, lat, lon)
        if (!mark.canNavigate) return null
        val pins = old.savedMarks + mark
        prefs.writeRouteMarks(key, pins)
        if (current.value.key == key) current.value = old.copy(savedMarks = pins)
        return mark
    }

    fun deleteMark(key: HikeGoalKey, mark: Mark, archive: Boolean = false) {
        val old = current.value
        if (!archive && key != old.key) return
        if (mark.isPlanned) {
            val pins = savedMarks(key)
            if (mark !in pins) return
            prefs.writeRouteMarks(key, pins - mark)
            if (old.key == key) current.value = old.copy(savedMarks = pins - mark)
        } else {
            // MARK is an append-only device journal. Filter just this record, also after re-sync.
            if (mark.id == START_MARK && mark.tsUtcMs / 1000 != key.hike) return
            prefs.edit().putStringSet("hidden/" + key.preferenceKey, hidden(key) + mark.recordKey).apply()
        }
        edits.value++
    }

    /** One explicit edit, in tap order. Keep the rest of the route and never send a device command. */
    fun useMarks(key: HikeGoalKey, marks: List<Mark>, first: Boolean, icon: GoalIcon): Boolean {
        val old = current.value
        if (old.key != key || marks.isEmpty()) return false
        // A pending action can outlive a hidden start or device record. An existing goal
        // made from it remains valid, but the stale selection cannot change the route.
        val hidden = if (marks.any { !it.isPlanned }) hidden(key) else emptySet()
        if (marks.any { !it.canNavigate || it.recordKey in hidden ||
                it.isPlanned && it !in old.savedMarks || it.id == START_MARK && it.tsUtcMs / 1000 != key.hike }) return false
        val ids = marks.mapTo(mutableSetOf()) { it.id }
        if (ids.size != marks.size) return false
        val known = old.goals.associateBy { it.markId }
        val free = availableIds(old.goals).iterator()
        val selected = marks.map { mark ->
            val previous = known[mark.id]
            if (previous != null) previous.copy(reached = false, lat = mark.lat!!, lon = mark.lon!!)
            else {
                if (!free.hasNext()) return false
                HikeGoal(free.next(), mark.lat!!, mark.lon!!, icon,
                    name = goalName(mark.text.ifBlank { mark.type.title }), markId = mark.id)
            }
        }
        edit(key, selected.first().id.takeIf { first }) { goals ->
            val rest = goals.filterNot { it.markId in ids }
            if (first) selected + rest else rest + selected
        }
        return true
    }

    fun rename(key: HikeGoalKey, id: Int, name: String) =
        edit(key) { goals -> goals.map { if (it.id == id) it.copy(name = goalName(name)) else it } }

    /** Confirm exactly the list shown in the preview. Never re-arm an unfinished plan. */
    fun returnVia(expected: HikeGoalPlan, start: Mark): Boolean {
        val old = current.value
        val owner = old.key ?: return false
        if (owner != expected.key || old.goals != expected.goals || !old.canReturnVia(start) ||
            start.recordKey in hidden(owner)) return false
        val id = availableIds(old.goals).firstOrNull() ?: return false
        val finish = HikeGoal(id, start.lat!!, start.lon!!, GoalIcon.CIRCLE, name = "Старт", markId = START_MARK)
        edit(owner) { goals ->
            goals.asReversed().mapIndexed { index, goal -> goal.copy(reached = index == 0) } + finish
        }
        return true
    }

    fun navigateTo(key: HikeGoalKey, id: Int) = edit(key, id) { goals ->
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
        prefs.edit().remove(key.preferenceKey).remove(key.recoveryKey).remove(key.reviewKey)
            .remove("hidden/" + key.preferenceKey)
            .remove("clear/" + key.preferenceKey)
            .remove("recovery/hidden/" + key.preferenceKey).remove("recovery/clear/" + key.preferenceKey)
            .remove(key.markKey).remove("recovery/" + key.markKey).apply()
    }

    fun accept(fix: GoalFix?) {
        val plan = current.value
        val key = plan.key ?: return
        if (fix == null || !fix.valid) {
            nearbyFix = null
            lastFix = null
            return
        }
        val target = plan.activeGoal ?: return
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

    private fun edit(key: HikeGoalKey, chosen: Int? = null, transform: (List<HikeGoal>) -> List<HikeGoal>) {
        val old = current.value
        if (old.key != key) return
        val goals = transform(old.goals)
        val before = old.activeGoal
        val after = goals.firstOrNull { !it.reached }
        val review = old.recovered && (chosen == null || chosen != after?.id)
        if (goals == old.goals && review == old.recovered) return
        if (before?.id != after?.id || before?.lat != after?.lat || before?.lon != after?.lon) nearbyFix = null
        val json = JSONArray()
        for (goal in goals) json.put(JSONObject().apply {
            put("id", goal.id)
            put("lat", goal.lat)
            put("lon", goal.lon)
            put("icon", goal.icon.name)
            put("reached", goal.reached)
            goal.markId?.let { put("mark", it) }
            if (goal.name.isNotEmpty()) put("name", goal.name)
        })
        // An empty new hike must never erase a destination prepared on the instrument.
        val clear = !review && after == null && (before != null || old.clearPending)
        prefs.edit().putString(key.preferenceKey, json.toString())
            .putBoolean("clear/" + key.preferenceKey, clear)
            .also { if (review) it.putBoolean(key.reviewKey, true) else it.remove(key.reviewKey) }.apply()
        current.value = old.copy(goals = goals, clearPending = clear, recovered = review)
    }

    private fun read(key: HikeGoalKey): HikeGoalPlan {
        val raw = prefs.routeText(key.preferenceKey) ?: return HikeGoalPlan(key)
        val rows = routeRows(raw)
        val ids = mutableSetOf<Int>()
        var recovered = rows == null || prefs.contains(key.reviewKey)
        val candidates = buildList {
            if (rows == null) return@buildList
            for (i in 0 until rows.length()) {
                val point = runCatching {
                    val row = rows.getJSONObject(i)
                    val id = requireNotNull(row.routeLong("id"))
                    val lat = requireNotNull(row.routeCoordinate("lat"))
                    val lon = requireNotNull(row.routeCoordinate("lon"))
                    require(!row.has("reached") || row.opt("reached") is Boolean)
                    val mark = if (row.has("mark")) {
                        val value = requireNotNull(row.routeLong("mark"))
                        require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
                        value.toInt()
                    } else null
                    require(id in 1L until Int.MAX_VALUE.toLong() && lat in -90.0..90.0 && lon in -180.0..180.0)
                    val icon = GoalIcon.entries.firstOrNull { it.name == row.optString("icon") }
                    if (icon == null) recovered = true
                    HikeGoal(id.toInt(), lat, lon, icon ?: GoalIcon.CIRCLE, row.optBoolean("reached"),
                        goalName(row.optString("name")), mark)
                }.getOrNull()
                if (point != null && ids.add(point.id)) add(point) else recovered = true
            }
        }
        // A mark can be linked to one destination only. An ambiguous reference must
        // not let useMarks silently replace several readable points with a single pin.
        val seen = hashSetOf<Int>()
        val conflicts = hashSetOf<Int>()
        for (goal in candidates) goal.markId?.let { if (!seen.add(it)) conflicts += it }
        val goals = if (conflicts.isEmpty()) candidates else {
            recovered = true
            candidates.map { if (it.markId in conflicts) it.copy(markId = null) else it }
        }
        // Keep the original payload, even when the next edit rewrites the readable rows.
        if (recovered && !prefs.contains(key.recoveryKey)) {
            prefs.edit().putString(key.recoveryKey, raw).apply()
        }
        return HikeGoalPlan(key, goals, recovered, clearPending = !recovered &&
            goals.none { !it.reached } && prefs.readRouteField("clear/" + key.preferenceKey, false) {
                prefs.getBoolean(it, false)
            })
    }
}
