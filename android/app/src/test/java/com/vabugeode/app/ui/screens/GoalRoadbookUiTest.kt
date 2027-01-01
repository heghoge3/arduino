package com.vabugeode.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.data.*
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h720dp-xhdpi")
class GoalRoadbookUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val view = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/screenshots").mkdirs()
        java.io.File("build/screenshots/$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }


    private var located: HikeGoal? = null
    private val route = HikeGoalPlan(HikeGoalKey("demo", 18), listOf(
        HikeGoal(1, 59.91, 30.20, GoalIcon.CIRCLE, name = "Мост"),
        HikeGoal(2, 59.92, 30.24, GoalIcon.DIAMOND, name = "Родник"),
        HikeGoal(3, 59.93, 30.31, GoalIcon.CIRCLE, name = "Лагерь"),
    ))

    private fun show(route: HikeGoalPlan = this.route) {
        compose.setContent { VabuTheme {
            HikeGoalsSheet(route, { _, _ -> }, { _, _ -> }, {},
                null, {}, {}, actions = GoalActions(null, { _, _ -> }, {}, { located = it }, null))
        } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun orderLabelsFollowTheListButEveryActionKeepsTheOriginalPoint() {
        RuntimeEnvironment.setFontScale(1.6f)
        val active = HikeGoal(88, 49.999, 20.001, GoalIcon.CIRCLE, name = "Вид", markId = 43)
        val other = HikeGoal(21, 50.002, 19.998, GoalIcon.DIAMOND, name = "Лагерь", markId = 42)
        val plan = route.copy(goals = listOf(active, other))
        var removed: Int? = null
        var changed: Int? = null
        var undone: Int? = null
        var browse by androidx.compose.runtime.mutableStateOf(false)
        val pins = plan.goals.map {
            com.vabugeode.app.model.Mark(checkNotNull(it.markId), 0,
                com.vabugeode.app.model.MarkType.TEXT, it.name, it.lat, it.lon)
        }
        compose.setContent { VabuTheme {
            HikeGoalsSheet(plan, { _, _ -> }, { _, _ -> }, { removed = it }, 88, { undone = it }, {},
                fix = GoalFix(1000, 50.0, 20.0),
                actions = GoalActions(null, { id, _ -> changed = id }, {}, {}, null),
                picker = MarkSelection(pins, emptyList(), {}, {}, {}, {}),
                browse = browse, onBrowse = { browse = it })
        } }
        capture("goal-lcd-order-large")
        compose.onNodeWithText("Точка 1 добавлена в цели").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Отменить").performScrollTo().performClick()
        assertEquals(88, undone)
        compose.onNodeWithText("Точка 1 · активная").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Метки").performScrollTo().performClick()
        compose.onNodeWithText("В целях · точка 1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("В целях · точка 2").performScrollTo().assertIsDisplayed()
        capture("goal-lcd-marks-large")
        compose.onNodeWithText("Цели").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Действия с точкой 1").performScrollTo().performClick()
        compose.onNodeWithText("Переименовать").performClick()
        compose.onNodeWithText("Название точки 1").assertIsDisplayed()
        compose.onNodeWithText("Сохранить").performClick()
        assertEquals(88, changed)
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Действия с точкой 2").performScrollTo().performClick()
        compose.onNodeWithText("Убрать точку 2").performClick()
        compose.onNodeWithText("Убрать точку 2?").assertIsDisplayed()
        compose.onNodeWithText("Убрать точку").performClick()
        assertEquals(21, removed)
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun onlyDistancesRemainBetweenNeighboursEvenWithoutLiveGps() {
        show()
        compose.onNodeWithText("Между точками").assertDoesNotExist()
        compose.onNodeWithTag("leg-1-2").assertIsDisplayed()
        compose.onNodeWithTag("leg-2-3").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("leg-1-3").assertDoesNotExist()
        capture("goal-legs")
    }

    @Test fun canChangeSymbolAfterMovingAPoint() {
        var order by androidx.compose.runtime.mutableStateOf(route)
        compose.setContent { VabuTheme {
            HikeGoalsSheet(order,
                { id, _ -> order = order.copy(goals = order.goals.sortedByDescending { it.id == id }) },
                { id, icon -> order = order.copy(goals = order.goals.map { if (it.id == id) it.copy(icon = icon) else it }) },
                {}, null, {}, {})
        } }
        compose.onNodeWithContentDescription("Поднять точку 2").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        assertEquals(2, order.goals.first().id)
        compose.onNodeWithContentDescription("Значок точки 1").performClick()
        compose.mainClock.advanceTimeBy(600)
        capture("after-reorder")
        compose.onNodeWithText("Круг").performClick()
        assertEquals(GoalIcon.CIRCLE, order.goals.first().icon)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun incompleteListCannotClaimAllPointsArePassed() {
        RuntimeEnvironment.setFontScale(1.6f)
        val reached = route.goals.first().copy(reached = true)
        val incomplete = route.copy(goals = listOf(reached), recovered = true)
        var picked: Int? = null
        compose.setContent { VabuTheme {
            HikeGoalsSheet(incomplete, { _, _ -> }, { _, _ -> }, {}, null, {}, {},
                actions = GoalActions(null, { _, _ -> }, { picked = it }, {}, null))
        } }
        capture("goal-recovered-passed")
        compose.onNodeWithText("Все точки пройдены").assertDoesNotExist()
        compose.onNodeWithText("Точка 1 · пройдена").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Действия с точкой 1").performScrollTo().performClick()
        compose.onNodeWithText("Пройти ещё раз").assertIsDisplayed().performClick()
        assertEquals(1, picked)
    }

    @Test fun aSinglePointHasNoDistanceRow() {
        show(route.copy(goals = route.goals.take(1)))
        compose.onNodeWithTag("leg-1-2").assertDoesNotExist()
        compose.onNodeWithText("Между точками").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aShortLegFitsTheNarrowScreen() {
        show(route.copy(goals = listOf(route.goals[0], route.goals[1].copy(lat = 59.911, lon = 30.20))))
        compose.onNodeWithText("111 м").performScrollTo().assertIsDisplayed()
        capture("goal-legs-large")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aRecoveredFirstPointCanBeExplicitlySelected() {
        show(route.copy(recovered = true, goals = route.goals.take(1)))
        capture("goal-review-needed")
        compose.onNodeWithContentDescription("Действия с точкой 1").performScrollTo().performClick()
        compose.onNodeWithText("Сделать следующей").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun narrowReordersKeepEachNameArrowsAndDistanceInSequence() {
        RuntimeEnvironment.setFontScale(2f)
        var order by androidx.compose.runtime.mutableStateOf(route)
        compose.setContent { VabuTheme {
            HikeGoalsSheet(order, { id, delta ->
                val goals = order.goals.toMutableList()
                val index = goals.indexOfFirst { it.id == id }
                java.util.Collections.swap(goals, index, index + delta)
                order = order.copy(goals = goals)
            }, { _, _ -> }, {}, null, {}, {})
        } }
        fun checkOrder(ids: String) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(600)
            assertEquals(ids, order.goals.joinToString("") { it.id.toString() })
            val positions = mutableListOf<Float>()
            for ((index, point) in order.goals.withIndex()) {
                if (index > 0) {
                    val previous = order.goals[index - 1]
                    positions += compose.onNodeWithTag("leg-${previous.id}-${point.id}").getUnclippedBoundsInRoot().top.value
                }
                positions += compose.onNodeWithText(point.name).getUnclippedBoundsInRoot().top.value
                val up = compose.onNodeWithContentDescription("Поднять точку ${index + 1}")
                val down = compose.onNodeWithContentDescription("Опустить точку ${index + 1}")
                val line = up.getUnclippedBoundsInRoot().top
                assertEquals(line, down.getUnclippedBoundsInRoot().top)
                positions += line.value
            }
            org.junit.Assert.assertTrue("Goals $ids have tops $positions", positions.zipWithNext().all { (a,b) -> a < b })
        }
        checkOrder("123")
        for ((move, ids) in listOf(2 to "213", 3 to "231", 2 to "321", 3 to "312", 2 to "132", 3 to "123")) {
            compose.onNodeWithContentDescription("Поднять точку $move").performScrollTo().performClick()
            checkOrder(ids)
        }
    }

    private fun returnTrip(label: String, via: Boolean) {
        val start = com.vabugeode.app.model.Mark(START_MARK, 18000L, com.vabugeode.app.model.MarkType.TEXT,
            "Старт", 59.90, 30.18)
        var direct = 0
        var reverse = 0
        var plan by androidx.compose.runtime.mutableStateOf(route.copy(goals = route.goals.map { it.copy(reached = true) }))
        compose.setContent { VabuTheme {
            HikeGoalsSheet(plan, { _, _ -> }, { _, _ -> }, {}, null, {}, {},
                actions = GoalActions({ direct++ }, { _, _ -> }, {}, {}, null,
                    returnOption = ReturnOption(start) { reverse++; plan = route }))
        } }
        fun open() {
            compose.onNodeWithText("К старту").performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("Возврат").performScrollTo().assertIsDisplayed()
        }
        open()
        capture("return-$label")
        compose.onNodeWithText("Через цели").assertIsDisplayed()
        compose.onNodeWithText("Сразу к старту").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад к целям").performClick()
        compose.onNodeWithText("Все точки пройдены").performScrollTo().assertIsDisplayed()
        assertEquals(0, direct + reverse)
        open()
        compose.onNodeWithText("Лагерь").assertIsDisplayed()
        compose.onNodeWithTag("leg-3-2").assertIsDisplayed()
        compose.onNodeWithText("Родник").assertIsDisplayed()
        compose.onNodeWithTag("back-path").performScrollToIndex(3)
        compose.onNodeWithText("Старт").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("leg-1-0").assertExists()
        val name = if (via) "Через цели" else "Сразу к старту"
        compose.onNodeWithText(name).performScrollTo().assertIsDisplayed()
        capture("return-$label-end")
        compose.onNodeWithText(name).performClick()
        assertEquals(if (via) 1 else 0, reverse)
        assertEquals(if (via) 0 else 1, direct)
        if (via) {
            compose.onNodeWithText("Возврат").assertDoesNotExist()
            compose.onNodeWithText("К старту").performScrollTo().performClick()
            assertEquals(1, direct)
        }
    }

    @Test fun previewDoesNotCommitAndOnlyReversesOnConfirmation() = returnTrip("normal", true)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun canStillReturnDirectlyWithLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        returnTrip("large", false)
    }
}
