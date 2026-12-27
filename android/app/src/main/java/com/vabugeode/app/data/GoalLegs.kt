package com.vabugeode.app.data

internal data class GoalLeg(val from: HikeGoal, val to: HikeGoal, val direction: GoalDirection)

// Use the pending route in its displayed order. A return bearing is a new
// initial bearing, not necessarily the outbound bearing plus 180 degrees.
internal fun HikeGoalPlan.legs(back: Boolean): List<GoalLeg>? {
    val pending = goals.filterNot { it.reached }
    val ordered = if (back) pending.asReversed() else pending
    return ordered.zipWithNext { from, to ->
        val course = directionBetween(from.lat, from.lon, to.lat, to.lon) ?: return null
        GoalLeg(from, to, course)
    }
}
