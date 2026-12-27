package com.vabugeode.app.data

import org.junit.Assert.*
import org.junit.Test

class GoalLegsTest {
    private fun point(i: Int, x: Double, y: Double, done: Boolean = false) = HikeGoal(i, x, y, GoalIcon.CIRCLE, done)
    @Test fun usesOrderNotIdsAndSkipsVisitedPoints() {
        val plan = HikeGoalPlan(goals = listOf(point(5, 0.0, 0.0), point(4, 7.0, 33.0, true),
            point(2, 0.0, 1.0), point(1, 1.0, 1.0)))
        val legs = plan.legs(false)!!
        assertEquals(listOf(2, 1), legs.map { it.to.id })
        assertEquals(listOf(90, 0), legs.map { it.direction.trueBearing })
        assertEquals(222390.0, legs.sumOf { it.direction.metres }, 1.0)
        assertEquals(listOf(180, 270), plan.legs(true)!!.map { it.direction.trueBearing })
        assertEquals(5, plan.activeId)
    }
    @Test fun highLatitudeInitialBearingsAreRecomputed() {
        val plan = HikeGoalPlan(goals = listOf(point(1, 70.0, -45.0), point(2, 70.0, 45.0)))
        assertEquals(47, plan.legs(false)!!.single().direction.trueBearing)
        assertEquals(313, plan.legs(true)!!.single().direction.trueBearing)
    }
    @Test fun crossesDateLineAndSuppressesMeaninglessHeadings() {
        val a = point(1, 0.0, 179.999)
        val b = point(2, 0.0, -179.999)
        val plan = HikeGoalPlan(goals = listOf(a, b, b.copy(id = 3)))
        assertEquals(222.39, plan.legs(false)!!.first().direction.metres, .01)
        assertNull(plan.legs(true)!!.first().direction.trueBearing)
        assertNull(plan.copy(goals = listOf(a, b.copy(lon = Double.NaN))).legs(false))
        assertTrue(HikeGoalPlan().legs(false)!!.isEmpty())
    }
}
