package com.vabugeode.app.data

import com.vabugeode.app.model.Mark

/** A return through completed destinations, not a reconstruction of trails or a route planner.
 * Keep the last destination reached. It is the origin of the return leg. */
internal fun HikeGoalPlan.canReturnVia(start: Mark): Boolean {
    val owner = key ?: return false
    if (recovered || goals.size < 2 || start.id != START_MARK || !start.canNavigate ||
        start.tsUtcMs / 1000 != owner.hike) return false
    return goals.all { goal ->
        goal.reached && goal.markId != START_MARK &&
            distanceM(start.lat!!, start.lon!!, goal.lat, goal.lon) > GOAL_RADIUS_M
    }
}
