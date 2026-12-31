package com.vabugeode.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.vabugeode.app.App
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.store.StoreDb
import com.vabugeode.app.ui.theme.VabuTheme
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class LiveMarkRestoreTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val restore by lazy { StateRestorationTester(compose) }
    private fun advance(ms: Long = 650L) = compose.mainClock.advanceTimeBy(ms)
    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(20_000) {
            advance(100)
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            condition()
        }
        advance()
    }
    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
        advance()
    }
    private fun recreate() {
        restore.emulateSavedInstanceStateRestore()
        advance(1200)
    }
    private fun start(): AppViewModel {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("backups", 0).edit().putBoolean("enabled", false).commit()
        app.getSharedPreferences("link", 0).edit().putString("source", "EMULATOR").commit()
        app.getSharedPreferences("app-permissions", 0).edit().putBoolean("initial-request", true).commit()
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        app.getSharedPreferences("emulator-v2", 0).edit().remove("checkpoint").commit()
        app.getSharedPreferences("pocket-eyes", 0).edit().putBoolean("motion", false).commit()
        runBlocking(Dispatchers.IO) { StoreDb.get(app).clearAllTables() }
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        restore.setContent { VabuTheme { App(vm) } }
        compose.runOnIdle { vm.repo.connect() }
        waitFor { vm.repo.lifecycleFresh.value && vm.repo.statusFresh.value && !vm.repo.hikeBusy.value }
        compose.onNodeWithText("Начать поход").performClick()
        waitFor {
            vm.hikeGoals.plan.value.key != null && !vm.repo.hikeBusy.value &&
                vm.repo.status.value?.recording == true && vm.repo.track.value.count { it.src == PositionSource.GPS } >= 3
        }
        compose.onNodeWithText("Карта").performClick()
        advance()
        compose.mainClock.autoAdvance = true
        advance(5000)
        return vm
    }

    private fun openEditor() {
        tap("Метки и цели")
        tap("Новая метка")
        tap("Ввести координаты")
        compose.onNodeWithText("Название (по желанию)").performTextReplacement("Родник")
        compose.onNodeWithText("Широта").performTextReplacement("59,95; 30,32")
        advance()
    }

    @Test fun swappingDoesNotSubmitAndRestoresThePair() {
        val vm = start()
        openEditor()
        val button = "Поменять широту и долготу местами"
        val swap = checkNotNull(compose.onNodeWithContentDescription(button)
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val oldSave = checkNotNull(compose.onNodeWithText("Сохранить на телефоне").performScrollTo()
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { swap(); oldSave() }
        advance()
        recreate()
        assertTrue(vm.hikeGoals.plan.value.savedMarks.isEmpty())
        compose.onNodeWithText("Родник").assertExists()
        tap("Сохранить на телефоне")
        val pin = vm.hikeGoals.plan.value.savedMarks.single()
        assertEquals(30.32, pin.lat)
        assertEquals(59.95, pin.lon)
        assertEquals("Родник", pin.text)
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun restoreFromSettingsThenBackThroughMapQueryAndOriginalTab() {
        val vm = start()
        val key = vm.hikeGoals.plan.value.key
        compose.onNodeWithContentDescription("Настройки").performClick()
        advance()
        compose.onNode(hasSetTextAction()).performTextReplacement("как поставить метку")
        advance()
        compose.onNodeWithText("Метки").performClick()
        advance()
        tap("Новая метка")
        tap("Ввести координаты")
        compose.onNodeWithText("Название (по желанию)").performTextReplacement("Поляна")
        compose.onNodeWithText("Широта").performTextReplacement("59.9801")
        advance()
        recreate()
        compose.onNodeWithText("Поляна").assertExists()
        compose.onNodeWithText("59.9801").assertExists()
        compose.onNodeWithText("Долгота").performTextReplacement("30.4")
        advance()
        tap("Сохранить на телефоне")
        compose.onNodeWithContentDescription("Закрыть точки").performClick()
        advance()
        fun back() {
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            advance()
        }
        back()
        compose.onNodeWithText("как поставить метку").assertIsDisplayed()
        back()
        compose.onNodeWithText("как поставить метку").assertDoesNotExist()
        back()
        compose.onNodeWithText("Карта").assertIsSelected()
        assertEquals(key, vm.hikeGoals.plan.value.key)
        assertEquals("Поляна", vm.hikeGoals.plan.value.savedMarks.single().text)
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun restoreUnsentCoordinatesAndSaveOnlyOnce() {
        val vm = start()
        val key = vm.hikeGoals.plan.value.key
        openEditor()
        recreate()
        compose.onNodeWithText("Родник").assertExists()
        compose.onNodeWithText("59.95").assertExists()
        compose.onNodeWithText("30.32").assertExists()
        assertTrue(vm.hikeGoals.plan.value.savedMarks.isEmpty())
        assertNull(vm.demo.hikeTarget)
        val save = checkNotNull(compose.onNodeWithText("Сохранить на телефоне").performScrollTo()
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { save(); save() }
        advance()
        val mark = vm.hikeGoals.plan.value.savedMarks.single()
        assertEquals(59.95, mark.lat)
        assertEquals(30.32, mark.lon)
        assertEquals("Родник", mark.text)
        assertEquals(key, vm.hikeGoals.plan.value.key)
        assertTrue(vm.hikeGoals.plan.value.goals.isEmpty())
    }

    @Test fun previewFollowsRecordingWithoutMovingThePin() {
        val vm = start()
        openEditor()
        compose.onNodeWithText("По прямой", substring = true).assertExists()
        compose.runOnIdle { vm.repo.setRecording(false) }
        waitFor { vm.repo.status.value?.recording == false }
        compose.onNodeWithText("По прямой", substring = true).assertDoesNotExist()
        compose.onNodeWithText("59.95").assertExists()
        compose.onNodeWithText("30.32").assertExists()
        compose.onNodeWithText("Сохранить на телефоне").assertIsEnabled()
        assertTrue(vm.hikeGoals.plan.value.savedMarks.isEmpty())
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun aButtonFromADisposedEditorCannotSaveTheDraft() {
        val vm = start()
        openEditor()
        val stale = checkNotNull(compose.onNodeWithText("Сохранить на телефоне").performScrollTo()
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        recreate()
        compose.runOnIdle { stale() }
        advance()
        assertTrue("A disposed editor wrote a mark", vm.hikeGoals.plan.value.savedMarks.isEmpty())
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun anEarlierCoordinateSubmissionCannotSaveAnOutdatedPoint() {
        val vm = start()
        openEditor()
        val stale = checkNotNull(compose.onNodeWithText("Сохранить на телефоне").performScrollTo()
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val edit = checkNotNull(compose.onNodeWithText("Долгота")
            .fetchSemanticsNode().config[SemanticsActions.SetText].action)
        compose.runOnIdle {
            assertTrue(edit(androidx.compose.ui.text.AnnotatedString("35.7777")))
            stale()
        }
        advance()
        assertTrue("An old button committed stale coordinates", vm.hikeGoals.plan.value.savedMarks.isEmpty())
        recreate()
        compose.onNodeWithText("35.7777").assertExists()
        tap("Сохранить на телефоне")
        assertEquals(35.7777, vm.hikeGoals.plan.value.savedMarks.single().lon)
    }

    @Test fun resumePickingOnTheMapThenGoBackWithoutWriting() {
        val vm = start()
        tap("Метки и цели")
        tap("Новая метка")
        tap("Выбрать на карте")
        recreate()
        compose.onNodeWithText("Отменить выбор").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        advance()
        compose.onNodeWithText("Ввести координаты").assertIsDisplayed()
        assertTrue(vm.hikeGoals.plan.value.savedMarks.isEmpty())
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun restoreChoiceOrderBeforeSingleExplicitSubmission() {
        val vm = start()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        compose.runOnIdle {
            vm.hikeGoals.saveMark(key, 60.151, 30.015, "Мост")
            vm.hikeGoals.saveMark(key, 60.152, 30.025, "Родник")
        }
        tap("Метки и цели")
        tap("Родник")
        tap("Мост")
        recreate()
        compose.onNodeWithText("Родник").assertIsOn().assert(hasContentDescription("Порядок выбора: 1"))
        compose.onNodeWithText("Мост").assertIsOn().assert(hasContentDescription("Порядок выбора: 2"))
        assertTrue(vm.hikeGoals.plan.value.goals.isEmpty())
        assertNull(vm.demo.hikeTarget)
        tap("В цели · 2")
        waitFor { vm.demo.hikeTarget == 60.152 to 30.025 && !vm.repo.settingBusy.value }
        assertEquals(listOf("Родник", "Мост"), vm.hikeGoals.plan.value.goals.map { it.name })
    }

    @Test fun anOldButtonCannotActivateAnEarlierSelectionAfterRestore() {
        val vm = start()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        compose.runOnIdle { vm.hikeGoals.saveMark(key, 60.151, 30.015, "Мост") }
        tap("Метки и цели")
        tap("Мост")
        val stale = checkNotNull(compose.onNodeWithText("Выбрать целью").performScrollTo()
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        recreate()
        compose.runOnIdle { stale() }
        advance()
        assertTrue("A disposed button changed navigation", vm.hikeGoals.plan.value.goals.isEmpty())
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun replacingAMarkWithTheSameIdNeverRedirectsAChoice() {
        val vm = start()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        val old = compose.runOnIdle { checkNotNull(vm.hikeGoals.saveMark(key, 60.151, 30.015, "Мост")) }
        tap("Метки и цели")
        tap("Мост")
        compose.runOnIdle {
            vm.hikeGoals.deleteMark(key, old)
            val replacement = checkNotNull(vm.hikeGoals.saveMark(key, 60.151, 30.025, "Мост"))
            assertEquals(old.id, replacement.id)
        }
        recreate()
        compose.onNodeWithText("Мост").assertIsOff()
        assertTrue(vm.hikeGoals.plan.value.goals.isEmpty())
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun restoreBearingFromStart() {
        val vm = start()
        tap("Метки и цели")
        tap("Новая метка")
        tap("Азимут и расстояние")
        compose.onNode(hasAnyAncestor(isDialog()) and hasText("Старт", substring = true)).performScrollTo().performClick()
        advance()
        compose.onNodeWithText("Азимут, °").performTextReplacement("150")
        compose.onNodeWithText("Расстояние, м").performTextReplacement("800")
        advance()
        recreate()
        compose.onNodeWithText("150").assertExists()
        compose.onNodeWithText("800").assertExists()
        tap("Проверить точку")
        tap("Сохранить на телефоне")
        val point = vm.hikeGoals.plan.value.savedMarks.single()
        val first = vm.repo.track.value.first { it.src == PositionSource.GPS }
        assertEquals(800.0, com.vabugeode.app.data.distanceM(first.lat, first.lon, point.lat!!, point.lon!!), 0.02)
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun restoreManualBearingOriginBeforeAndAfterProjection() {
        val vm = start()
        tap("Метки и цели")
        tap("Новая метка")
        tap("Азимут и расстояние")
        tap("Другие координаты")
        compose.onNodeWithText("Широта").performTextReplacement("59.9801")
        compose.onNodeWithText("Долгота").performTextReplacement("30.4")
        advance()
        recreate()
        compose.onNodeWithText("59.9801").assertExists()
        compose.onNodeWithText("30.4").assertExists()
        tap("Задать азимут")
        compose.onNodeWithText("Азимут, °").performTextReplacement("150")
        compose.onNodeWithText("Расстояние, м").performTextReplacement("800")
        advance()
        recreate()
        tap("Проверить точку")
        tap("Сохранить на телефоне")
        val point = vm.hikeGoals.plan.value.savedMarks.single()
        assertEquals(800.0, com.vabugeode.app.data.distanceM(59.9801, 30.4, point.lat!!, point.lon!!), 0.02)
        assertNull(vm.demo.hikeTarget)
    }

    @Test fun resumeTheOriginalSampleOnALongerTrackButDropACorrectedSample() {
        val point = com.vabugeode.app.model.TrackPoint(
            123_000L, 60.15, 30.05, 127.0, 9, 1.2, 4.0, false, 0, null, null,
            11.0, 10.5, 65.0, 1012.0, 127.0, 3.9, 15.0, 70, 5, 0.0, PositionSource.GPS, null,
        )
        val next = point.copy(tsUtcMs = 125_000L, lon = 30.07)
        val track = androidx.compose.runtime.mutableStateOf(listOf(point, next))
        val previews = mutableListOf<Pair<Double, Double>>()
        restore.setContent {
            VabuTheme {
                com.vabugeode.app.ui.screens.NewRouteMark(
                    emptyList(), emptyList(), null, track.value, null, {}, {}, {},
                ) { a, b, _ -> previews += a to b }
            }
        }
        advance()
        tap("Из трека")
        compose.onNodeWithContentDescription("Предыдущий замер").performClick()
        advance()
        compose.runOnIdle { track.value = listOf(point.copy(tsUtcMs = 121_000L), point, next) }
        recreate()
        tap("Проверить точку")
        assertEquals(listOf(point.lat to point.lon), previews)
        compose.runOnIdle { track.value = listOf(point.copy(lat = 62.001), next) }
        recreate()
        compose.onNodeWithText("Проверить точку").assertDoesNotExist()
        compose.onNodeWithText("Выбрать на карте").assertIsDisplayed()
        assertEquals(1, previews.size)
        tap("Из трека")
        compose.runOnIdle { track.value = emptyList() }
        recreate()
        compose.onNodeWithText("Из трека").assertDoesNotExist()
        assertEquals(1, previews.size)
    }
}
