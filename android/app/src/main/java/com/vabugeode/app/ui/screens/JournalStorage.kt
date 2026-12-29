package com.vabugeode.app.ui.screens

import android.content.SharedPreferences

// A failed SharedPreferences commit may already have changed the in-memory map.
// Confirm the write before releasing the old photo or reporting a note as saved.
internal fun SharedPreferences.commitJournalValue(key: String, expected: String?, value: String?): Boolean =
    synchronized(this) {
        if (getString(key, null) != expected) return@synchronized false
        if (value == expected) return@synchronized true
        fun write(text: String?) = try {
            edit().putString(key, text).commit()
        } catch (_: RuntimeException) {
            false
        }
        if (write(value)) return@synchronized true
        if (getString(key, null) == value) write(expected)
        false
    }
