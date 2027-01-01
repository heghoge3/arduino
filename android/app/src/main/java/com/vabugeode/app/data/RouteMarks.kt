package com.vabugeode.app.data

import android.content.SharedPreferences
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import org.json.JSONArray
import org.json.JSONObject

// Radio marks have unsigned IDs. These IDs exist only in the phone's presentation and local route.
internal const val START_MARK = Int.MIN_VALUE
internal val Mark.recordKey get() = "$id/$tsUtcMs"
internal val Mark.isPlanned get() = id < 0 && id != START_MARK
internal val Mark.canNavigate get() = lat != null && lon != null && lat in -90.0..90.0 &&
    lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0)

internal fun startMark(
    start: Long, track: List<TrackPoint>, end: Long = Long.MAX_VALUE, demoStart: Mark? = null,
): Mark {
    // Pre-generated demo histories have a start pin before the first sampled walk.
    if (start <= end && demoStart?.id == 1 && demoStart.type == MarkType.MARK &&
        demoStart.tsUtcMs == start && demoStart.canNavigate
    ) return demoStart.copy(id = START_MARK, type = MarkType.TEXT, text = "Старт")
    // The published track is chronological. Never take the current location, a PDR estimate,
    // a later manual correction or a rejected sample as the origin of the hike.
    // Firmware resets the step counter at START. A partial transfer can begin mid-walk,
    // and a transfer by car during a pause may add no steps at all.
    val first = track.asSequence().dropWhile { it.tsUtcMs < start }
        .takeWhile {
            it.tsUtcMs <= end && it.tsUtcMs - start <= 60_000 && it.src != PositionSource.PAUSE &&
                !it.measurementGap && (it.tsUtcMs == start || it.steps == 0)
        }.firstOrNull {
            it.isRoutePoint() && !it.spoof && (it.lat != 0.0 || it.lon != 0.0) &&
                (it.src == PositionSource.GPS && it.sats >= 4 && it.hdop in .1..5.0 ||
                    it.src == PositionSource.START && it.tsUtcMs == start)
        }
    val delay = if (first == null || first.tsUtcMs <= start) 0 else (first.tsUtcMs - start) / 1000
    val label = when {
        delay >= 60 -> "Старт · GPS через " + delay / 60 + " мин"
        delay > 0 -> "Старт · GPS через $delay с"
        else -> "Старт"
    }
    return Mark(START_MARK, start, MarkType.TEXT, label, first?.lat, first?.lon)
}

internal val HikeGoalKey.markKey get() = "pins/$preferenceKey"

internal fun SharedPreferences.readRouteMarks(key: HikeGoalKey): List<Mark> {
    val raw = routeText(key.markKey) ?: return emptyList()
    val array = routeRows(raw)
    val seen = mutableSetOf<Int>()
    val pins = buildList {
        if (array != null) for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val id = row.routeLong("id") ?: continue
            val time = if (row.has("time")) row.routeLong("time") ?: continue else 0L
            if (id !in (Int.MIN_VALUE.toLong() + 1)..-1L || time < 0) continue
            val mark = Mark(id.toInt(), time, MarkType.TEXT, goalName(row.optString("name")),
                row.routeCoordinate("lat"), row.routeCoordinate("lon"))
            if (mark.canNavigate && seen.add(mark.id)) add(mark)
        }
    }
    if (array?.length() != pins.size && !contains("recovery/" + key.markKey)) {
        edit().putString("recovery/" + key.markKey, raw).apply()
    }
    return pins
}

internal fun SharedPreferences.writeRouteMarks(key: HikeGoalKey, pins: List<Mark>) {
    val array = JSONArray()
    for (pin in pins) array.put(JSONObject().apply {
        put("id", pin.id)
        if (pin.tsUtcMs > 0) put("time", pin.tsUtcMs)
        put("name", pin.text)
        put("lat", pin.lat)
        put("lon", pin.lon)
    })
    edit().putString(key.markKey, array.toString()).apply()
}
