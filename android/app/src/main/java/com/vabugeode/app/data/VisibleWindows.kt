package com.vabugeode.app.data

/** Calls from Android's main thread. A late stop belongs only to its own window. */
internal class VisibleWindows(private val changed: (Boolean) -> Unit) {
    private val started = mutableSetOf<Any>()

    fun show(owner: Any) {
        if (started.add(owner) && started.size == 1) changed(true)
    }

    fun hide(owner: Any) {
        if (started.remove(owner) && started.isEmpty()) changed(false)
    }
}
