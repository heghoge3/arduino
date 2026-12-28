package com.vabugeode.app.data

import kotlin.math.abs
import kotlin.math.roundToLong

internal data class MeetingStop(
    val point: HikeGoal, val fromStartM: Double, val fromEndM: Double,
    val firstSeconds: Long, val secondSeconds: Long,
) {
    val waitSeconds get() = abs(firstSeconds - secondSeconds)
    val meetingSeconds get() = maxOf(firstSeconds, secondSeconds)
}

internal data class MeetingPlan(val options: List<MeetingStop>, val best: Int)

/** Two groups walk along the same plan from opposite ends. Only existing
 * intermediate waypoints are candidates. No synthetic crossing on a straight line. */
internal fun List<GoalLeg>.meetingPlan(firstKmh: Int, secondKmh: Int): MeetingPlan? {
    if (size < 2 || firstKmh !in 2..6 || secondKmh !in 2..6) return null
    var total = 0.0
    for ((i, leg) in withIndex()) {
        if (i > 0 && this[i - 1].to != leg.from) return null
        val distance = leg.direction.metres
        if (!distance.isFinite() || distance < 0 || distance > Math.PI * 6_371_000 + 1) return null
        total += distance
    }
    var walked = 0.0
    val choices = buildList<MeetingStop> {
        for (i in 0 until this@meetingPlan.lastIndex) {
            val leg = this@meetingPlan[i]
            walked += leg.direction.metres
            val remaining = total - walked
            if (minOf(walked, remaining) <= GOAL_RADIUS_M) continue
            add(MeetingStop(leg.to, walked, remaining, (walked * 3.6 / firstKmh).roundToLong(),
                (remaining * 3.6 / secondKmh).roundToLong()))
        }
    }
    val best = choices.indices.minWithOrNull(compareBy({ choices[it].waitSeconds },
        { choices[it].meetingSeconds }, { choices[it].point.id })) ?: return null
    return MeetingPlan(choices, best)
}
