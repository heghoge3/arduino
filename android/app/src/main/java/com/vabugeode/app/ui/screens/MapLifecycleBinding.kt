package com.vabugeode.app.ui.screens

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** Lifecycle.addObserver replays START and RESUME when the activity is already visible. */
internal class MapLifecycleBinding(
    private val lifecycle: Lifecycle,
    private val onStart: () -> Unit,
    private val onResume: () -> Unit,
    private val onPause: () -> Unit,
    private val onStop: () -> Unit,
    private val onDestroy: () -> Unit,
) : AutoCloseable {
    private var started = false
    private var resumed = false
    var closed = false
        private set

    private val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> { started = true; onStart() }
            Lifecycle.Event.ON_RESUME -> { resumed = true; onResume() }
            Lifecycle.Event.ON_PAUSE -> { resumed = false; onPause() }
            Lifecycle.Event.ON_STOP -> { started = false; onStop() }
            Lifecycle.Event.ON_DESTROY -> close()
            else -> Unit
        }
    }

    init {
        if (lifecycle.currentState == Lifecycle.State.DESTROYED) close()
        else lifecycle.addObserver(observer)
    }

    override fun close() {
        if (closed) return
        closed = true
        lifecycle.removeObserver(observer)
        // The view can leave composition before or after its activity stops.
        if (resumed) onPause()
        if (started) onStop()
        onDestroy()
    }
}
