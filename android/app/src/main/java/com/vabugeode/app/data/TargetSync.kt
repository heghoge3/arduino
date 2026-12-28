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
internal suspend fun HikeGoals.followTargets(repo: ProtocolDeviceRepository) {
    fun request(): Pair<TargetRequest?, TargetState> {
        val route = plan.value
        val key = route.key ?: return null to TargetState.NONE
        val point = route.goals.firstOrNull { !it.reached }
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
        .distinctUntilChanged().conflate().collect { (next, status) ->
            if (next == null) {
                targetState.value = status
                return@collect
            }
            if (request().first != next) return@collect
            if (acknowledged == next) {
                targetState.value = TargetState.SENT
                return@collect
            }
            val expected = repo.lifecycle.value ?: return@collect
            targetState.value = TargetState.SENDING
            // A short burst of arrow taps should only update the final destination on flash.
            kotlinx.coroutines.delay(250)
            if (request().first != next) return@collect
            acknowledged = null
            val accepted = repo.setActiveTarget(expected, next.position) { request().first == next }
            if (accepted) {
                if (next.position == null) cleared(next.key) else acknowledged = next
            }
            targetState.value = if (accepted) TargetState.SENT else TargetState.FAILED
        }
}
