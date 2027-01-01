package com.vabugeode.app.data

import android.content.SharedPreferences

/** A field restored with the wrong type should affect only that switch, never rewrite the file. */
internal fun SharedPreferences.switchValue(key: String, default: Boolean): Boolean = try {
    getBoolean(key, default)
} catch (_: ClassCastException) {
    default
}
