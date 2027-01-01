package com.vabugeode.app.model

import kotlin.math.roundToInt

/** Extrapolate the reported runtime at the same load, without assuming a battery size.
 * The demo and older packets supply hours without the optional forecast state. */
internal data class ChargeAt(val hours: Int, val percent: Int)

private fun PowerState.validRuntimeTenths(): Int? {
    if (!batteryKnown || charging || percent !in 5..100 ||
        load != null && load.state != ForecastState.READY ||
        !(hoursLeft > 0.0 && hoursLeft <= 6553.5)) return null
    // STATUS encodes runtime as uint16 in tenths of an hour. Compare before
    // division so e.g. 75% with 10 h left gives exactly 15% after 8 h.
    return (hoursLeft * 10).roundToInt().takeIf { it > 0 }
}

// Runtime is proportional to the current percentage at the measured load.
// Stop at the app's low-battery threshold, not at a completely flat cell.
internal fun PowerState.toReserveMinutes(): Int? {
    val tenths = validRuntimeTenths() ?: return null
    if (percent <= 15) return null
    return tenths * 6 * (percent - 15) / percent
}

internal fun PowerState.chargeOutlook(): List<ChargeAt> {
    val tenths = validRuntimeTenths() ?: return emptyList()
    return buildList {
        for (h in listOf(8, 24, 48)) {
            val left = percent * (tenths - 10 * h).coerceAtLeast(0)
            val rounded = (left + tenths / 2) / tenths
            val estimate = when {
                left < 5 * tenths -> rounded.coerceAtMost(4)
                left < 15 * tenths -> rounded.coerceAtMost(14)
                else -> rounded
            }
            add(ChargeAt(h, estimate))
            if (estimate < 5) break
        }
    }
}
