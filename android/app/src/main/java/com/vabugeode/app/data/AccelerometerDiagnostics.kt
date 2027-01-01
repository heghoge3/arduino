package com.vabugeode.app.data

import com.vabugeode.app.protocol.CheckMsg
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.InfoMsg

/**
 * A stopped 0x72 driver looks exactly like a missing MPU in INFO.
 * WHO_AM_I is not on the wire. Never infer a successful check or change the stored packet.
 */
internal class AccelerometerDiagnostics {
    private var pausedHike: Long? = null
    private var failedHike: Long? = null
    private var healthyHike: Long? = null
    private var retryUntil: Long? = null
    private var statusAt: Long? = null
    private var statusSinceInfo = false
    val rechecksOnResume: Boolean get() = pausedHike != null

    fun reset(keepConfirmedFailure: Boolean = false) {
        pausedHike = null
        healthyHike = null
        if (!keepConfirmedFailure) failedHike = null
        retryUntil = null
        statusAt = null
        statusSinceInfo = false
    }

    // STATUS can precede the first INFO. Its recording flag is useful here even
    // when the repository requires another STATUS before enabling controls.
    fun status(at: Long) {
        statusAt = at
        statusSinceInfo = true
    }

    fun expired(now: Long): Boolean = retryUntil?.let { now >= it } == true

    fun deferredReason(
        report: InfoMsg, life: HikeStateMsg?, recording: Boolean?, now: Long,
        newReport: Boolean, requestInfo: () -> Unit,
    ): String? {
        if (newReport) statusSinceInfo = false
        val hike = report.hikeStartUtc
        // pauseMeasurements() stops the 0x72 driver and clears g_pres.mpu in these builds.
        val stopsAccelerometer = report.fwPatch in 44..53 || report.fwPatch in 65..66
        if (report.fwMajor != 0 || report.fwMinor != 1 || !stopsAccelerometer ||
            hike == null || hike <= 0 || life?.phase != HikeStateMsg.ACTIVE || life.hike != hike
        ) {
            pausedHike = null
            retryUntil = null
            return null
        }
        val check = report.checks.singleOrNull { it.id == 3 }
        if (newReport || expired(now)) retryUntil = null
        if (check == CheckMsg(3, 0, 0, 0x69)) {
            failedHike = null
            healthyHike = hike
        }
        val missing = check == CheckMsg(3, 2, 1, 0x69)
        val fresh = statusAt?.let { now - it in 0 until ProtocolDeviceRepository.STATUS_FRESH_MS } == true
        if (!fresh || recording == null) return null
        if (!recording) {
            pausedHike = if (missing) hike else null
            if (missing) healthyHike = null
            retryUntil = null
            return if (missing && failedHike != hike) "Пауза замеров. Проверим после продолжения." else null
        }
        if (pausedHike == hike) {
            pausedHike = null
            // The first recording STATUS may still be paired with the last paused INFO.
            if (missing && failedHike != hike) retryUntil = now + ProtocolDeviceRepository.STATUS_FRESH_MS
            requestInfo()
        }
        if (retryUntil != null) return "Повторная проверка после паузы…"
        // A healthy sensor can disappear in INFO just before a pause STATUS.
        // Wait for that STATUS, bounded by the freshness of the previous one.
        if (missing && healthyHike == hike && !statusSinceInfo) return "Проверяем состояние записи…"
        if (statusSinceInfo && check?.level == 2) {
            failedHike = hike
            healthyHike = null
        }
        return null
    }
}
