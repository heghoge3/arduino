package com.vabugeode.app.data

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Preserve even a wrongly typed value before the next route edit replaces it. */
internal inline fun <T> SharedPreferences.readRouteField(name: String, fallback: T, read: (String) -> T): T =
    try {
        read(name)
    } catch (_: ClassCastException) {
        val backup = "recovery/$name"
        if (!contains(backup)) {
            val editor = edit()
            when (val value = all[name]) {
                is Boolean -> editor.putBoolean(backup, value)
                is Int -> editor.putInt(backup, value)
                is Long -> editor.putLong(backup, value)
                is Float -> editor.putFloat(backup, value)
                is String -> editor.putString(backup, value)
                is Set<*> -> editor.putStringSet(backup, value.filterIsInstance<String>().toSet())
            }
            editor.apply()
        }
        fallback
    }

internal fun SharedPreferences.routeText(name: String) =
    readRouteField<String?>(name, "") { getString(it, null) }

// JSONArray(String) accepts a valid prefix, e.g. [] followed by another list.
internal fun routeRows(raw: String): JSONArray? = runCatching {
    val input = JSONTokener(raw)
    val array = input.nextValue() as? JSONArray
    array?.takeIf { input.nextClean() == 0.toChar() && 0.toChar() !in raw }
}.getOrNull()

// Android's getInt/optLong silently truncate fractions and can wrap an ID into START_MARK.
internal fun JSONObject.routeLong(field: String): Long? = when (val value = opt(field)) {
    is Int -> value.toLong()
    is Long -> value
    else -> null
}

internal fun JSONObject.routeCoordinate(field: String) = (opt(field) as? Number)?.toDouble()
