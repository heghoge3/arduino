package com.vabugeode.app.widget

import android.os.SystemClock
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.VIRTUAL_ID
import com.vabugeode.app.ui.Fmt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.merge

/** The only data passed to the launcher. No device ID, GPS, place names or route. */
internal data class HikeSnapshot(val km: Double, val steps: Int, val phoneMs: Long) {
    val distance get() = Fmt.num(km, when { km < 100 -> 2; km < 1000 -> 1; else -> 0 })
    val count get() = String.format(Locale.US, "%,d", steps).replace(',', ' ')
    val unit get() = when {
        steps % 100 in 11..14 -> "шагов"
        steps % 10 == 1 -> "шаг"
        steps % 10 in 2..4 -> "шага"
        else -> "шагов"
    }
    fun date(zone: ZoneId): String = stamp.format(Instant.ofEpochMilli(phoneMs).atZone(zone))

    private companion object {
        val stamp: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yy · HH:mm", Locale.ROOT)
    }
}

/** At most one routine update per displayed minute. Leaving the app flushes the latest reading. */
internal class SnapshotWindow(private val show: (HikeSnapshot?) -> Unit) {
    // Keep only primitives between publications. STATUS can arrive many times
    // per second, but only a displayed reading needs an immutable snapshot.
    private var distance = Double.NaN
    private var count = 0
    private var received = 0L
    private var posted: HikeSnapshot? = null
    private var postedAt = 0L

    fun clear() {
        distance = Double.NaN
        count = 0
        received = 0L
        if (posted != null) {
            posted = null
            show(null)
        }
    }

    fun sample(km: Double, steps: Int, phoneMs: Long, elapsed: Long) {
        if (!km.isFinite() || km < 0 || steps < 0) return
        distance = km
        count = steps
        received = phoneMs
        val last = posted
        // A corrected wall clock must not suppress all subsequent updates.
        if (last == null || phoneMs / 60_000 != last.phoneMs / 60_000 || elapsed - postedAt >= 60_000)
            flush(elapsed)
    }

    fun flush(elapsed: Long) {
        if (!distance.isFinite()) return
        val previous = posted
        if (previous != null && count == previous.steps && distance == previous.km &&
            received / 60_000 == previous.phoneMs / 60_000) return
        val snapshot = HikeSnapshot(distance, count, received)
        posted = snapshot
        postedAt = elapsed
        show(snapshot)
    }
}

/** Already decoded STATUS only. Never starts the transport or reads the archive. */
internal suspend fun collectHikeSnapshots(
    repo: ProtocolDeviceRepository,
    selected: StateFlow<String?>,
    clock: () -> Long = System::currentTimeMillis,
    elapsed: () -> Long = SystemClock::elapsedRealtime,
    show: (HikeSnapshot?) -> Unit,
) {
    val window = SnapshotWindow(show)
    var device = selected.value
    var hike = repo.hikeStartMs.value
    // Do not date a cached STATUS with the time when the widget was installed.
    var session = repo.targetSession
    var sequence = repo.status.value?.statusSequence
    var foreground = repo.appVisible.value
    merge<Any?>(selected, repo.hikeStartMs, repo.status, repo.lifecycle, repo.statusFresh, repo.appVisible).collect {
        // Several sources may have changed before this notification was dispatched.
        val id = selected.value
        val start = repo.hikeStartMs.value
        val status = repo.status.value
        val phase = repo.lifecycle.value
        val switched = device != id || hike != start
        device = id
        hike = start
        val wasVisible = foreground
        foreground = repo.appVisible.value
        if (switched || id.isNullOrBlank() || id == VIRTUAL_ID || id != repo.currentTransport.key ||
            start == null || start <= 0L || repo.lifecycleFresh.value &&
            (phase?.phase != HikeStateMsg.ACTIVE || phase.hike != start / 1000L)) {
            session = repo.targetSession
            sequence = status?.statusSequence.takeIf { repo.statusFresh.value }
            window.clear()
            return@collect
        }
        // The firmware can reuse a counter in another connection. StateFlow
        // may conflate a short interruption, so also check the session itself.
        if (session != repo.targetSession || !repo.statusFresh.value) {
            session = repo.targetSession
            sequence = null
        }
        if (!repo.statusFresh.value || repo.link.value != LinkState.CONNECTED ||
            repo.currentTransport.state.value != LinkState.CONNECTED) {
            window.flush(elapsed())
            return@collect
        }
        val next = status?.statusSequence
        if (next != null && next != sequence) {
            sequence = next
            if (repo.firmwareConfirmed.value && status.recording &&
                (!repo.supportsLifecycle() || repo.lifecycleFresh.value) &&
                (status.timeSynced != true || status.timeUtcMs >= start)) {
                window.sample(status.distanceKm, status.steps, clock(), elapsed())
            } else window.flush(elapsed())
        }
        if (wasVisible && !foreground) window.flush(elapsed())
    }
}
