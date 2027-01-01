package com.vabugeode.app.data

import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import kotlinx.coroutines.flow.*

internal enum class TargetState(val hint: String?) {
    NONE(null), WAITING("Ждём связи с прибором"), SENDING("Передаём цель…"),
    SENT("Цель на телефоне и приборе"), OLD("Для синхронизации нужна прошивка 0.1.62 или новее"),
    FAILED("Прибор не подтвердил цель. Переподключитесь."),
}

private data class TargetRequest(
    val key: HikeGoalKey, val revision: Long, val session: Long, val position: Pair<Double, Double>?,
)

// A single serialized writer. Do not cancel an in-flight BLE write: its ACK has no request ID.
// Coalesce edits while awaiting the ACK and recheck the newest plan at the GATT boundary.
@OptIn(kotlinx.coroutines.FlowPreview::class)
internal suspend fun HikeGoals.followTargets(repo: ProtocolDeviceRepository) {
    fun request(): Pair<TargetRequest?, TargetState> {
        val route = plan.value
        val key = route.key ?: return null to TargetState.NONE
        if (route.recovered) return null to TargetState.NONE
        val point = route.activeGoal
        if (point == null && !route.clearPending) return null to TargetState.NONE
        val state = repo.lifecycle.value
        if (repo.currentTransport.key != key.device || repo.link.value != LinkState.CONNECTED ||
            !repo.firmwareConfirmed.value) return null to TargetState.WAITING
        if (!repo.supportsActiveTarget()) return null to TargetState.OLD
        if (state == null || state.phase != HikeStateMsg.ACTIVE || state.hike != key.hike ||
            !repo.lifecycleFresh.value || repo.lifecyclePending.value || !repo.statusFresh.value ||
            repo.ota.busy || !repo.appVisible.value) return null to TargetState.WAITING
        return TargetRequest(key, state.revision, repo.targetSession, point?.let { it.lat to it.lon }) to TargetState.SENDING
    }
    var acknowledged: TargetRequest? = null
    combine(listOf<Flow<*>>(plan, repo.lifecycle, repo.lifecycleFresh, repo.lifecyclePending,
        repo.statusFresh, repo.link, repo.firmwareConfirmed, repo.ota.state, repo.appVisible)) { request() }
        .distinctUntilChanged()
        .onEach { (next, status) ->
            // The hint follows the current plan even if the previous write still awaits an ACK.
            targetState.value = if (next != null && acknowledged == next) TargetState.SENT else status
        }
        // Restart the timer on each edit. Keep the serialized GATT writer outside cancellation.
        .debounce { (next, _) -> if (next == null) 0L else 250L }
        .conflate().collect { (next, _) ->
            if (next == null || request().first != next || acknowledged == next) return@collect
            val expected = repo.lifecycle.value ?: return@collect
            acknowledged = null
            val accepted = repo.setActiveTarget(expected, next.position) { request().first == next }
            if (accepted) {
                if (next.position == null) cleared(next.key) else acknowledged = next
            }
            if (request().first == next) {
                targetState.value = if (accepted) TargetState.SENT else TargetState.FAILED
            }
        }
}
