package com.vabugeode.app.ui

import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipe
import com.vabugeode.app.ui.screens.climates
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import com.vabugeode.app.App
import com.vabugeode.app.data.ActivitySample
import com.vabugeode.app.data.OfflineMap
import com.vabugeode.app.data.AltitudeReview
import com.vabugeode.app.data.HikeReview
import com.vabugeode.app.data.GoalIcon
import com.vabugeode.app.data.HikeGoalKey
import com.vabugeode.app.data.toTrackPoint
import com.vabugeode.app.data.trackKm
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.demo.EmulatorStorage
import com.vabugeode.app.astro.SunSchedule
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.ui.screens.GlassLight
import com.vabugeode.app.ui.screens.glassScene
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.model.BatteryLoad
import com.vabugeode.app.model.ForecastState
import com.vabugeode.app.protocol.BeaconMsg
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.PointAltitude
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.store.HikeStateRow
import com.vabugeode.app.store.HikeRow
import com.vabugeode.app.store.PointRow
import com.vabugeode.app.store.StoreDb
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.ui.screens.ChartsBody
import com.vabugeode.app.ui.screens.ConnectionIntro
import com.vabugeode.app.ui.screens.PaceHistory
import com.vabugeode.app.ui.screens.WeatherPanel
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.DataInputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.math.sin

/** Снимки экранов в PNG. Геометрия воспроизведения рисуется без нативной подложки MapLibre. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h1500dp-xhdpi")
class ScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String, withDialog: Boolean = false) {
        // Симулятор тикает постоянно — время двигаем вручную, иначе тест не дождётся «тишины»
        compose.mainClock.advanceTimeBy(1_000)
        // Корутины viewModelScope живут на главном потоке Robolectric — двигаем и его время (подключение, синхронизация)
        ShadowLooper.idleMainLooper(6, TimeUnit.SECONDS)
        compose.mainClock.advanceTimeBy(500)
        capture(name, withDialog)
    }

    private fun capture(name: String, withDialog: Boolean = false, withMenu: Boolean = false) {
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread {
            val canvas = Canvas(bmp)
            view.draw(canvas)
            if (withDialog || withMenu) {
                val dialogView = if (withMenu) {
                    android.view.inspector.WindowInspector.getGlobalWindowViews().last { it !== view && it.isShown }
                } else checkNotNull(ShadowDialog.getLatestDialog().window).decorView
                val base = IntArray(2).also(view::getLocationOnScreen)
                val dialog = IntArray(2).also(dialogView::getLocationOnScreen)
                canvas.translate((dialog[0] - base[0]).toFloat(), (dialog[1] - base[1]).toFloat())
                dialogView.draw(canvas)
            }
        }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun firmwareOfferCanBeDeferredAndNeedsApprovalForEachDevice() {
        val vectors = File("../../docs/ota-vectors.txt").readLines()
        val sample = com.vabugeode.app.protocol.OtaWire.decode(
            vectors[3].chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val caps = sample.copy(metadata = sample.metadata.copyOf().also { it[9] = 3; it[16] = 39; it[22] = 39 })
        val state = androidx.compose.runtime.mutableStateOf(com.vabugeode.app.ota.OtaUi(
            canUpdate = true, caps = caps, offer = true, target = "0.1.40"))
        val allowed = androidx.compose.runtime.mutableStateOf(false)
        var calls = 0
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    com.vabugeode.app.ui.screens.UpdateOffer(state.value, allowed.value) { approved ->
                        calls++
                        org.junit.Assert.assertEquals("second", approved.caps?.deviceId)
                        state.value = approved.copy(busy = true, canUpdate = false, offer = false,
                            progress = 43, text = "Передача прошивки")
                    }
                }
            }
        }
        compose.onNodeWithText("Обновить").assertDoesNotExist()
        compose.runOnIdle { allowed.value = true }
        compose.onNodeWithText("Обновить").assertIsDisplayed()
        capture("firmware-offer", withDialog = true)
        compose.onNodeWithText("Позже").performClick()
        compose.runOnIdle { allowed.value = false }
        compose.runOnIdle { allowed.value = true }
        compose.onNodeWithText("Обновить").assertDoesNotExist()
        org.junit.Assert.assertEquals(0, calls)
        compose.runOnIdle { state.value = state.value.copy(caps = caps.copy(deviceId = "second")) }
        compose.onNodeWithText("Обновить").performClick()
        compose.onNodeWithText("Передано 43%").assertIsDisplayed()
        org.junit.Assert.assertEquals(1, calls)
        compose.runOnIdle { state.value = state.value.copy(busy = false, text = "Проверка завершена") }
        compose.onNodeWithText("Закрыть").performClick()
        compose.onNodeWithText("Передано 43%").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun undoTargetsOnlyThePointJustAddedOnPhone() {
        val key = HikeGoalKey("test", 42)
        val points = com.vabugeode.app.data.HikeGoals(RuntimeEnvironment.getApplication().getSharedPreferences("test-goals", 0))
        points.select(key)
        points.add(key, 60.101, 30.502, GoalIcon.CIRCLE)
        points.add(key, 60.108, 30.507, GoalIcon.DIAMOND)
        val initialPlan = points.plan.value
        compose.setContent {
            VabuTheme {
                com.vabugeode.app.ui.screens.HikeGoalsSheet(
                    initialPlan, onMove = { _, _ -> },
                    onChangeIcon = { _, _ -> }, onRemove = {}, addedGoal = 2,
                    onUndo = { points.remove(key, it) }, onClose = {},
                )
            }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Точка 2 добавлена в цели").assertIsDisplayed()
        capture("tabs-goal-undo", withDialog = true)
        compose.onNodeWithText("Отменить").performClick()
        org.junit.Assert.assertEquals(listOf(1), points.plan.value.goals.map { it.id })
    }

    @Test
    fun offlineLayerRemovalRequiresConfirmation() {
        val ctx = RuntimeEnvironment.getApplication()
        val maps = File(ctx.filesDir, "maps").apply { mkdirs() }
        OfflineMap.Kind.entries.forEach { kind ->
            val header = ByteArray(100)
            "PMTiles".toByteArray().copyInto(header)
            header[7] = 3
            header[99] = if (kind == OfflineMap.Kind.SCHEME) 1 else 2
            File(maps, kind.fileName).writeBytes(header)
        }
        OfflineMap.refresh(ctx)
        compose.setContent { VabuTheme { com.vabugeode.app.ui.screens.OfflineMapsPanel() } }
        compose.onAllNodesWithText("Удалить")[0].performClick()
        compose.onNodeWithText("Удалить слой «Схема»?").assertIsDisplayed()
        compose.onNodeWithText("Отмена").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertTrue(OfflineMap.available(ctx, OfflineMap.Kind.SCHEME))
        compose.onAllNodesWithText("Удалить")[0].performClick()
        compose.onNodeWithText("Удалить копию").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertFalse(OfflineMap.available(ctx, OfflineMap.Kind.SCHEME))
        org.junit.Assert.assertTrue(OfflineMap.available(ctx, OfflineMap.Kind.SATELLITE))
    }

    @Test
    fun compositionReplacementDoesNotStopAVisibleWindow() {
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        val mounted = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent { if (mounted.value) VabuTheme { App(vm) } }
        compose.runOnIdle { mounted.value = false }
        compose.waitForIdle()
        org.junit.Assert.assertTrue(vm.repo.appVisible.value)
        compose.runOnIdle { mounted.value = true }
        compose.waitForIdle()
        // A second registration must still produce exactly one background transition.
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        org.junit.Assert.assertFalse(vm.repo.appVisible.value)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        org.junit.Assert.assertTrue(vm.repo.appVisible.value)
    }

    @Before
    fun moscowTime() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Moscow"))
        // Demo screenshots choose their fixture explicitly; a fresh install now uses the real gadget.
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("link", 0).edit().putString("source", "EMULATOR").commit()
        RuntimeEnvironment.getApplication().getSharedPreferences("app-permissions", 0)
            .edit().putBoolean("initial-request", true).commit()
        val today = LocalDate.now()
        // Пример прогноза — чтобы на снимке было окошко погоды (в тесте интернета нет)
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("weather", 0).edit()
            .putString(
                "json",
                """{"daily":{"time":["$today","${today.plusDays(1)}","${today.plusDays(2)}","${today.plusDays(3)}"],""" +
                    """"weather_code":[3,61,2,0],"temperature_2m_max":[4.2,2.1,6.0,8.1],"temperature_2m_min":[-1.4,-3.0,1.0,3.0],""" +
                    """"precipitation_probability_max":[10,70,25,0],"wind_speed_10m_max":[4.0,7.5,5.5,2.0]}}""",
            )
            .putLong("at", System.currentTimeMillis()).putLong("location_at", System.currentTimeMillis())
            .putString("place", "Санкт-Петербург").commit()
    }

    @Test
    fun weatherUsesLastUpdateWhenLocationIsUnavailable() {
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        vm.weatherUpdates.state.value = com.vabugeode.app.data.WeatherUpdates.State.NO_LOCATION
        compose.setContent { VabuTheme { WeatherPanel(vm) } }
        compose.onNodeWithText("Нет свежей позиции", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Санкт-Петербург · обн.", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Обновить прогноз").assertIsEnabled()
        compose.runOnIdle { vm.weatherUpdates.state.value = com.vabugeode.app.data.WeatherUpdates.State.UPDATING }
        compose.onNodeWithText("обновляем…", substring = true).assertIsDisplayed()
    }

    @Test
    fun expiredWeatherDoesNotLookCurrent() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("weather", 0).edit().putString(
            "json",
            """{"daily":{"time":["2020-01-03"],"weather_code":[3],"temperature_2m_max":[4.2],
                "temperature_2m_min":[-1.4],"precipitation_probability_max":[10],"wind_speed_10m_max":[null]}}""",
        ).commit()
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { WeatherPanel(vm) } }
        compose.onNodeWithText("Прогноз устарел").assertIsDisplayed().performClick()
        compose.onNodeWithText("Нет актуального прогноза").assertIsDisplayed()
        compose.onNodeWithText("Осадки 10%").assertDoesNotExist()
        capture("home-forecast-expired")
        compose.onNodeWithText("Сегодня", ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun weatherRefreshAsksOnlyForApproximateLocationOnTap() {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { WeatherPanel(vm) } }
        val activity = Shadows.shadowOf(compose.activity)
        org.junit.Assert.assertNull(activity.lastRequestedPermission)
        compose.onNodeWithContentDescription("Обновить прогноз").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(setOf(Manifest.permission.ACCESS_COARSE_LOCATION),
            activity.lastRequestedPermission.requestedPermissions.toSet())
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun cityUsesFullCardWidthAtDoubleScale() {
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)
            ) {
                VabuTheme { Column(Modifier.fillMaxSize().padding(16.dp)) { WeatherPanel(vm) } }
            }
        }
        val place = compose.onNodeWithText("Санкт-Петербург", useUnmergedTree = true).assertIsDisplayed()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        place.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        capture("weather-city-narrow")
        val layout = layouts.single()
        org.junit.Assert.assertEquals(1, layout.lineCount)
        org.junit.Assert.assertEquals("Санкт-Петербург".length, layout.getLineEnd(0, visibleEnd = true))
        org.junit.Assert.assertFalse(layout.isLineEllipsized(0))
        compose.onNodeWithTag("home-forecast").performClick()
        compose.onNodeWithText("Дождь").assertIsDisplayed()
        place.assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun narrowForecastKeepsFourDaysAndLongPlaceVisible() {
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        val forecast = checkNotNull(vm.weather.value)
        val place = "Петропавловск-Камчатский"
        vm.weather.value = forecast.copy(place = place, fetchedMs = forecast.fetchedMs - 86_400_000L)
        compose.setContent { VabuTheme { WeatherPanel(vm) } }
        compose.onNodeWithText(place).assertIsDisplayed()
        compose.onNodeWithText("Дождь").assertDoesNotExist()
        compose.onNodeWithTag("home-forecast").performClick()
        compose.onNodeWithText("Переменная облачность").assertIsDisplayed()
        compose.onNodeWithText("Дождь").assertIsDisplayed()
        val first = compose.onNodeWithText("Осадки 10%").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithText("Дождь").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(first.bottom <= second.top)
        compose.onNodeWithText("Осадки 70%").assertIsDisplayed()
        compose.onNodeWithText("Ветер до 8 м/с").assertIsDisplayed()
        compose.onNodeWithText("Осадки 0%").assertIsDisplayed()
        compose.onNodeWithText("Сегодня").assertIsDisplayed()
        compose.onNodeWithText("Завтра").assertIsDisplayed()
        compose.onNodeWithText("По месту телефона", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Для эффектов погоды", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Обновить прогноз").assertIsEnabled()
        capture("weather-long-place")
        compose.onNodeWithText(place).performTouchInput { click() }
        compose.onNodeWithText("Осадки 70%").assertDoesNotExist()
        compose.runOnIdle {
            vm.weather.value = forecast.copy(locationMs = forecast.fetchedMs - 3_601_000L,
                days = listOf(forecast.days.first().copy(windMaxMs = Double.NaN)))
        }
        compose.onNodeWithText("Прогноз для последнего места").assertIsDisplayed().performClick()
        compose.onNodeWithText("Ветер —").assertIsDisplayed()
    }

    @Test
    fun screens() {
        val app = RuntimeEnvironment.getApplication()
        runBlocking(Dispatchers.IO) { StoreDb.get(app).clearAllTables() }
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", false).commit()
        app.getSharedPreferences("hike-numbers", 0).edit().clear().commit()
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val zone = ZoneId.systemDefault()
        val start = LocalDateTime.parse("2026-11-13T09:53").atZone(zone).toEpochSecond()
        val end = LocalDateTime.parse("2026-11-24T15:13").atZone(zone).toEpochSecond()
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 20, live = false)
        val point = demo.recorded().first.first()
        val dao = StoreDb.get(RuntimeEnvironment.getApplication()).dao()
        runBlocking(Dispatchers.IO) {
            dao.putPoints(listOf(start, end).map { ts ->
                PointRow("test-gadget", start, ts, Codec.encode(point.copy(timeUtc = ts)))
            })
            val ended = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, start, end + 300, 0)
            dao.putHikeState(HikeStateRow("test-gadget", start, ended.revision, Codec.encode(ended)))
        }
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        compose.setContent { VabuTheme { App(vm) } }
        shot("1_home")
        compose.onNodeWithText("ПОЛИМЕР").assertExists()
        compose.onNodeWithText("Главная").assertIsSelected()
        val weatherPrefs = RuntimeEnvironment.getApplication().getSharedPreferences("weather", 0)
        val named = vm.weather.value
        compose.onNodeWithText("Санкт-Петербург").assertExists()
        val coordinates = "59.934, 30.335"
        check(weatherPrefs.edit().putString("place", coordinates).commit())
        compose.runOnIdle { vm.weather.value = com.vabugeode.app.data.Weather.cached(RuntimeEnvironment.getApplication()) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(coordinates).assertDoesNotExist()
        compose.onNodeWithText("Место прогноза не определено").assertExists()
        check(weatherPrefs.edit().putString("place", "Санкт-Петербург").commit())
        compose.runOnIdle { vm.weather.value = named }
        compose.onNodeWithText("Графики").performClick()
        compose.runOnIdle {
            vm.repo.lifecycle.value = HikeStateMsg(HikeStateMsg.IDLE, HikeStateMsg.SNAPSHOT, 1, 0, 0, 0)
            vm.repo.lifecycleFresh.value = true
        }
        shot("2_charts")
        compose.onNodeWithText("Графики").assertIsSelected()
        compose.onNodeWithText("Поход не начат").assertExists()
        compose.onNodeWithText("Прошлые походы").assertDoesNotExist()
        compose.onNodeWithText("Карта").performClick()
        shot("3_live_map")
        val map = compose.onNodeWithTag("map-viewport")
        val readout = compose.onNodeWithTag("live-map-readings")
        val mapBounds = map.fetchSemanticsNode().boundsInRoot
        val readoutBounds = readout.fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("The map continues behind the whole readout",
            mapBounds.top < readoutBounds.top && mapBounds.bottom >= readoutBounds.bottom)
        compose.onNodeWithText("Скорость", ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("Точка трека").assertIsDisplayed()
        compose.onNodeWithText("Последняя позиция").assertIsDisplayed()
        for (label in listOf("Старт", "Точка трека", "Стоянка", "Участок без GPS")) {
            compose.onNodeWithText(label, substring = true).assertExists()
        }
        compose.onNodeWithText("Метки похода", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Точки").assertDoesNotExist()
        goalsHeading().assertDoesNotExist()
        compose.onNodeWithText("Походы").performClick()
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithTag("map-viewport").assertDoesNotExist()
        // Room читает в своих потоках — ждём настоящее время, пока список не появится
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            vm.hikes.value.orEmpty().count { it.demo } >= 2
        }
        shot("8_hikes")
        compose.onNodeWithText("Мои походы").assertIsDisplayed()
        compose.onNodeWithText("0").assertIsDisplayed()
        compose.onNodeWithText("Без трека").assertIsDisplayed()
        compose.onNodeWithText("Последний замер").assertDoesNotExist()
        compose.onNodeWithText("Добавить в статистику").assertDoesNotExist()
        compose.onNodeWithText("Поход 2").assertDoesNotExist()
        compose.onNodeWithText("Демо-походы").performClick()
        shot("8_hikes_expanded")
        compose.onNodeWithText("Поход 2").assertIsDisplayed()
        compose.onNodeWithText("Демо-походы").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Поход 2").assertDoesNotExist()
        compose.onNodeWithText("Поход 1").performClick()
        repeat(50) {
            Thread.sleep(100)
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
        }
        shot("9_hike_detail")
        compose.onNodeWithText("Поход 1").assertExists()
        compose.onNodeWithText("13–24 ноября 2026").assertIsDisplayed()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Сведения о записи").assertDoesNotExist()
        compose.onNodeWithText("Добавить заметку").assertDoesNotExist()
        compose.onNodeWithContentDescription("Добавить фото").assertDoesNotExist()
        compose.onNodeWithText("Открытка").assertDoesNotExist()
        compose.onNodeWithText("CapCut", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Добавить в статистику").assertDoesNotExist()
        val rename = compose.onNodeWithContentDescription("Действия с походом")
        compose.mainClock.autoAdvance = true
        rename.performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Переименовать поход").performClick()
        shot("hike-title-rename-dialog", withDialog = true)
        compose.onNodeWithText("Название похода").assertIsDisplayed()
        val longName = "Прогулка у озера и вдоль северного берега"
        val setName = checkNotNull(compose.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsActions.SetText].action)
        val saveName = checkNotNull(compose.onNodeWithText("Сохранить").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnUiThread {
            check(setName(AnnotatedString(longName)))
            check(saveName())
        }
        compose.waitUntil(5_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodesWithText(longName).fetchSemanticsNodes().isNotEmpty()
        }
        rename.assertIsDisplayed()
        capture("hike-title-rename-long")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Назад к походам").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Мои походы").assertExists()
        compose.onNodeWithText(longName).assertExists()
        compose.onNodeWithText("13 ноября 2026").assertExists()
        compose.onNodeWithText("Устройство").performClick()
        shot("4_device")
        compose.onNodeWithText("Уведомления — сводка и предупреждения при фоновом наблюдении.").assertDoesNotExist()
        compose.onNodeWithText("Открыть настройки").assertDoesNotExist()
        compose.onNodeWithText("ПОЛИМЕР V2 (эмулятор)").assertExists()
        compose.onNodeWithText("Потеряно STATUS").assertDoesNotExist()
        compose.onNodeWithText("Диагностика →").performClick()
        shot("device-diagnostics")
        compose.onNodeWithText("Все датчики ·", substring = true).assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Свернуть датчики").assertExists()
        capture("device-all-checks")
        compose.onNodeWithText("Потеряно STATUS").assertExists()
        compose.onNodeWithText("Открыть").performClick()
        repeat(30) {
            Thread.sleep(100)
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
        }
        shot("10_log")
        compose.onNodeWithContentDescription("Назад к диагностике").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Свернуть датчики").assertExists()
        compose.onNodeWithContentDescription("Назад к устройству").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithContentDescription("Настройки").performClick()
        shot("5_settings")
        compose.onNodeWithText("Оформление и отклик").performScrollTo().performClick()
        shot("preferences")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun markDialogKeepsOverlongInputAndCountsBytes() {
        var sent: String? = null
        compose.setContent {
            VabuTheme { com.vabugeode.app.ui.screens.MarkTextDialog({}) { sent = it } }
        }
        val submit = compose.onNodeWithText("Поставить")
        val input = compose.onNode(hasSetTextAction())
        submit.assertIsNotEnabled()
        val overflow = "я".repeat(29) + "!🌲"
        input.performTextReplacement(overflow)
        compose.onNodeWithText(overflow).assertExists()
        compose.onNodeWithText("Превышен лимит · 63/60 байт", substring = true).assertIsDisplayed()
        submit.assertIsNotEnabled()
        val exact = "я".repeat(28) + "🌲"
        input.performTextReplacement(exact)
        compose.onNodeWithText("Осталось 0 из 60 байт").assertIsDisplayed()
        submit.assertIsEnabled().performClick()
        org.junit.Assert.assertEquals(exact, sent)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun firstOpenRestoresAndReadsLocalHikeWithoutBluetooth() {
        val app = RuntimeEnvironment.getApplication()
        runBlocking(Dispatchers.IO) { StoreDb.get(app).clearAllTables() }
        app.getSharedPreferences("link", 0).edit().clear().commit()
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION)
        android.provider.Settings.Global.putInt(app.contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 1)
        val title = "Пробный маршрут"
        val copy = File(app.cacheDir, "test.polymer")
        val source = androidx.room.Room.inMemoryDatabaseBuilder(app, StoreDb::class.java)
            .allowMainThreadQueries().build()
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 10, live = false)
        val points = demo.recorded().first
        val start = demo.hikeStartUtcSec
        runBlocking(Dispatchers.IO) {
            source.dao().putPoints(points.map { PointRow("test", start, it.timeUtc, Codec.encode(it)) })
            source.dao().putHike(HikeRow("test", start, title))
            com.vabugeode.app.backup.HikeSnapshot(app, source).save(copy)
        }
        source.close()
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.onNodeWithText("Включите ПОЛИМЕР").assertIsDisplayed()
        compose.onNodeWithText("Разрешите поиск устройств").assertDoesNotExist()
        compose.onNodeWithContentDescription("Перейти к подключению").performClick()
        compose.onNodeWithText("Разрешите поиск устройств").assertIsDisplayed()
        val entry = compose.onNodeWithContentDescription("Походы и копии без прибора")
        entry.assertIsDisplayed()
        capture("first-archive-entry")
        entry.performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            vm.hikes.value != null
        }
        compose.mainClock.advanceTimeBy(500)
        org.junit.Assert.assertTrue(vm.hikes.value.orEmpty().isEmpty())
        compose.onNodeWithText("Восстановить из файла").assertIsDisplayed().performClick()
        val activity = Shadows.shadowOf(compose.activity)
        val cancelled = activity.nextStartedActivityForResult
        compose.runOnUiThread {
            activity.receiveResult(cancelled.intent, android.app.Activity.RESULT_CANCELED, null)
        }
        compose.onNodeWithText("Восстановить походы?").assertDoesNotExist()
        compose.onNodeWithText("Восстановить из файла").performClick()
        val request = activity.nextStartedActivityForResult
        org.junit.Assert.assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, request.intent.action)
        val uri = android.net.Uri.parse("content://test.documents/archive.polymer")
        Shadows.shadowOf(app.contentResolver).registerInputStream(uri, copy.readBytes().inputStream())
        compose.runOnUiThread {
            activity.receiveResult(request.intent, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
        }
        compose.onNodeWithText("Восстановить походы?").assertIsDisplayed()
        compose.onNodeWithText("Восстановить").performClick()
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            vm.hikes.value?.singleOrNull()?.name == title
        }
        compose.mainClock.advanceTimeBy(500)
        org.junit.Assert.assertEquals(points.size, vm.hikes.value!!.single().points)
        org.junit.Assert.assertEquals("restored:test", vm.hikes.value!!.single().device)
        org.junit.Assert.assertNull(vm.link.selectedId.value)
        org.junit.Assert.assertEquals(com.vabugeode.app.data.Source.GADGET, vm.link.source.value)
        org.junit.Assert.assertEquals(LinkState.DISCONNECTED, vm.repo.link.value)
        capture("first-archive-restored")
        compose.onNodeWithText(title).performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Назад к походам").performClick()
        compose.onNodeWithContentDescription("К подключению").performClick()
        compose.onNodeWithTag("first-connection").assertIsDisplayed()
    }

    @Test
    fun firstOpenRequestsScanPermissionsOnlyAfterContinue() {
        val app = RuntimeEnvironment.getApplication()
        val permissions = arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        app.getSharedPreferences("link", 0).edit().clear().commit()
        app.getSharedPreferences("app-permissions", 0).edit().clear().commit()
        Shadows.shadowOf(app).denyPermissions(*permissions)
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }

        compose.onNodeWithTag("first-connection").assertIsDisplayed()
        compose.onNodeWithText("Главная").assertDoesNotExist()
        val activity = Shadows.shadowOf(compose.activity)
        org.junit.Assert.assertNull(activity.lastRequestedPermission)
        compose.onNodeWithContentDescription("Перейти к подключению").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(permissions.take(2).toSet(), activity.lastRequestedPermission.requestedPermissions.toSet())
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun firstConnectionHasOneActionAndWaitsForFreshData() {
        val app = RuntimeEnvironment.getApplication()
        GZIPInputStream(app.assets.open("polimer/model.plm")).use { model ->
            val header = ByteArray(4).also { DataInputStream(model).readFully(it) }
            org.junit.Assert.assertArrayEquals("PLM1".encodeToByteArray(), header)
        }
        val lcd = android.graphics.BitmapFactory.decodeResource(app.resources, com.vabugeode.app.R.drawable.polimer_lcd)
        org.junit.Assert.assertEquals(128, lcd.width)
        org.junit.Assert.assertEquals(64 * 11, lcd.height)
        lcd.recycle()
        app.getSharedPreferences("link", 0).edit().clear().commit()
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }

        compose.onNodeWithTag("first-connection").assertIsDisplayed()
        compose.onNodeWithText("Подключите устройство").assertDoesNotExist()
        compose.onNodeWithText("Главная").assertDoesNotExist()
        compose.onNodeWithContentDescription("Настройки").assertDoesNotExist()
        compose.onNodeWithText("Погода", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Включите ПОЛИМЕР").assertIsDisplayed()
        compose.onNodeWithTag("power-switch").assertDoesNotExist()
        compose.onNodeWithTag("enter-demo").assertDoesNotExist()
        compose.onNodeWithText("Попробовать демо").assertDoesNotExist()
        compose.onNodeWithText("Ищем по Bluetooth…").assertDoesNotExist()
        compose.onNodeWithText("Как подключить").assertDoesNotExist()
        compose.onNodeWithContentDescription("Походы и копии без прибора").assertDoesNotExist()
        compose.onNodeWithContentDescription("Перейти к подключению").assertIsDisplayed()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).assertCountEquals(1)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).assertCountEquals(1)
        compose.onNodeWithText("Проведите по модели, чтобы повернуть").assertDoesNotExist()
        capture("first-connection")
        val model = compose.onNodeWithTag("polimer-model")
        compose.onNodeWithText("Подключить устройство").assertDoesNotExist()
        val resting = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Вид снизу")
        model.assert(resting)
        model.performTouchInput {
            down(center)
            moveTo(Offset(center.x, center.y - width * .32f))
        }
        model.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Вид спереди"))
        model.performTouchInput { up() }
        model.assert(resting)
        model.performTouchInput { swipeUp() }
        model.assert(resting)
        model.performTouchInput { click(Offset(width * .2f, height * .35f)) }
        compose.onNodeWithTag("first-connection").assertIsDisplayed()
        model.performTouchInput { click(Offset(width * .48f, height * .64f)) }
        org.junit.Assert.assertEquals(com.vabugeode.app.data.Source.GADGET, vm.link.source.value)
        compose.mainClock.autoAdvance = false
        // Exercise a real session lifecycle without a demo entry point in the UI.
        compose.runOnIdle {
            vm.link.selectedId.value = "test-device"
            vm.repo.use(com.vabugeode.app.transport.VirtualTransport(vm.viewModelScope, vm.demo))
            vm.repo.connect()
        }
        compose.mainClock.advanceTimeBy(150)
        compose.onNodeWithTag("first-connection").assertIsDisplayed()
        compose.onNodeWithText("Главная").assertDoesNotExist()
        compose.onNodeWithTag("awakening").assertDoesNotExist()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.statusFresh.value
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("awakening").assertIsDisplayed()
        compose.onNodeWithText("Главная").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(3000)
        compose.onNodeWithText("Главная").assertIsSelected()
        org.junit.Assert.assertEquals(com.vabugeode.app.data.Source.GADGET, vm.link.source.value)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun introWaitsForConnectionAndFinishesAfterBoot() {
        compose.mainClock.autoAdvance = false
        val ready = androidx.compose.runtime.mutableStateOf(false)
        var finished = false
        compose.setContent {
            VabuTheme { ConnectionIntro(false, ready.value, null, { finished = true }, {}) {} }
        }
        compose.mainClock.advanceTimeBy(3000)
        compose.onNodeWithTag("awakening").assertDoesNotExist()
        capture("intro-start")
        repeat(6) { i ->
            compose.onNodeWithTag("guide-next").performClick()
            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithTag("guide-lcd").assertIsDisplayed()
            if (i == 1) capture("intro-buttons")
            if (i == 2) capture("intro-phone")
            if (i == 4) capture("intro-hold")
        }
        compose.onNodeWithText("Ждём подключения").assertIsDisplayed()
        compose.onNodeWithContentDescription("Повторить инструкцию").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Откройте меню").assertIsDisplayed()
        fun setReady(value: Boolean) {
            compose.runOnUiThread {
                ready.value = value
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        setReady(true)
        compose.mainClock.advanceTimeBy(1100)
        compose.waitForIdle()
        capture("intro-awake")
        org.junit.Assert.assertFalse(finished)
        compose.onNodeWithTag("awakening").assertExists()
        setReady(false)
        compose.mainClock.advanceTimeBy(3000)
        compose.onNodeWithTag("awakening").assertDoesNotExist()
        org.junit.Assert.assertFalse(finished)
        setReady(true)
        compose.mainClock.advanceTimeBy(2250)
        compose.onNodeWithTag("landing-o").assertIsDisplayed()
        capture("intro-landing")
        org.junit.Assert.assertFalse(finished)
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle { org.junit.Assert.assertTrue(finished) }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun introKeepsLargeTextClearOfControls() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { VabuTheme { ConnectionIntro(false, false, null, {}, {}) {} } }
        val arrowY = compose.onNodeWithTag("guide-next").fetchSemanticsNode().boundsInRoot.top
        repeat(7) { i ->
            val heading = compose.onNodeWithTag("intro-heading").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val action = compose.onNodeWithTag("guide-next").assertIsDisplayed()
            val bounds = action.fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue(heading.bottom < bounds.top)
            org.junit.Assert.assertEquals(arrowY, bounds.top, 1f)
            action.assertHeightIsEqualTo(52.dp).assertWidthIsEqualTo(52.dp)
            if (i == 0 || i == 5) capture("intro-large-$i")
            if (i < 6) action.performClick()
        }
    }

    @Test
    fun introHonorsReducedMotionAndShowsGuideOnDetection() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("pocket-eyes", 0).edit().putBoolean("motion", false).commit()
        val ready = androidx.compose.runtime.mutableStateOf(false)
        var finishes = 0
        compose.setContent {
            VabuTheme { ConnectionIntro(true, ready.value, null, { finishes++ }, {}) {} }
        }
        compose.onNodeWithText("Откройте меню").assertIsDisplayed()
        compose.onNodeWithTag("guide-lcd").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithText("Включите ПОЛИМЕР").assertIsDisplayed()
        compose.onNodeWithTag("enter-demo").assertDoesNotExist()
        compose.runOnIdle { ready.value = true }
        compose.waitForIdle()
        compose.onNodeWithTag("awakening").assertDoesNotExist()
        org.junit.Assert.assertEquals(1, finishes)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun settingsOpenMapToolsWithoutChangingTargetOrRecording() {
        val vm = startedMap()
        val id = vm.repo.hikeStartMs.value
        compose.onNodeWithContentDescription("Настройки").performClick()
        compose.mainClock.advanceTimeBy(500)
        val input = compose.onNode(hasSetTextAction())
        input.performTextReplacement("как поставить метку")
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Метки").assertIsDisplayed()
        capture("settings-tool-marks")
        compose.onNodeWithText("Метки").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Закрыть точки").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("как поставить метку").assertIsDisplayed()
        input.performTextReplacement("vtnrb b wtkb")
        compose.mainClock.advanceTimeBy(400)
        input.performImeAction()
        compose.onNodeWithText("Искать «метки и цели»").performClick()
        compose.mainClock.advanceTimeBy(400)
        input.performImeAction()
        compose.onNodeWithText("Метки").assertIsDisplayed()
        compose.onNodeWithText("Цели маршрута").assertIsDisplayed()
        capture("settings-map-pair")
        compose.onNodeWithText("Цели маршрута").performClick()
        compose.mainClock.advanceTimeBy(500)
        goalsHeading().assertIsDisplayed()
        capture("settings-tool-goals", withDialog = true)
        compose.onNodeWithContentDescription("Закрыть точки").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("метки и цели").assertIsDisplayed()
        org.junit.Assert.assertEquals(id, vm.repo.hikeStartMs.value)
        org.junit.Assert.assertNull(vm.demo.hikeTarget)
        org.junit.Assert.assertTrue(vm.repo.marks.value.isEmpty())
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun settingsMapToolIsOnlyAnExplanationBeforeStart() {
        RuntimeEnvironment.setFontScale(1.8f)
        compose.mainClock.autoAdvance = false
        // Other screenshot scenarios leave a running hike in the simulator or its Room cache.
        val app = RuntimeEnvironment.getApplication()
        check(app.getSharedPreferences("emulator-v2", 0).edit().remove("checkpoint").commit())
        runBlocking(Dispatchers.IO) { StoreDb.get(app).clearAllTables() }
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.runOnIdle { vm.repo.connect() }
        waitForMap { vm.repo.lifecycleFresh.value && vm.repo.statusFresh.value && !vm.repo.hikeBusy.value }
        org.junit.Assert.assertNull(vm.repo.hikeStartMs.value)
        compose.onNodeWithContentDescription("Настройки").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNode(hasSetTextAction()).performTextReplacement("метки")
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Метки").assertHasNoClickAction()
        compose.onNodeWithText("Доступно на карте",substring = true).performScrollTo().assertIsDisplayed()
        capture("settings-tool-large")
        compose.onNode(hasSetTextAction()).performTextReplacement("цели и метки")
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Цели маршрута").assertHasNoClickAction()
        compose.onNodeWithText("Метки").assertHasNoClickAction()
        capture("settings-map-pair-large")
        org.junit.Assert.assertNull(vm.repo.hikeStartMs.value)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun settingsCorrectionIsOptIn() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01").commit()
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { App(vm) } }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithContentDescription("Настройки").performClick()
        compose.mainClock.advanceTimeBy(300)
        val input = compose.onNode(hasSetTextAction())
        input.performTextReplacement("прошивак")
        compose.mainClock.advanceTimeBy(300)
        input.performImeAction()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Искать «прошивка»").assertIsDisplayed()
        capture("settings-typo")
        compose.onNodeWithText("Искать «прошивка»").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Прошивка прибора").assertIsDisplayed()
        input.performImeAction()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Проверить").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("прошивка").assertExists()
        input.performTextReplacement("GPS")
        compose.mainClock.advanceTimeBy(300)
        input.performImeAction()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("GPS и запись").assertIsDisplayed()
        compose.onNodeWithText("Перед выходом").assertIsDisplayed()
        capture("settings-results")
        input.performTextReplacement("ghjibdrf")
        compose.mainClock.advanceTimeBy(300)
        input.performImeAction()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("ghjibdrf").assertIsDisplayed()
        compose.onNodeWithText("Искать «прошивка»").assertIsDisplayed()
        capture("settings-layout")
        compose.onNodeWithText("Искать «прошивка»").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("прошивка").assertIsDisplayed()
        compose.onNodeWithText("Прошивка прибора").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun settingsSearchAndReturn() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01").commit()
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { App(vm) } }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithContentDescription("Настройки").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Прошивка прибора").assertIsDisplayed()
        compose.onNodeWithText("Проверить").assertDoesNotExist()
        capture("settings-directory")
        compose.onNode(hasSetTextAction()).performTextReplacement("  БЭКАП ")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Прошивка прибора").assertDoesNotExist()
        compose.onNodeWithText("Резервные копии").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Автокопии на телефоне").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Прошивка прибора").assertDoesNotExist()
        compose.onNodeWithContentDescription("Очистить поиск настроек").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Прошивка прибора").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Проверить").assertIsDisplayed()
        capture("settings-firmware")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(600)
        capture("settings-return")
        compose.onNodeWithText("Офлайн-карты").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun settingsDeparture() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01").commit()
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { App(vm) } }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithContentDescription("Настройки").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNode(hasSetTextAction()).performTextReplacement("заряд")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Перед выходом").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Нет свежих показаний").assertIsDisplayed()
        capture("settings-departure")
        compose.onNodeWithText("Резервные копии").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Автокопии на телефоне").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Нет свежих показаний").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("заряд").assertExists()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Поиск настроек").assertExists()
        compose.onNodeWithText("Прошивка прибора").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun settingsDepartureShowsCurrentWarnings() {
        val state = com.vabugeode.app.ui.screens.Departure(
            "11 %", "SD доступна", "3D · спутников 9", "Запись не идёт",
            listOf(GadgetIssue("battery-low", "Низкий заряд", "Осталось 11 %. Подготовьте внешний аккумулятор.")),
            percent = 11,
        )
        val files = com.vabugeode.app.ui.screens.PhoneFiles("На телефоне · схема", "Автокопии вкл. · 27 дек.")
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                        com.vabugeode.app.ui.screens.DeparturePanel(
                            state, files, com.vabugeode.app.data.Source.EMULATOR,
                        ) {}
                    }
                }
            }
        }
        compose.onNodeWithText("Эмулятор · учебные данные", ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("Низкий заряд").assertIsDisplayed()
        capture("settings-live")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun settingsAtLargeFont() {
        RuntimeEnvironment.setFontScale(2f)
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    com.vabugeode.app.ui.screens.SettingsScreen(vm, androidx.compose.foundation.layout.PaddingValues(0.dp), null) {}
                }
            }
        }
        compose.mainClock.advanceTimeBy(300)
        capture("settings-200")
        compose.onNode(hasSetTextAction()).performTextReplacement("небывалый пункт")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Все настройки").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Офлайн-карты").assertExists()
        repeat(5) {
            compose.onRoot().performTouchInput { swipeUp() }
            compose.mainClock.advanceTimeBy(1000)
        }
        compose.onNodeWithText("О приложении").assertIsDisplayed()
        capture("settings-200-end")
    }

    @Test
    fun switchFromGadgetToEmulator() {
        val app = RuntimeEnvironment.getApplication()
        val preferences = app.getSharedPreferences("link", 0)
        preferences.edit()
            .putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01")
            .putString("gadgetName", "vabuGEOde")
            .commit()
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.onAllNodesWithText("ПОЛИМЕР", ignoreCase = true).assertCountEquals(1)
        compose.onNodeWithText("vabuGEOde", ignoreCase = true).assertDoesNotExist()
        compose.runOnIdle {
            val beacon = BeaconMsg(1, Proto.B_WINDOW, 0, 21.7, 10, 0, null, 0, 0, 0)
            vm.link.lastBeacon.value = FoundGadget("AA:BB:CC:DD:EE:01", "vabuGEOde", -55, beacon, System.currentTimeMillis())
        }
        shot("home-beacon-readings")
        compose.onNodeWithText("Заряд").assertExists()
        compose.onNodeWithText("Маячок", substring = true, ignoreCase = true).assertExists()

        compose.onNodeWithText("Устройство").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Уведомления — сводка и предупреждения при фоновом наблюдении.").assertExists()
        compose.onNodeWithText("Открыть настройки").assertExists()

        compose.onNodeWithContentDescription("Настройки").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Эмулятор").performClick()
        compose.mainClock.advanceTimeBy(500)
        ShadowLooper.idleMainLooper(10, TimeUnit.SECONDS)
        compose.mainClock.advanceTimeBy(500)

        org.junit.Assert.assertEquals("EMULATOR", preferences.getString("source", null))
        compose.onNodeWithText("Эмулятор V2").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        val walkingSpeed = compose.onNodeWithContentDescription("Скорость ходьбы эмулятора")
        walkingSpeed.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(6.5f) }
        val rest = compose.onNodeWithText("Привал")
        rest.performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        rest.assertIsSelected()
        compose.onNodeWithText("6,5 км/ч").assertExists()
        capture("emulator-movement-settings")
        val emulatorPrefs = app.getSharedPreferences("emulator-v2", 0)
        org.junit.Assert.assertEquals("REST", emulatorPrefs.getString("rest-mode", null))
        org.junit.Assert.assertEquals(6.5f, emulatorPrefs.getFloat("walking-kmh", 0f), .01f)
        for (mode in listOf("Идти", "По сценарию")) {
            val control = compose.onNodeWithText(mode)
            control.performClick()
            compose.mainClock.advanceTimeBy(300)
            control.assertIsSelected()
        }

        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Устройство").performClick()
        shot("device-after-switch-to-emulator")
        compose.onNodeWithText("Нужны разрешения", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("ПОЛИМЕР V2 (эмулятор)").assertExists()
    }

    private fun waitForMap(condition: () -> Boolean) {
        compose.waitUntil(15_000) {
            compose.mainClock.advanceTimeBy(100)
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            condition()
        }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun goalsHeading() = compose.onNode(
        androidx.compose.ui.test.hasText("Метки и цели") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    )

    // Dispatch to the actual actions twice before Compose can publish the next frame.
    private fun clickBeforeRedraw(text: String) = checkNotNull(
        compose.onNodeWithText(text).performScrollTo().fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action
    )

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun aRepeatedConfirmationConsumesOneMarkDraft() {
        val vm = startedMap()
        for (text in listOf("Метки и цели", "Новая метка", "Ввести координаты")) {
            compose.onNodeWithText(text).performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(600)
        }
        compose.onNodeWithText("Широта").performTextReplacement("59,95; 30,32")
        compose.mainClock.advanceTimeBy(500)
        val save = clickBeforeRedraw("Сохранить на телефоне")
        compose.runOnIdle { save(); save() }
        org.junit.Assert.assertEquals(1, vm.hikeGoals.plan.value.savedMarks.size)
        org.junit.Assert.assertTrue(vm.hikeGoals.plan.value.goals.isEmpty())
        org.junit.Assert.assertNull(vm.demo.hikeTarget)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun fastSelectionsKeepOrderAndStaleSubmitCannotChangeTheDestination() {
        val vm = startedMap()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        compose.runOnIdle {
            vm.hikeGoals.saveMark(key, 60.151, 30.015, "Мост")
            vm.hikeGoals.saveMark(key, 60.151, 30.015, "Родник")
        }
        compose.onNodeWithText("Метки и цели").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(650)
        val bridge = clickBeforeRedraw("Мост")
        val spring = clickBeforeRedraw("Родник")
        compose.runOnIdle { bridge(); spring() }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("Мост").assertIsOn().assert(hasContentDescription("Порядок выбора: 1"))
        compose.onNodeWithText("Родник").assertIsOn().assert(hasContentDescription("Порядок выбора: 2"))
        val submit = clickBeforeRedraw("В цели · 2")
        val toggle = clickBeforeRedraw("Мост")
        compose.runOnIdle { toggle(); submit() }
        compose.mainClock.advanceTimeBy(350)
        org.junit.Assert.assertTrue(vm.hikeGoals.plan.value.goals.isEmpty())
        compose.onNodeWithText("Мост").assertIsOff()
        val second = clickBeforeRedraw("Родник")
        compose.runOnIdle { second(); second() }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("Родник").assertIsOn()
        compose.onNodeWithText("Мост").performClick()
        compose.onNodeWithText("В цели · 2").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(350)
        org.junit.Assert.assertEquals(listOf("Родник", "Мост"), vm.hikeGoals.plan.value.goals.map { it.name })
        waitForMap { vm.demo.hikeTarget == 60.151 to 30.015 && !vm.repo.settingBusy.value }
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp-xxhdpi")
    fun measureOnLiveMapBeforeCreatingMark() = measureWithoutMark("normal")

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun measureOnLiveMapWithLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        measureWithoutMark("large")
    }

    private fun measureWithoutMark(size: String) {
        val vm = startedMap()
        waitForMap { vm.repo.track.value.count { it.src == com.vabugeode.app.model.PositionSource.GPS } >= 3 }
        val before = vm.hikeGoals.plan.value
        compose.mainClock.advanceTimeBy(1000)
        capture("ruler-live-entry-$size")
        compose.onNodeWithContentDescription("Линейка").assertIsDisplayed().performClick()
        compose.onNodeWithText("Коснитесь карты").assertIsDisplayed()
        val ground = compose.onNodeWithTag("replay-ground")
        fun tap(x: Float, y: Float) = ground.performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * x, height * y))
        }
        tap(.20f, .34f)
        compose.onNodeWithText("Ещё одна точка").assertIsDisplayed()
        tap(.40f, .26f)
        tap(.68f, .32f)
        compose.onNodeWithContentDescription("Измерено").assertIsDisplayed()
        capture("ruler-live-path-$size")
        fun open(text: String) {
            compose.onNodeWithText(text).performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(750)
        }
        if (size == "large") {
            compose.onNodeWithContentDescription("Метки и цели").assertDoesNotExist()
            compose.onNodeWithContentDescription("Закрыть линейку").performClick()
            compose.onNodeWithContentDescription("Метки и цели").assertIsDisplayed().performClick()
            compose.mainClock.advanceTimeBy(750)
        } else open("Метки и цели")
        open("Новая метка")
        open("Выбрать на карте")
        compose.onNodeWithContentDescription("Линейка").assertDoesNotExist()
        compose.onNodeWithContentDescription("Измерено").assertDoesNotExist()
        compose.onNodeWithText("Коснитесь карты для выбора точки").assertIsDisplayed()
        org.junit.Assert.assertEquals(before.savedMarks, vm.hikeGoals.plan.value.savedMarks)
        org.junit.Assert.assertEquals(before.goals, vm.hikeGoals.plan.value.goals)
        org.junit.Assert.assertEquals(before.key, vm.hikeGoals.plan.value.key)
    }

    private fun startedMap(): AppViewModel {
        compose.mainClock.autoAdvance = false
        val app = RuntimeEnvironment.getApplication()
        check(app.getSharedPreferences("emulator-v2", 0).edit().remove("checkpoint").commit())
        runBlocking(Dispatchers.IO) { StoreDb.get(app).clearAllTables() }
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.runOnIdle { vm.repo.connect() }
        waitForMap { vm.repo.lifecycleFresh.value && vm.repo.statusFresh.value && !vm.repo.hikeBusy.value }
        compose.onNodeWithText("Начать поход").performClick()
        waitForMap { vm.hikeGoals.plan.value.key != null && vm.repo.status.value?.recording == true && !vm.repo.hikeBusy.value }
        compose.onNodeWithText("Карта").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.mainClock.autoAdvance = true
        compose.mainClock.advanceTimeBy(5000) // Allow the result of starting the hike to leave the map.
        return vm
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun markNumbersStayVisibleWithLargeTextAndTwoDigits() {
        val marks = (1..11).map {
            com.vabugeode.app.model.Mark(it, 0, com.vabugeode.app.model.MarkType.TEXT,
                if (it == 11) "Старая водонапорная башня" else "Мост $it", 60.15, 30.52)
        }
        val selection = androidx.compose.runtime.mutableStateOf(marks)
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.5f)
            ) {
                VabuTheme {
                    com.vabugeode.app.ui.screens.HikeGoalsSheet(
                        com.vabugeode.app.data.HikeGoalPlan(HikeGoalKey("test", 42)),
                        onMove = { _, _ -> }, onChangeIcon = { _, _ -> }, onRemove = {},
                        addedGoal = null, onUndo = {}, onClose = {}, browse = true,
                        picker = com.vabugeode.app.ui.screens.MarkSelection(
                            marks, selection.value, toggle = {
                                selection.value = if (it in selection.value) selection.value - it else selection.value + it
                            },
                            submit = {}, delete = {}, create = {},
                        ),
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(600)
        val tower = compose.onNodeWithTag("pick-mark-11")
        tower.performScrollTo().assertIsOn().assert(hasContentDescription("Порядок выбора: 11"))
        compose.onNodeWithTag("pick-mark-10").assertIsOn().assert(hasContentDescription("Порядок выбора: 10"))
        capture("goal-check-large", withDialog = true)
        tower.performTouchInput { click(Offset(22.dp.toPx(), height / 2f)) }
        compose.mainClock.advanceTimeBy(500)
        tower.assertIsOff()
        org.junit.Assert.assertEquals(marks.dropLast(1), selection.value)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun chooseSeveralMarksReorderAndReturnToStartOnBothDevices() {
        val vm = startedMap()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        waitForMap { vm.repo.track.value.size >= 3 }
        val start = vm.repo.track.value.first { it.src == com.vabugeode.app.model.PositionSource.GPS }
        compose.runOnIdle {
            vm.hikeGoals.saveMark(key, 60.151, 30.015, "Мост")
            vm.hikeGoals.saveMark(key, 60.158, 30.018, "Родник")
        }
        fun tap(label: String) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(950)
        }
        tap("Метки и цели")
        compose.onNode(hasAnyAncestor(androidx.compose.ui.test.isDialog()) and
            androidx.compose.ui.test.hasText("Старт", substring = true)).performScrollTo().assertIsDisplayed()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-start-journal", withMenu = true)
        compose.onNodeWithContentDescription("Закрыть точки").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(950)
        tap("Метки и цели")
        compose.onNodeWithText("Цели · 0").assertIsDisplayed()
        val bridge = compose.onNodeWithText("Мост")
        val spring = compose.onNodeWithText("Родник")
        bridge.assertIsOff()
        tap("Мост")
        bridge.assertIsOn().assert(hasContentDescription("Порядок выбора: 1"))
        tap("Родник")
        spring.assertIsOn().assert(hasContentDescription("Порядок выбора: 2"))
        tap("Мост")
        bridge.assertIsOff()
        spring.assertIsOn().assert(hasContentDescription("Порядок выбора: 1"))
        compose.onNodeWithContentDescription("Порядок выбора: 2").assertDoesNotExist()
        capture("goal-unchecked", withMenu = true)
        tap("Родник")
        spring.assertIsOff()
        compose.onNodeWithText("Выбрать целью").assertDoesNotExist()
        tap("Мост")
        tap("Родник")
        compose.onNode(hasAnyAncestor(androidx.compose.ui.test.isDialog()) and
            androidx.compose.ui.test.hasText("Старт", substring = true)).performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        org.junit.Assert.assertNull(vm.hikeGoals.plan.value.activeId)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-three", withMenu = true)
        tap("В цели · 3")
        compose.onNodeWithText("Цели · 3").assertIsDisplayed()
        org.junit.Assert.assertEquals(listOf("Мост", "Родник", "Старт"),
            vm.hikeGoals.plan.value.goals.map { it.name.substringBefore(" ·") })
        compose.onNodeWithContentDescription("Поднять точку 2").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(950)
        org.junit.Assert.assertEquals(2, vm.hikeGoals.plan.value.activeId)
        goalsHeading().performScrollTo()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Точка 1 · активная").assertIsDisplayed()
        compose.onNodeWithText("Точка 2").assertIsDisplayed()
        waitForMap { vm.demo.hikeTarget == 60.158 to 30.018 && !vm.repo.settingBusy.value }
        capture("goal-ordered", withMenu = true)
        compose.onNodeWithContentDescription("Закрыть точки").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Цель · точка 1").assertExists()
        capture("goal-reordered-map")
        tap("Метки и цели")
        tap("К старту")
        val plan = vm.hikeGoals.plan.value
        org.junit.Assert.assertEquals(3, plan.activeId)
        org.junit.Assert.assertEquals(3, plan.goals.size)
        org.junit.Assert.assertEquals(start.lat, plan.goals.first().lat, 0.0000001)
        waitForMap { vm.demo.hikeTarget == start.lat to start.lon && !vm.repo.settingBusy.value }
        compose.onNodeWithText("Нет подтверждения изменения", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Цель на приборе").assertDoesNotExist()
        goalsHeading().performScrollTo()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-return-home", withMenu = true)
        compose.onNodeWithContentDescription("Закрыть точки").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Цель · Старт").assertIsDisplayed()
        capture("goal-return-live")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun automaticSyncFollowsArrivalAndClearsWithoutSendingAnEmptyNewRoute() {
        val vm = startedMap()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        org.junit.Assert.assertNull(vm.demo.hikeTarget)
        compose.runOnIdle {
            vm.hikeGoals.add(key, 59.0, 30.0, GoalIcon.CIRCLE, "А")
            vm.hikeGoals.add(key, 61.0, 33.0, GoalIcon.CIRCLE, "Б")
        }
        waitForMap { vm.demo.hikeTarget == 59.0 to 30.0 && !vm.repo.settingBusy.value }
        compose.runOnIdle {
            vm.hikeGoals.accept(null)
            vm.hikeGoals.accept(com.vabugeode.app.data.GoalFix(1000, 59.0, 30.0))
            vm.hikeGoals.accept(com.vabugeode.app.data.GoalFix(6000, 59.0, 30.0))
        }
        waitForMap { vm.demo.hikeTarget == 61.0 to 33.0 && !vm.repo.settingBusy.value }
        compose.runOnIdle { vm.hikeGoals.remove(key, 2) }
        waitForMap { vm.demo.hikeTarget == null && !vm.hikeGoals.plan.value.clearPending }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun oneMarkListSupportsDeletionAndSearchWithoutChangingAnActiveGoal() {
        val vm = startedMap()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        compose.runOnIdle {
            vm.hikeGoals.saveMark(key, 60.151, 30.015, "Мост")
            vm.hikeGoals.saveMark(key, 60.152, 30.017, "Родник")
        }
        fun tap(text: String) {
            compose.onNodeWithText(text).performClick()
            compose.mainClock.advanceTimeBy(600)
        }
        tap("Метки и цели")
        compose.onNodeWithContentDescription("Поиск меток").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Родник")
        compose.onNodeWithText("Мост").assertDoesNotExist()
        compose.onNodeWithContentDescription("Завершить поиск").performClick()
        compose.onNodeWithContentDescription("Действия с меткой Мост").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        tap("Удалить метку")
        capture("mark-delete", withMenu = true)
        tap("Отмена")
        compose.onNodeWithText("Мост").assertExists()
        compose.onNodeWithContentDescription("Действия с меткой Мост").performClick()
        compose.mainClock.advanceTimeBy(500)
        tap("Удалить метку")
        tap("Удалить")
        compose.onNodeWithText("Мост").assertDoesNotExist()
        org.junit.Assert.assertEquals("Родник", vm.hikeGoals.plan.value.savedMarks.single().text)
        org.junit.Assert.assertNull(vm.demo.hikeTarget)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun createByBearingFromMarkOrRecordedFixAndCancelMap() {
        val vm = startedMap()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        waitForMap { vm.repo.track.value.size >= 3 }
        val start = vm.repo.track.value.first { it.src == com.vabugeode.app.model.PositionSource.GPS }
        fun tap(label: String) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(950)
        }
        tap("Метки и цели")
        tap("Новая метка")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-sources", withMenu = true)
        tap("Азимут и расстояние")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-origins", withMenu = true)
        compose.onNode(hasAnyAncestor(androidx.compose.ui.test.isDialog()) and
            androidx.compose.ui.test.hasText("Старт", substring = true)).performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Азимут, °").performTextReplacement("52")
        compose.onNodeWithText("Расстояние, м").performTextReplacement("500")
        tap("Проверить точку")
        compose.onNodeWithText("Название (по желанию)").performTextReplacement("Перевал")
        tap("Сохранить на телефоне")
        val pin = vm.hikeGoals.plan.value.savedMarks.single()
        org.junit.Assert.assertEquals(500.0, com.vabugeode.app.data.distanceM(start.lat, start.lon, pin.lat!!, pin.lon!!), 0.02)
        tap("Новая метка")
        tap("Из трека")
        compose.onNodeWithContentDescription("Предыдущий замер").performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-track-pin", withMenu = true)
        tap("Проверить точку")
        tap("Сохранить на телефоне")
        val at = vm.hikeGoals.plan.value.savedMarks.last()
        org.junit.Assert.assertTrue(vm.repo.track.value.any {
            it.src == com.vabugeode.app.model.PositionSource.GPS &&
                com.vabugeode.app.data.distanceM(it.lat, it.lon, at.lat!!, at.lon!!) < 0.02
        })
        tap("Новая метка")
        tap("Выбрать на карте")
        compose.onNodeWithText("Коснитесь карты для выбора точки").assertIsDisplayed()
        tap("Отменить выбор")
        compose.onNodeWithText("Выбрать на карте").assertIsDisplayed()
        tap("Ввести координаты")
        compose.onNodeWithText("Широта").performTextReplacement("60.1510643; 30.5262899")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Сохранить на телефоне").assertIsEnabled()
        compose.onNodeWithText("Отмена").assertDoesNotExist()
        compose.onNodeWithText("Выбрать на карте").assertDoesNotExist()
        capture("goal-coordinate-clean", withMenu = true)
        compose.onNodeWithText("Новая метка").performTouchInput {
            swipe(center, center + Offset(0f, 290.dp.toPx()), durationMillis = 220)
        }
        compose.mainClock.advanceTimeBy(1200)
        compose.onNodeWithText("В цели · 2").assertExists()
        org.junit.Assert.assertEquals(2, vm.hikeGoals.plan.value.savedMarks.size)
        org.junit.Assert.assertNull(vm.hikeGoals.plan.value.activeId)
        org.junit.Assert.assertNull(vm.demo.hikeTarget)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun liveGoalsCanStartEmptyKeepDraftAndSyncOnlyOnSelection() {
        val vm = startedMap()
        fun tap(text: String) {
            compose.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
            compose.mainClock.advanceTimeBy(500)
        }
        capture("live-goals-entry")
        tap("Метки и цели")
        goalsHeading().assertIsDisplayed()
        capture("live-goals-empty", withDialog = true)
        tap("Новая метка")
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-new-source", withMenu = true)
        tap("Ввести координаты")
        compose.onNodeWithText("Широта").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-coordinate-help", withDialog = true)
        compose.onNodeWithText("Долгота").performTextReplacement("S 59°55.800′ W 120°07.407′")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("-59.93").assertExists()
        compose.onNodeWithText("-120.12345").assertExists()
        capture("goal-coordinate-minutes", withDialog = true)
        org.junit.Assert.assertNull(vm.demo.hikeTarget)
        org.junit.Assert.assertTrue(vm.hikeGoals.plan.value.goals.isEmpty())
        compose.onNodeWithText("Широта").performTextReplacement("S 59°55′48.0″ W 120°07′24.4″")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("-120.1234444").assertExists()
        capture("goal-coordinate-paper", withDialog = true)
        org.junit.Assert.assertNull(vm.demo.hikeTarget)
        compose.onNodeWithText("Название (по желанию)").performTextReplacement("Родник")
        compose.onNodeWithText("Широта").performTextReplacement("59,95; 30,32")
        compose.onNodeWithText("30.32").assertExists()
        capture("live-goals-draft", withDialog = true)
        compose.onNodeWithText("Выбрать на карте").assertDoesNotExist()
        compose.onNodeWithText("Отмена").assertDoesNotExist()
        compose.onNodeWithText("Родник").assertExists()
        compose.onNodeWithText("59.95").assertExists()
        tap("Сохранить на телефоне")
        org.junit.Assert.assertTrue(vm.hikeGoals.plan.value.goals.isEmpty())
        org.junit.Assert.assertEquals("Родник", vm.hikeGoals.plan.value.savedMarks.single().text)
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-saved-pin", withMenu = true)
        tap("Выбрать целью")
        compose.onNodeWithText("Точка 1 добавлена в цели").assertIsDisplayed()
        org.junit.Assert.assertEquals("Родник", vm.hikeGoals.plan.value.goals.single().name)
        waitForMap { vm.demo.hikeTarget == 59.95 to 30.32 && !vm.repo.settingBusy.value }
        compose.onNodeWithText("Цель на телефоне и приборе").assertExists()
        capture("live-goals-saved", withDialog = true)
        compose.onNodeWithContentDescription("Закрыть точки").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Цель · точка 1").assertExists()
        compose.mainClock.advanceTimeBy(5000)
        capture("live-goals-navigation")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun liveGoalsDistancesRecomputeAfterReorder() {
        val vm = startedMap()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        compose.runOnIdle {
            val icon = com.vabugeode.app.data.GoalIcon.CIRCLE
            vm.hikeGoals.add(key, 59.91, 30.20, icon, "Мост")
            vm.hikeGoals.add(key, 59.92, 30.24, icon, "Родник")
            vm.hikeGoals.add(key, 59.93, 30.31, icon, "Лагерь")
        }
        compose.onNodeWithText("Метки и цели").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Между точками").assertDoesNotExist()
        compose.onNodeWithTag("leg-1-2").assertExists()
        compose.onNodeWithTag("leg-2-3").assertExists()
        capture("goal-legs", withDialog = true)
        compose.onNodeWithContentDescription("Поднять точку 3").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("leg-1-2").assertDoesNotExist()
        compose.onNodeWithTag("leg-1-3").assertExists()
        compose.onNodeWithTag("leg-3-2").assertExists()
        capture("goal-legs-return", withDialog = true)
        org.junit.Assert.assertEquals(1, vm.hikeGoals.plan.value.activeId)
        waitForMap { vm.demo.hikeTarget == 59.91 to 30.20 }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun liveGoalsBearingDraftDoesNotReplaceActiveTarget() {
        val vm = startedMap()
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        compose.runOnIdle {
            vm.hikeGoals.add(key, 59.91, 30.20, com.vabugeode.app.data.GoalIcon.CIRCLE, "Лесной мост")
        }
        compose.onNodeWithText("Метки и цели").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Действия с точкой 1").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Точка по азимуту").performClick()
        compose.mainClock.advanceTimeBy(500)
        val angle = compose.onNodeWithText("Азимут, °")
        angle.performTextReplacement("361")
        compose.onNodeWithText("Расстояние, м").performTextReplacement("750")
        compose.onNodeWithText("Проверить точку").assertIsNotEnabled()
        angle.performTextReplacement("75")
        compose.mainClock.advanceTimeBy(500)
        capture("goal-bearing", withDialog = true)
        compose.onNodeWithText("Проверить точку").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        org.junit.Assert.assertEquals(1, vm.hikeGoals.plan.value.goals.size)
        compose.onNodeWithText("Сохранить на телефоне").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        org.junit.Assert.assertEquals(1, vm.hikeGoals.plan.value.goals.size)
        compose.onNodeWithText("В конец списка").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        val points = vm.hikeGoals.plan.value.goals
        org.junit.Assert.assertEquals(2, points.size)
        org.junit.Assert.assertEquals(750.0, com.vabugeode.app.data.distanceM(
            points[0].lat, points[0].lon, points[1].lat, points[1].lon), 0.02)
        waitForMap { vm.demo.hikeTarget == 59.91 to 30.20 }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun newMarkAtCampKeepsPhoneGpsWithoutASeparateShortcut() {
        val vm = activeHome(freezeClock = true)
        compose.runOnIdle {
            val current = checkNotNull(vm.repo.status.value)
            vm.repo.status.value = current.copy(
                mode = PowerMode.CAMP, lat = null, lon = null,
                positionSource = com.vabugeode.app.model.PositionSource.NONE,
                gps = current.gps.copy(fix = GpsFix.OFF, spoof = false, uncertain = false, spoofMask = 0),
                alerts = current.alerts and Proto.AL_SPOOF.inv(),
            )
        }
        compose.onNodeWithText("Карта").performClick()
        settleHomeTransition()
        fun tap(text: String) {
            compose.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
            settleHomeTransition()
        }
        tap("Метки и цели")
        compose.onNodeWithText("Здесь").assertDoesNotExist()
        tap("Новая метка")
        tap("Моя позиция")
        tap("Лагерь")
        compose.onNodeWithText("Взять GPS телефона").assertIsDisplayed()
        compose.onNodeWithText("Поставить без GPS").assertIsEnabled()
        capture("goal-current-camp", withMenu = true)
        settleHomeTransition()
        compose.onNodeWithContentDescription("Закрыть метки").assertIsDisplayed().performClick()
        settleHomeTransition()
        settleHomeTransition()
        capture("goal-camp-return", withMenu = true)
        goalsHeading().performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Новая метка").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun liveMarkCanBecomeTheSharedDestination() {
        val vm = startedMap()
        compose.onNodeWithText("Метки и цели").performScrollTo().assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Здесь").assertDoesNotExist()
        compose.onNodeWithText("Новая метка").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Моя позиция").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("marks-submit").assertIsNotEnabled()
        compose.onNodeWithText("Вода").performClick()
        org.junit.Assert.assertTrue(vm.repo.marks.value.isEmpty())
        compose.mainClock.advanceTimeBy(500)
        capture("live-mark-entry", withDialog = true)
        compose.onNodeWithTag("marks-submit").assertIsEnabled().performClick()
        waitForMap { vm.repo.marks.value.size == 1 }
        compose.mainClock.advanceTimeBy(5000)
        val mark = vm.repo.marks.value.single()
        org.junit.Assert.assertEquals("Вода", mark.text)
        org.junit.Assert.assertNotNull(mark.lat)
        compose.onNodeWithText("Вода").performScrollTo().assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(500)
        org.junit.Assert.assertTrue(vm.hikeGoals.plan.value.goals.isEmpty())
        compose.onNodeWithText("Выбрать целью").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        val goal = vm.hikeGoals.plan.value.goals.single()
        org.junit.Assert.assertEquals("Вода", goal.name)
        org.junit.Assert.assertEquals(mark.lat, goal.lat)
        org.junit.Assert.assertEquals(mark.lon, goal.lon)
        waitForMap { vm.demo.hikeTarget == mark.lat to mark.lon }
        goalsHeading().assertIsDisplayed()
        capture("live-mark-goal", withMenu = true)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun emulatorRebootFromSettingsContinuesTheRecentHike() {
        compose.mainClock.autoAdvance = false
        val app = RuntimeEnvironment.getApplication()
        check(app.getSharedPreferences("emulator-v2", 0).edit().remove("checkpoint").commit())
        runBlocking(Dispatchers.IO) { StoreDb.get(app).clearAllTables() }
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.runOnIdle { vm.repo.connect() }
        fun waitForState(phase: Int) {
            compose.waitUntil(timeoutMillis = 15_000) {
                compose.mainClock.advanceTimeBy(100)
                ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
                vm.repo.lifecycle.value?.phase == phase && vm.repo.statusFresh.value &&
                    (phase != HikeStateMsg.ACTIVE || vm.repo.status.value?.recording == true) &&
                    vm.repo.lifecycleFresh.value && !vm.repo.stats.value.syncing && !vm.repo.hikeBusy.value
            }
            compose.mainClock.advanceTimeBy(500)
        }
        waitForState(HikeStateMsg.IDLE)
        compose.onNodeWithText("Карта").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Цель на приборе").assertDoesNotExist()
        compose.onNodeWithText("Главная").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("standby-eyes").assertDoesNotExist()
        compose.onNodeWithTag("standby-time").assertIsDisplayed()
        compose.onNodeWithTag("logo-eyes").assertIsDisplayed()
        compose.onNodeWithText("ПРОЙДЕНО").assertDoesNotExist()
        capture("home-standby-time")
        compose.onNodeWithText("Начать поход").assertIsEnabled().performClick()
        waitForState(HikeStateMsg.ACTIVE)
        compose.onNodeWithTag("standby-eyes").assertDoesNotExist()
        compose.onNodeWithTag("logo-eyes").assertIsDisplayed()
        compose.onNodeWithText("ПРОЙДЕНО").assertIsDisplayed()
        capture("home-started-eyes")
        val hike = vm.repo.lifecycle.value!!.hike
        compose.onNodeWithText("Походы").performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            val number = vm.hikes.value?.firstOrNull { it.demo && it.hike == hike }?.number
            number != null && compose.onAllNodesWithText("Поход $number").fetchSemanticsNodes().isNotEmpty()
        }
        val number = vm.hikes.value!!.first { it.demo && it.hike == hike }.number
        compose.onNodeWithText("Поход $number").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("review-glass").assertIsDisplayed()
        compose.onNodeWithText("Идёт запись").assertIsDisplayed()
        // The archive can start another exchange while its first row loads. Advance
        // both clocks until the same recording is confirmed and the control is ready.
        val finish = hasContentDescription("Завершить поход") and androidx.compose.ui.test.isEnabled()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.lifecycle.value?.hike == hike && vm.repo.lifecycle.value?.phase == HikeStateMsg.ACTIVE &&
                vm.repo.statusFresh.value && vm.repo.lifecycleFresh.value && !vm.repo.stats.value.syncing &&
                compose.onAllNodes(finish).fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithContentDescription("Завершить поход").assertIsEnabled()
        capture("active-hike-controls")
        compose.mainClock.advanceTimeBy(5_000) // Не закрываем табло уведомлением предыдущего действия на снимке.
        compose.onNodeWithText("Карта").performClick()
        val recordingStatus = checkNotNull(vm.repo.status.value)
        compose.runOnIdle {
            check(recordingStatus.recording && vm.repo.link.value == LinkState.CONNECTED && vm.repo.supportsEconomy())
            vm.repo.status.value = recordingStatus.copy(
                lat = null, lon = null, positionSource = com.vabugeode.app.model.PositionSource.NONE,
                mode = PowerMode.MOVING,
            )
        }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("live-map-readings").assertIsDisplayed()
        compose.onNodeWithText("Данные актуальны").assertDoesNotExist()
        compose.onNodeWithContentDescription("Текущая позиция GPS").assertDoesNotExist()
        compose.onNodeWithText("Задать старт без GPS").assertDoesNotExist()
        compose.onNodeWithContentDescription("Стоянка на карте").assertDoesNotExist()
        val goalKey = HikeGoalKey(vm.repo.currentTransport.key, hike)
        compose.runOnIdle {
            vm.hikeGoals.add(goalKey, 60.1012, 30.502, GoalIcon.CIRCLE)
            vm.hikeGoals.add(goalKey, 60.1008, 30.507, GoalIcon.DIAMOND)
        }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Точки").assertDoesNotExist()
        compose.onNodeWithText("Метки и цели").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Точка 1 · активная").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Поднять точку 2").performClick()
        compose.mainClock.advanceTimeBy(200)
        org.junit.Assert.assertEquals(2, vm.hikeGoals.plan.value.activeId)
        compose.onNodeWithText("Точка 1 · активная").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(600)
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Значок точки 1").assertIsDisplayed()
            .performClick()
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(500)
        capture("goal-icon-picker", withMenu = true)
        compose.onNodeWithText("Круг").assertExists()
        compose.onNodeWithText("Круг").performClick()
        compose.mainClock.advanceTimeBy(300)
        org.junit.Assert.assertEquals(GoalIcon.CIRCLE, vm.hikeGoals.plan.value.goals.first().icon)
        capture("map-goals-sheet", withDialog = true)
        compose.onNodeWithContentDescription("Закрыть точки").performClick()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(500)
        val fix = recordingStatus.copy(
            statusSequence = ((vm.repo.status.value?.statusSequence ?: 0) + 1) and 0xffff,
            timeUtcMs = checkNotNull(vm.repo.status.value).timeUtcMs + 10_000,
            lat = 60.1008, lon = 30.507, positionSource = com.vabugeode.app.model.PositionSource.GPS,
            gps = recordingStatus.gps.copy(fix = GpsFix.FIX_3D, speedKmh = 7.4, spoof = false, uncertain = false, spoofMask = 0),
            mode = PowerMode.MOVING,
        )
        compose.runOnIdle { vm.repo.status.value = fix }
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(200)
        val speedReadout = hasAnyAncestor(hasTestTag("map-current-speed"))
        compose.onNode(speedReadout and androidx.compose.ui.test.hasText("7,4 км/ч")).assertIsDisplayed()
        compose.runOnIdle { vm.repo.status.value = fix.copy(timeUtcMs = fix.timeUtcMs + 1_000,
            lat = 60.10081, statusSequence = ((fix.statusSequence ?: 0) + 1) and 0xffff) }
        ShadowLooper.idleMainLooper()
        org.junit.Assert.assertEquals(1, vm.hikeGoals.plan.value.activeId)
        val savedTrack = vm.repo.track.value
        val campTime = checkNotNull(vm.repo.hikeStartMs.value) + (44 * 60 + 54) * 60_000L
        val sample = vm.demo.recorded().first.first().toTrackPoint()
        val route = listOf(0 to 0, 0 to 2, 1 to 3, 3 to 2, 4 to 0, 6 to -1) + List(5) { 6 to -1 }
        compose.runOnIdle {
            vm.repo.track.value = route.mapIndexed { i, (x, y) ->
                sample.copy(
                    tsUtcMs = campTime - (route.lastIndex - i) * 60_000L,
                    lat = 60.1 + y * .0005, lon = 30.5 + x * .001,
                    steps = minOf(i, 5) * 80, speedKmh = if (i <= 5) 2.0 + i * .8 else 0.0, hdop = -1.0,
                    src = com.vabugeode.app.model.PositionSource.GPS, spoof = false, uncertain = false,
                    breakBefore = false, measurementGap = false,
                )
            }
            vm.repo.status.value = recordingStatus.copy(
                timeUtcMs = campTime, lat = null, lon = null, steps = 400,
                positionSource = com.vabugeode.app.model.PositionSource.NONE, mode = PowerMode.CAMP,
            )
        }
        compose.waitUntil(5_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodes(speedReadout and androidx.compose.ui.test.hasText("0 км/ч")).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Скорость, км/ч").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Стоянка · точка в ${Fmt.time(campTime)}").assertIsDisplayed()
        compose.onNodeWithText("Длительность · 1 д 20:54").assertDoesNotExist()
        compose.onNode(speedReadout and androidx.compose.ui.test.hasText("0 км/ч")).assertIsDisplayed()
        compose.onNodeWithText("Последняя позиция", ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("Координаты GPS", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Последняя известная позиция").assertIsDisplayed()
        capture("map-live-camp")
        for (mode in listOf(PowerMode.ECONOMY, PowerMode.CRITICAL)) {
            compose.runOnIdle { vm.repo.status.value = checkNotNull(vm.repo.status.value).copy(mode = mode) }
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onNodeWithText("Стоянка · точка в ${Fmt.time(campTime)}").assertIsDisplayed()
            compose.onNode(speedReadout and androidx.compose.ui.test.hasText("0 км/ч")).assertIsDisplayed()
            compose.onNodeWithContentDescription("Последняя известная позиция").assertIsDisplayed()
        }
        checkStaticGpsStatus()
        compose.onNodeWithText("Стоянка · точка в ${Fmt.time(campTime)}").assertIsDisplayed()
        compose.onNodeWithText("К старту").assertDoesNotExist()
        compose.runOnIdle {
            vm.repo.track.value = savedTrack
            vm.repo.status.value = recordingStatus
        }
        compose.onNodeWithText("Главная").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Настройки").performClick()
        compose.mainClock.advanceTimeBy(500)
        // The clock is paused for the simulated GPS stream. Scroll and let the next
        // layout settle before touching the row, then wait for the settings page.
        val controls = compose.onNodeWithText("Эмулятор V2").performScrollTo()
        compose.mainClock.advanceTimeBy(300)
        controls.assertIsDisplayed().performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodesWithText("Проверка сбоев").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText("Проверка сбоев").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Сбой и перезапуск прибора").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.mainClock.advanceTimeBy(300)
        waitForState(HikeStateMsg.ACTIVE)
        org.junit.Assert.assertEquals(hike, vm.repo.lifecycle.value!!.hike)
        org.junit.Assert.assertTrue(vm.demo.recorded().first.any { it.src == 3 && it.breakBefore })
        compose.onNodeWithText("Идёт запись").assertIsDisplayed()
        compose.onNodeWithText("Незавершённый поход").assertDoesNotExist()
        capture("home-after-short-reboot")

        compose.runOnIdle { vm.demo.reboot(downtimeSeconds = 3_600) }
        waitForState(HikeStateMsg.RECOVERY)
        compose.onNodeWithText("Незавершённый поход").assertIsDisplayed()
        compose.onNodeWithText("Последний замер ·", substring = true).assertIsDisplayed()
        capture("home-after-long-reboot")
        compose.onNodeWithText("Продолжить поход").performClick()
        waitForState(HikeStateMsg.ACTIVE)
        compose.onNodeWithText("Идёт запись").assertIsDisplayed()
        compose.onNodeWithText("Продолжить поход?").assertDoesNotExist()
        org.junit.Assert.assertEquals(hike, vm.repo.lifecycle.value!!.hike)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun climateChamberRendersAndClearsWithoutChangingMeasurements() {
        val app = RuntimeEnvironment.getApplication()
        val preferences = app.getSharedPreferences("emulator-v2", 0)
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false, storage = object : EmulatorStorage {
            override fun load(): ByteArray? = null
            override fun save(bytes: ByteArray): Boolean =
                preferences.edit().putString("checkpoint", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        })
        demo.restart(historyMin = 88, live = false)
        org.junit.Assert.assertTrue(demo.checkpoint())
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.onNodeWithText("ПОЛИМЕР").assertExists()
        compose.waitUntil(timeoutMillis = 15_000) {
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            vm.repo.link.value == LinkState.CONNECTED && vm.repo.statusFresh.value && vm.repo.lifecycleFresh.value &&
                vm.repo.track.value.isNotEmpty() && !vm.repo.stats.value.syncing
        }
        org.junit.Assert.assertEquals(demo.hikeStartUtcSec * 1_000, vm.repo.hikeStartMs.value)
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("ПОЛИМЕР").assertExists()
        compose.onNodeWithText("Идёт запись").assertExists()
        val actual = vm.repo.status.value?.env?.tempRaw
        val extra = listOf(5, 0, -10, -20).map {
            com.vabugeode.app.ui.screens.Climate(it, com.vabugeode.app.ui.screens.GlassLight.DAY, clouds = 0)
        } + com.vabugeode.app.ui.screens.Climate(17, com.vabugeode.app.ui.screens.GlassLight.SUNSET, clouds = 0)
        (climates.values + extra).forEachIndexed { index, climate ->
            compose.runOnIdle { vm.climate.value = climate }
            compose.mainClock.advanceTimeBy(300)
            compose.onNodeWithText("Демо погоды ·", substring = true).assertIsDisplayed()
            capture("climate-$index")
            if (climate == climates["Метель"]) {
                val healthy = checkNotNull(vm.repo.status.value)
                compose.runOnIdle { vm.repo.status.value = healthy.copy(sdOk = false) }
                compose.mainClock.advanceTimeBy(500)
                compose.onNodeWithText("Запись не подтверждена").assertIsDisplayed()
                compose.onNodeWithTag("home-device-issue").assertIsDisplayed()
                capture("home-snow-sd")
                compose.runOnIdle { vm.repo.status.value = healthy }
                compose.mainClock.advanceTimeBy(500)
                compose.onNodeWithText("Идёт запись").assertIsDisplayed()
                org.junit.Assert.assertEquals(climate, vm.climate.value)
                capture("home-snow-restored")
            }
            if (index == 3) {
                compose.onNodeWithTag("climate-glass").performTouchInput {
                    swipe(androidx.compose.ui.geometry.Offset(width*.09f, height*.18f),
                        androidx.compose.ui.geometry.Offset(width*.90f, height*.38f), 400)
                }
                compose.mainClock.advanceTimeBy(200)
                capture("climate-wipe")
            }
        }
        compose.onNodeWithText("Демо погоды ·", substring = true).performClick()
        compose.mainClock.advanceTimeBy(300)
        org.junit.Assert.assertNull(vm.climate.value)
        org.junit.Assert.assertEquals(actual, vm.repo.status.value?.env?.tempRaw)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun finishOpensSavedReviewOnce() {
        val app = RuntimeEnvironment.getApplication()
        val preferences = app.getSharedPreferences("emulator-v2", 0)
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false, storage = object : EmulatorStorage {
            override fun load(): ByteArray? = null
            override fun save(bytes: ByteArray): Boolean =
                preferences.edit().putString("checkpoint", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        })
        demo.restart(historyMin = 88, live = false)
        org.junit.Assert.assertTrue(demo.checkpoint())
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.onNodeWithText("ПОЛИМЕР").assertExists()
        compose.waitUntil(timeoutMillis = 15_000) {
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            vm.repo.link.value == LinkState.CONNECTED && vm.repo.statusFresh.value && vm.repo.lifecycleFresh.value &&
                vm.repo.track.value.isNotEmpty() && !vm.repo.stats.value.syncing
        }
        org.junit.Assert.assertEquals(demo.hikeStartUtcSec * 1_000, vm.repo.hikeStartMs.value)
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("ПОЛИМЕР").assertExists()
        compose.onNodeWithText("Идёт запись").assertExists()
        compose.onNodeWithContentDescription("Завершить поход").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("finish-hike-confirm").performClick()
        compose.waitUntil(15000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(50)
            compose.onAllNodesWithTag("finish-eyes").fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(350)
        capture("finish-companion")
        compose.onNodeWithTag("logo-eyes").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithTag("finish-imprint", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Открыть отпечаток похода").assertDoesNotExist()
        capture("finish-imprint-reveal")
        compose.mainClock.advanceTimeBy(1900)
        capture("finish-imprint")
        compose.mainClock.advanceTimeBy(3800)
        compose.onNodeWithTag("finish-imprint", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Открыть отпечаток похода").assertIsDisplayed()
        compose.onNodeWithTag("logo-eyes").assertExists()
        compose.onNodeWithTag("finish-eyes").assertDoesNotExist()
        compose.onNodeWithTag("review-glass").assertIsDisplayed()
        compose.onNodeWithText("Начать поход").assertDoesNotExist()
        capture("finish-review")
        compose.onNodeWithContentDescription("Назад к походам").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("review-glass").assertDoesNotExist()
    }

    private fun arrivalAroundPendingCommand(twoPending: Boolean) {
        val vm = activeHome(freezeClock = true)
        val state = checkNotNull(vm.repo.status.value)
        val key = checkNotNull(vm.hikeGoals.plan.value.key)
        val goals = vm.hikeGoals
        fun sample(seq: Int) {
            compose.runOnIdle {
                vm.repo.status.value = state.copy(
                    timeUtcMs = state.timeUtcMs + 1000L * seq, statusSequence = seq,
                    lat = 60.0 + seq * 0.00001, lon = 30.0, recording = true,
                    positionSource = com.vabugeode.app.model.PositionSource.GPS,
                    gps = state.gps.copy(fix = GpsFix.FIX_3D, satsUsed = 7, hdop = 1.0,
                        spoof = false, uncertain = false, spoofMask = 0), alerts = 0,
                )
            }
            ShadowLooper.idleMainLooper()
        }
        compose.runOnIdle {
            goals.add(key, 60.0, 30.0, GoalIcon.CIRCLE, "Лагерь")
            vm.repo.lifecyclePending.value = true
        }
        sample(1)
        if (twoPending) sample(2)
        org.junit.Assert.assertEquals(1, goals.plan.value.activeId)
        org.junit.Assert.assertFalse(goals.plan.value.clearPending)
        compose.runOnIdle { vm.repo.lifecyclePending.value = false }
        ShadowLooper.idleMainLooper()
        sample(3)
        org.junit.Assert.assertEquals(1, goals.plan.value.activeId)
        sample(4)
        org.junit.Assert.assertTrue(goals.plan.value.goals.single().reached)
    }

    @Test fun noAutomaticArrivalWhileTheFinishResultIsUnknown() = arrivalAroundPendingCommand(true)

    @Test fun thePendingFixDoesNotCountAsANewSampleWhenTheHikeIsConfirmed() = arrivalAroundPendingCommand(false)

    private fun activeHome(
        scale: Float = 1f, seedHistory: Boolean = false, freezeClock: Boolean = false, historyMin: Int = 88,
    ): AppViewModel {
        if (scale != 1f) RuntimeEnvironment.setFontScale(scale)
        val app = RuntimeEnvironment.getApplication()
        val preferences = app.getSharedPreferences("emulator-v2", 0)
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false, storage = object : EmulatorStorage {
            override fun load(): ByteArray? = null
            override fun save(bytes: ByteArray): Boolean =
                preferences.edit().putString("checkpoint", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        })
        demo.restart(historyMin = historyMin, live = false)
        org.junit.Assert.assertTrue(demo.checkpoint())
        compose.mainClock.autoAdvance = false
        // Room is shared across Robolectric cases. Do not mix the previous hike with this checkpoint.
        runBlocking(Dispatchers.IO) { StoreDb.get(app).clearAllTables() }
        if (seedHistory) runBlocking(Dispatchers.IO) {
            val dao = StoreDb.get(app).dao()
            val names = listOf("Озёрная тропа", "К маяку", "Вдоль реки", "За перевалом",
                "Сосновый бор", "Северный берег", "Старый карьер", "Первая стоянка")
            names.forEachIndexed { index, name ->
                val sample = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
                sample.restart(historyMin = 35 + 17 * index,
                    day = java.time.LocalDate.now().minusDays(1L + index * 6), live = false)
                val start = sample.hikeStartUtcSec
                dao.putPoints(sample.recorded().first.map { point ->
                    PointRow("test-gadget", start, point.timeUtc, Codec.encode(point))
                })
                dao.putHike(HikeRow("test-gadget", start, name))
            }
        }
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val vm = AppViewModel(app)
        org.junit.Assert.assertEquals(demo.hikeStartUtcSec, vm.demo.hikeStartUtcSec)
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, scale)
            ) { VabuTheme { App(vm) } }
        }
        compose.onNodeWithText("ПОЛИМЕР").assertExists()
        compose.waitUntil(timeoutMillis = 15_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(16)
            vm.repo.link.value == LinkState.CONNECTED && vm.repo.statusFresh.value && vm.repo.lifecycleFresh.value &&
                vm.repo.hikeStartMs.value == demo.hikeStartUtcSec * 1_000 &&
                vm.repo.track.value.isNotEmpty() && !vm.repo.stats.value.syncing
        }
        if (freezeClock) {
            // Let outstanding virtual BLE packets reach the published track before checking the cursor.
            compose.runOnIdle { vm.demo.speed.value = 0 }
            val last = vm.demo.pointMsg(vm.demo.pointCount - 1).timeUtc * 1_000
            compose.waitUntil(5_000) {
                ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
                compose.mainClock.advanceTimeBy(16)
                vm.repo.track.value.lastOrNull()?.tsUtcMs == last
            }
        }
        org.junit.Assert.assertEquals(demo.hikeStartUtcSec * 1_000, vm.repo.hikeStartMs.value)
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("ПОЛИМЕР").assertExists()
        compose.onNodeWithText("Идёт запись").assertExists()
        return vm
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun homePaceOnTheGlassMatchesTheFullChartAndKeepsForecast() {
        val vm = activeHome(freezeClock = true, historyMin = 102)
        val track = vm.repo.track.value
        val trace = com.vabugeode.app.data.paceTrace(track, vm.pdrSettings.value.strideCm / 100.0)
        val value = Fmt.pace(trace.samples.last().second.toInt())
        compose.onNodeWithTag("home-dial").performClick()
        compose.runOnIdle { vm.weatherUpdates.state.value = com.vabugeode.app.data.WeatherUpdates.State.NO_LOCATION }
        settleHomeTransition()
        compose.onNodeWithTag("home-dial").assert(androidx.compose.ui.test.hasText(value, substring = true))
        compose.onNodeWithText("Санкт-Петербург · обн.", substring = true).assertIsDisplayed()
        assertMotionAboveNavigation()
        compose.onNodeWithText("Без остановки").assertIsDisplayed()
        compose.onNodeWithText("42 мин").assertIsDisplayed()
        compose.onNodeWithText("ТЕМП · 30 МИН").assertIsDisplayed()
        compose.onNodeWithText("Темп ровный").assertIsDisplayed()
        compose.onAllNodesWithText("мин/км", substring = true).assertCountEquals(1)
        capture("pace-home")
        compose.onNodeWithTag("home-chart").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Графики").assertIsSelected()
        compose.onNodeWithTag("chart-primary").assert(androidx.compose.ui.test.hasText("Темп"))
        compose.onAllNodesWithText(value).fetchSemanticsNodes().let { org.junit.Assert.assertTrue(it.isNotEmpty()) }
        compose.onNodeWithText("Темп ровный").assertIsDisplayed()
        capture("pace-full")
        compose.onNodeWithTag("chart-period-1").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Темп ровный").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun solarArcSurvivesCriticalBatteryByDayAndNight() {
        val vm = activeHome(freezeClock = true)
        val status = checkNotNull(vm.repo.status.value)
        // Keep the track and clock fixed. Opposite longitudes give local noon and midnight.
        val noon = 180.0 - (status.timeUtcMs % 86_400_000L) / 240_000.0
        val midnight = if (noon >= 0) noon - 180 else noon + 180
        fun checkArc(percent: Int, longitude: Double, title: String) {
            compose.runOnIdle {
                vm.repo.status.value = status.copy(
                    lat = 45.0, lon = longitude, timeSynced = true,
                    power = status.power.copy(percent = percent, charging = false, hoursLeft = 0.0),
                )
            }
            compose.waitUntil(10_000) {
                settleHomeTransition()
                compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("home-sun").assertIsDisplayed()
            if (percent < 5) compose.onNodeWithTag("home-device-issue").assertIsDisplayed()
        }
        checkArc(5, noon, "До заката")
        checkArc(4, noon, "До заката")
        checkArc(0, noon, "До заката")
        capture("home-solar-zero-day")
        checkArc(0, midnight, "До восхода")
        capture("home-solar-zero-night")
        compose.runOnIdle { vm.repo.status.value = status.copy(timeSynced = false) }
        settleHomeTransition()
        compose.onNodeWithTag("home-sun").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun holdingHomeChartDoesNotPaintAnOverlayAndReleaseOpensCharts() {
        activeHome(freezeClock = true)
        settleHomeTransition()
        val chart = compose.onNodeWithTag("home-chart").assertIsDisplayed()
        fun chartPixels(): Bitmap {
            val bounds = chart.fetchSemanticsNode().boundsInWindow
            val bitmap = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
            compose.runOnUiThread {
                val canvas = Canvas(bitmap)
                canvas.translate(-bounds.left, -bounds.top)
                compose.activity.window.decorView.draw(canvas)
            }
            return bitmap
        }
        val before = chartPixels()
        chart.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(250)
        capture("home-chart-held")
        org.junit.Assert.assertTrue("Touch must leave the graph unchanged", before.sameAs(chartPixels()))
        chart.performTouchInput { up() }
        settleHomeTransition()
        compose.onNodeWithText("Графики").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun opensDaylightFromTheInstrumentWithoutSwitchingTabs() {
        activeHome(freezeClock = true)
        val button = compose.onNodeWithTag("daylight-open")
        compose.waitUntil(10_000) {
            settleHomeTransition()
            compose.onAllNodesWithTag("daylight-open").fetchSemanticsNodes().isNotEmpty()
        }
        button.assertIsDisplayed().performClick()
        compose.mainClock.autoAdvance = true
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Световой день").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть расчёт").performClick()
        compose.mainClock.advanceTimeBy(600)
        button.assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun narrowHomeAtLargeText() = checkHomeScale(1.5f, "home-150")

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun largeHomeText() = checkHomeScale(2f, "home-200")

    // Advance the Android window traversal as well as Compose's animation clock.
    private fun settleHomeTransition() {
        compose.mainClock.advanceTimeBy(350)
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun checkHomeScale(scale: Float, name: String) {
        val vm = activeHome(scale)
        compose.onNodeWithText("ДЕМО").assertIsDisplayed()
        compose.onNodeWithText("Без остановки").assertIsDisplayed()
        capture(name)
        compose.runOnIdle {
            vm.repo.status.value = checkNotNull(vm.repo.status.value).copy(sdOk = false)
        }
        compose.mainClock.advanceTimeBy(400)
        val warning = compose.onNodeWithTag("home-device-issue").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val pause = compose.onNodeWithText("Пауза").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(warning.bottom <= pause.top)
        compose.onNodeWithText("Запись не подтверждена").assertIsDisplayed()
        compose.onNodeWithText("Идёт запись").assertDoesNotExist()
        capture("$name-sd")
        compose.runOnIdle {
            vm.repo.status.value = checkNotNull(vm.repo.status.value).copy(recording = false)
        }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("home-device-issue").assertIsDisplayed()
        compose.onNodeWithText("Продолжить").assertIsDisplayed()
        compose.onNodeWithContentDescription("Завершить поход").performClick()
        settleHomeTransition()
        capture("$name-finish", withDialog = true)
        compose.onNodeWithText("Вернуться").assertIsDisplayed()
        compose.onNodeWithTag("finish-hike-confirm").assertIsDisplayed()
    }

    private fun assertMotionAboveNavigation() {
        val summary = compose.onNodeWithTag("home-motion-summary").assertIsDisplayed().getUnclippedBoundsInRoot()
        val navigation = compose.onNodeWithText("Главная").getUnclippedBoundsInRoot()
        org.junit.Assert.assertTrue("Сводка движения $summary должна быть выше меню $navigation",
            summary.bottom < navigation.top)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun homePowerReportsChargeAndHandlesMissingEstimate() {
        val vm = activeHome()
        val status = checkNotNull(vm.repo.status.value)
        val power = status.power
        capture("home-medium")
        assertMotionAboveNavigation()
        compose.onNodeWithText(Fmt.batteryRunTime(power)).assertIsDisplayed()
        val load = BatteryLoad(ForecastState.READY, 105.5, null, 105.5, 110.0, 0)
        compose.runOnIdle { vm.repo.status.value = status.copy(power = power.copy(
            percent = 90, currentMa = 110.0, voltage = 4.05, hoursLeft = 42.7, load = load)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("≈ 1 д 19 ч").assertIsDisplayed()
        compose.onNodeWithTag("home-battery").assertHasNoClickAction()
        compose.onNodeWithText("до разряда", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Средний ток", substring = true).assertDoesNotExist()
        capture("home-power-load")
        compose.runOnIdle { vm.repo.status.value = status.copy(power = power.copy(charging = true)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Заряжается").assertIsDisplayed()
        compose.onNodeWithText("до разряда", substring = true).assertDoesNotExist()
        capture("home-power-charging")
        compose.runOnIdle { vm.repo.status.value = status.copy(power = power.copy(hoursLeft = Double.NaN)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Время неизвестно").assertIsDisplayed()
        compose.runOnIdle { vm.repo.status.value = status.copy(power = power.copy(voltage = Double.NaN)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Заряд неизвестен").assertIsDisplayed()
        compose.onNodeWithText("до разряда", substring = true).assertDoesNotExist()
        capture("home-power-unknown")
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp-xhdpi")
    fun pausedHomeSunAndGlassFollowDeviceTimeThroughSunset() {
        val vm = activeHome(freezeClock = true)
        val st = checkNotNull(vm.repo.status.value)
        val noon = 180.0 - (st.timeUtcMs % 86_400_000L) / 240_000.0
        val initial = st.copy(lat = 45.0, lon = noon, timeSynced = true)
        val sunset = solarWindow(vm.repo.hikeStartMs.value, initial)!!.calculate()
            .next(SunSchedule.Kind.SUNSET, st.timeUtcMs)!!.timeMs
        compose.runOnIdle { vm.repo.status.value = initial }
        compose.waitUntil(5_000) {
            settleHomeTransition()
            vm.sun.value?.next(SunSchedule.Kind.SUNSET, st.timeUtcMs)?.timeMs == sunset
        }
        val paused = initial.copy(recording = false, positionSource = PositionSource.NONE,
            gps = initial.gps.copy(fix = GpsFix.OFF, satsUsed = 0, speedKmh = 0.0), lat = null, lon = null)
        fun checkTime(offsetMinutes: Int, title: String, light: GlassLight) {
            val time = sunset + offsetMinutes * 60_000L
            compose.runOnIdle { vm.repo.status.value = paused.copy(timeUtcMs = time) }
            settleHomeTransition()
            compose.onNodeWithTag("home-sun").assertIsDisplayed()
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText("Запись на паузе").assertIsDisplayed()
            compose.onNodeWithText("GPS: выключен").assertIsDisplayed()
            org.junit.Assert.assertNull(vm.repo.status.value?.lat)
            org.junit.Assert.assertEquals(light, glassScene(vm.sun.value, time, 9.0, true, null, time).light)
        }
        checkTime(-22, "До заката", GlassLight.SUNSET)
        compose.onNodeWithText(Fmt.activityDuration(22 * 60_000L)).assertIsDisplayed()
        checkTime(-9, "До заката", GlassLight.SUNSET)
        compose.onNodeWithText(Fmt.activityDuration(9 * 60_000L)).assertIsDisplayed()
        capture("pause-sunset")
        checkTime(120, "До восхода", GlassLight.NIGHT)
        capture("pause-night")
        compose.onNodeWithTag("daylight-open").performClick()
        compose.mainClock.autoAdvance = true
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("По последней позиции до паузы").assertIsDisplayed()
        compose.onNodeWithText("Ближайший восход", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp-xhdpi")
    fun pausedHomeKeepsForecastUnderReadings() {
        val vm = activeHome()
        compose.waitUntil(5_000) {
            settleHomeTransition()
            compose.onAllNodesWithTag("home-sun").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Пауза").performClick()
        compose.waitUntil(5_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(16)
            vm.repo.status.value?.recording == false
        }
        settleHomeTransition()
        compose.onNodeWithText("Запись на паузе").assertIsDisplayed()
        compose.onNodeWithText("Акселерометр MPU6050 не отвечает", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Продолжить").assertIsDisplayed()
        compose.onNodeWithText("Санкт-Петербург").assertIsDisplayed()
        compose.onNodeWithText("GPS: выключен").assertIsDisplayed()
        compose.onNodeWithTag("home-sun").assertIsDisplayed()
        compose.onNodeWithTag("daylight-open").assertIsDisplayed()
        capture("home-paused-forecast")
        compose.onNodeWithTag("home-forecast").performClick()
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("Осадки 0%").assertExists()
        compose.onNodeWithTag("home-forecast").performClick()
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("Осадки 0%").assertDoesNotExist()
        val paused = checkNotNull(vm.repo.status.value)
        compose.runOnIdle { vm.repo.status.value = paused.copy(power = paused.power.copy(percent = 4, charging = false)) }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("Запись на паузе").assertIsDisplayed()
        compose.onNodeWithText("Критический заряд").assertDoesNotExist()
        compose.onNodeWithContentDescription("Критическая проблема устройства").assertExists()
        capture("home-paused-issue")
        compose.onNodeWithTag("home-device-issue").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Устройство").assertIsSelected()
        compose.onNodeWithText("Критический заряд").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp-xhdpi")
    fun chartPlaceholderFollowsRecordingAndSampleCount() {
        val vm = activeHome(freezeClock = true)
        val saved = vm.repo.track.value
        val status = checkNotNull(vm.repo.status.value)
        compose.runOnIdle { vm.repo.track.value = emptyList() }
        compose.onNodeWithText("Графики").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Ждём первый замер").assertIsDisplayed()
        compose.onNodeWithText("Прошлые походы").assertDoesNotExist()
        capture("charts-await-first")
        compose.runOnIdle { vm.repo.track.value = saved.take(1) }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Ждём второй замер").assertIsDisplayed()
        compose.onNodeWithText("Первый замер в ${Fmt.time(saved.first().tsUtcMs)}").assertIsDisplayed()
        capture("charts-await-second")
        val active = checkNotNull(vm.repo.lifecycle.value)
        for (count in 0..1) {
            compose.runOnIdle {
                vm.repo.track.value = saved.take(count)
                vm.repo.lifecycle.value = active.copy(phase = HikeStateMsg.ENDED)
            }
            compose.mainClock.advanceTimeBy(100)
            compose.onNodeWithText("Поход завершён").assertIsDisplayed()
            compose.onNodeWithText(if (count == 0) "Нет замеров для графика." else "Один замер. Для графика нужны два.")
                .assertIsDisplayed()
            compose.onNodeWithText("Прошлые походы").assertDoesNotExist()
            compose.onNodeWithText("Открыть походы").assertDoesNotExist()
            compose.onNodeWithText("Посмотрите сохранённую запись.").assertDoesNotExist()
            capture("charts-ended-$count")
        }
        compose.runOnIdle { vm.repo.lifecycle.value = active }
        compose.runOnIdle { vm.repo.status.value = status.copy(recording = false) }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Запись на паузе").assertIsDisplayed()
        compose.runOnIdle { vm.repo.lifecycle.value = vm.repo.lifecycle.value!!.copy(phase = HikeStateMsg.RECOVERY) }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Поход прерван").assertIsDisplayed()
        compose.runOnIdle {
            vm.repo.lifecycle.value = vm.repo.lifecycle.value!!.copy(phase = HikeStateMsg.ACTIVE)
            vm.repo.status.value = status
            vm.repo.link.value = LinkState.DISCONNECTED
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("К устройству").assertIsDisplayed()
        compose.onNodeWithText("Ждём второй замер").assertDoesNotExist()
        compose.runOnIdle {
            vm.repo.link.value = LinkState.CONNECTED
            vm.repo.track.value = saved.take(2)
        }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("За поход").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun deviceSignalRequiresConfirmation() = deviceSignal(1f, "normal", send = true)

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun deviceSignalDisappearsOnDisconnect() = deviceSignal(2f, "large", send = false)

    private fun deviceSignal(scale: Float, name: String, send: Boolean) {
        RuntimeEnvironment.setFontScale(scale)
        val app = RuntimeEnvironment.getApplication()
        val key = "AA:BB:CC:DD:EE:01"
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        val bluetooth = app.getSystemService(android.bluetooth.BluetoothManager::class.java)
        Shadows.shadowOf(bluetooth.adapter).setState(android.bluetooth.BluetoothAdapter.STATE_ON)
        app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", key).commit()
        val vm = AppViewModel(app)
        val gadget = com.vabugeode.app.data.HikeLifecycleTest.Gadget()
        var writes = 0
        val wire = object : com.vabugeode.app.transport.Transport by gadget {
            override val key = "AA:BB:CC:DD:EE:01"
            override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
                if (Codec.decodeCmd(data) != com.vabugeode.app.protocol.Cmd.Find)
                    return gadget.sendOnce(data, allowed, submitted)
                if (!allowed()) return false
                writes++
                submitted()
                gadget.emit(com.vabugeode.app.protocol.AckMsg(6, 0))
                return true
            }
        }
        compose.mainClock.autoAdvance = false
        vm.repo.use(wire)
        vm.link.selectedId.value = key
        vm.link.selectedName.value = "ПОЛИМЕР"
        compose.setContent { VabuTheme { App(vm) } }
        compose.runOnIdle {
            vm.repo.use(wire)
            vm.repo.connect()
        }
        fun waitFor(predicate: () -> Boolean) {
            compose.waitUntil(20_000) {
                ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
                compose.mainClock.advanceTimeBy(100)
                predicate()
            }
        }
        waitFor { vm.repo.firmwareConfirmed.value }
        compose.onNodeWithText("Устройство").performClick()
        waitFor { compose.onAllNodesWithContentDescription("Найти по звуку").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(400)
        capture("find-$name")
        compose.onNodeWithContentDescription("Найти по звуку").assertIsDisplayed().performClick()
        waitFor { compose.onAllNodesWithText("Подать сигнал").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(950)
        compose.onNodeWithText("Подать сигнал").assertIsDisplayed()
        capture("find-confirm-$name", withDialog = true)
        org.junit.Assert.assertEquals(0, writes)
        if (!send) {
            compose.runOnIdle { gadget.disconnect() }
            waitFor { compose.onAllNodesWithText("Подать сигнал").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithContentDescription("Найти по звуку").assertDoesNotExist()
            org.junit.Assert.assertEquals(0, writes)
            return
        }
        compose.onNodeWithText("Подать сигнал").performClick()
        waitFor { compose.onAllNodesWithContentDescription("Прибор принял команду").fetchSemanticsNodes().isNotEmpty() }
        org.junit.Assert.assertEquals(1, writes)
        compose.mainClock.advanceTimeBy(400)
        capture("find-sent-$name")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun transferHeaderKeepsProgressReadableAtDoubleScale() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01").commit()
        val vm = AppViewModel(app)
        vm.repo.use(com.vabugeode.app.transport.NoTransport)
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)
            ) { VabuTheme { App(vm) } }
        }
        compose.runOnIdle {
            vm.repo.link.value = LinkState.CONNECTED
            val progress = vm.repo.transfer as kotlinx.coroutines.flow.MutableStateFlow
            progress.value = com.vabugeode.app.data.TransferProgress(com.vabugeode.app.data.TransferStage.TRACK, 7L)
        }
        compose.mainClock.advanceTimeBy(300)
        val label = compose.onNodeWithText("Трек · 7", useUnmergedTree = true).assertIsDisplayed()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        capture("transfer-header-narrow")
        val layout = layouts.single()
        val bounds = label.fetchSemanticsNode().boundsInRoot
        // A non-wrapping paragraph can be wider than its visible line.
        org.junit.Assert.assertEquals(1, layout.lineCount)
        org.junit.Assert.assertEquals("Трек · 7".length, layout.getLineEnd(0, visibleEnd = true))
        org.junit.Assert.assertFalse(layout.isLineEllipsized(0))
        org.junit.Assert.assertTrue(layout.getLineRight(0) <= bounds.width + 1f)
        org.junit.Assert.assertTrue("Clipped progress label", layout.getLineBottom(0) <= bounds.height + 1f)
        label.performClick()
        compose.mainClock.advanceTimeBy(420)
        compose.onNodeWithText("Устройство").assertIsSelected()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun deviceHeaderFitsOnNarrowPhone() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01").commit()
        val vm = AppViewModel(app)
        vm.repo.use(com.vabugeode.app.transport.NoTransport)
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)
            ) { VabuTheme { App(vm) } }
        }
        val source = compose.onNodeWithText("УСТРОЙСТВО").assertIsDisplayed()
        val logo = compose.onNodeWithText("ПОЛИМЕР").assertIsDisplayed()
        val settings = compose.onNodeWithContentDescription("Настройки").assertIsDisplayed()
        val offline = compose.onNodeWithText("Нет связи").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithText("Устройство →").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(action.top >= offline.bottom)
        org.junit.Assert.assertTrue(source.fetchSemanticsNode().boundsInRoot.left >= logo.fetchSemanticsNode().boundsInRoot.right)
        org.junit.Assert.assertTrue(source.fetchSemanticsNode().boundsInRoot.right <= settings.fetchSemanticsNode().boundsInRoot.left)
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        source.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        capture("header-device-narrow")
        val layout = layouts.single()
        // For a plain, non-wrapping Text, the semantics paragraph can span
        // the entire available column. Check the rendered line itself.
        org.junit.Assert.assertEquals(1, layout.lineCount)
        org.junit.Assert.assertEquals("УСТРОЙСТВО".length, layout.getLineEnd(0, visibleEnd = true))
        org.junit.Assert.assertFalse(layout.isLineEllipsized(0))
        org.junit.Assert.assertTrue(layout.getLineLeft(0) >= 0 && layout.getLineRight(0) <= layout.size.width)
        org.junit.Assert.assertTrue(layout.getLineBottom(0) <= layout.size.height)
        compose.onNodeWithTag("logo-eyes").performClick()
        compose.mainClock.advanceTimeBy(140)
        compose.onNodeWithContentDescription("Спутник").assertIsDisplayed()
        app.getSharedPreferences("pocket-eyes", 0).edit().putBoolean("motion", false).commit()
        compose.waitForIdle()
        compose.onNodeWithTag("logo-eyes").assertHasNoClickAction()
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp-xhdpi")
    fun homeOpensSensorChartAndKeepsContext() {
        // This checks the cursor against a fixed last sample across tab changes.
        // At the normal demo speed a new sample can arrive during navigation.
        val vm = activeHome(freezeClock = true)
        val lastPoint = vm.repo.track.value.last().tsUtcMs
        capture("home-weather-compact")
        compose.onNodeWithTag("home-forecast").performClick()
        compose.mainClock.advanceTimeBy(650)
        compose.onNodeWithText("Осадки 70%").assertIsDisplayed()
        compose.onNodeWithText("Осадки 0%").assertIsDisplayed()
        compose.onRoot().performTouchInput { swipe(start = center, end = center.copy(y = height * .92f)) }
        settleHomeTransition()
        compose.onNodeWithText("ДАВЛЕНИЕ").assertIsDisplayed()
        compose.onNodeWithText("ДАВЛЕНИЕ").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Графики").assertIsSelected()
        capture("home-pressure")
        compose.onNodeWithText("Давление").assertIsDisplayed()
        compose.onNodeWithText("Главная").performClick()
        settleHomeTransition()
        compose.onNodeWithText("ДАВЛЕНИЕ").assertIsDisplayed()
        // Advance the frozen Compose clock explicitly while scrolling the expanded panel.
        compose.onRoot().performTouchInput { swipeUp(startY = height * .78f, endY = height * .32f) }
        settleHomeTransition()
        compose.onNodeWithText("Осадки 0%").assertIsDisplayed()
        capture("home-expanded-forecast")
        compose.onNodeWithText("Осадки 70%").assertIsDisplayed()
        compose.onNodeWithText("Графики").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Давление").assertIsDisplayed()
        compose.onNodeWithContentDescription("Приблизить график").performClick()
        compose.onNodeWithContentDescription("Предыдущий замер").performClick()
        settleHomeTransition()
        compose.onNodeWithText("К последнему").assertIsDisplayed()
        compose.onNodeWithText("Карта").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Графики").performClick()
        settleHomeTransition()
        compose.onNodeWithContentDescription("Настройки").performClick()
        settleHomeTransition()
        compose.onNodeWithContentDescription("Назад").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Давление").assertIsDisplayed()
        compose.onNodeWithText("К последнему").assertIsDisplayed()
        compose.onNodeWithContentDescription("Показать весь период").assertIsEnabled()
        capture("tabs-chart-return")
        org.junit.Assert.assertEquals(lastPoint, vm.repo.track.value.last().tsUtcMs)
        compose.onNodeWithContentDescription("Следующий замер").performClick()
        settleHomeTransition()
        compose.onNodeWithContentDescription("Следующий замер").assertIsNotEnabled()
        compose.onNodeWithText("К последнему").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Последний замер").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun activeHikeMenuNeverOffersDeletion() {
        val vm = activeHome()
        val start = vm.demo.hikeStartUtcSec
        compose.onNodeWithText("Походы").performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            val number = vm.hikes.value?.firstOrNull { it.demo && it.hike == start }?.number
            number != null && compose.onAllNodesWithText("Поход $number").fetchSemanticsNodes().isNotEmpty()
        }
        val hike = vm.hikes.value!!.first { it.demo && it.hike == start }
        compose.onNodeWithText("Поход ${hike.number}").performClick()
        settleHomeTransition()
        compose.onNodeWithContentDescription("Действия с походом").performClick()
        settleHomeTransition()
        compose.onNodeWithText("Переименовать поход").assertIsDisplayed()
        compose.onNodeWithText("Скопировать итоги").assertDoesNotExist()
        compose.onNodeWithText("Удалить поход").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-xhdpi")
    fun hikeListRetainsPositionAndSearch() {
        activeHome(seedHistory = true)
        compose.onNodeWithText("Походы").performClick()
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(150)
            compose.onAllNodesWithTag("hike-search-toggle").fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("hike-list").performScrollToNode(androidx.compose.ui.test.hasText("Первая стоянка"))
        compose.mainClock.advanceTimeBy(700)
        val hike = compose.onNodeWithText("Первая стоянка")
        val top = hike.fetchSemanticsNode().boundsInRoot.top
        capture("tabs-list-scrolled")
        hike.performClick()
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithContentDescription("Назад к походам").performClick()
        compose.mainClock.advanceTimeBy(500)
        org.junit.Assert.assertEquals(top, hike.fetchSemanticsNode().boundsInRoot.top, 2f)
        capture("tabs-list-return")
        compose.onNodeWithTag("hike-list").performScrollToNode(hasTestTag("hike-search-toggle"))
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithContentDescription("Поиск походов").assertIsDisplayed().performClick()
        compose.onNodeWithText("Название или дата").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("берег")) }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Карта").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Походы").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Очистить поиск").assertIsDisplayed()
        compose.onNodeWithText("Первая стоянка").assertDoesNotExist()
        compose.onNodeWithText("Северный берег").assertIsDisplayed()
        capture("tabs-list-search")
        compose.onNodeWithText("Северный берег").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Назад к походам").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Северный берег").assertIsDisplayed()
        compose.onNodeWithText("Первая стоянка").assertDoesNotExist()
        compose.onNodeWithContentDescription("Очистить поиск").performClick()
        compose.onNodeWithText("Озёрная тропа").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun tabsWithLargeText() = checkTabs(2f, "tabs-200")

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun tabsOnSmallPhone() = checkTabs(1.5f, "tabs-150")

    @Test
    @Config(qualifiers = "w393dp-h873dp-xhdpi")
    fun tabsWhileRecording() = checkTabs(1f, "tabs")

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun mapLegendStaysVisibleWithLargeText() = checkMapLegend(1.5f, "map-150")

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun mapLegendStaysVisibleAtDoubleTextSize() = checkMapLegend(2f, "map-200")

    private fun checkStaticGpsStatus() {
        val status = compose.onNodeWithTag("map-gps-status")
        status.assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithTag("map-position").assertDoesNotExist()
        compose.onNodeWithContentDescription("Показать подробности").assertDoesNotExist()
        compose.onNodeWithContentDescription("Свернуть подробности").assertDoesNotExist()
        status.performTouchInput { click(Offset(width * .94f, height * .5f)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Длительность ·", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Замер ", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("map-distance").assertIsDisplayed()
        compose.onNodeWithTag("map-current-speed").assertIsDisplayed()
    }

    private fun checkMapLegend(scale: Float, name: String) {
        activeHome(scale = scale, freezeClock = true)
        compose.onNodeWithText("Карта").performClick()
        settleHomeTransition()
        val legend = hasAnyAncestor(hasTestTag("live-map-legend"))
        fun fullyVisible(node: androidx.compose.ui.test.SemanticsNodeInteraction) {
            val n = node.assertIsDisplayed().fetchSemanticsNode()
            org.junit.Assert.assertEquals(n.size.height.toFloat(), n.boundsInRoot.height, 1f)
            org.junit.Assert.assertEquals(n.size.width.toFloat(), n.boundsInRoot.width, 1f)
        }
        fun checkLegend() {
            for (label in listOf("Старт", "Участок без GPS", "Точка трека", "Стоянка", "Последняя позиция")) {
                fullyVisible(compose.onNode(legend and androidx.compose.ui.test.hasText(label, substring = true)))
            }
        }
        checkLegend()
        fullyVisible(compose.onNodeWithContentDescription("Метки и цели"))
        fullyVisible(compose.onNodeWithTag("map-distance"))
        fullyVisible(compose.onNodeWithTag("map-current-speed"))
        capture(name)
        fullyVisible(compose.onNodeWithTag("map-gps-status"))
        checkStaticGpsStatus()
        checkLegend()
        compose.onNodeWithTag("live-map-readings").performTouchInput { swipeUp() }
        settleHomeTransition()
        checkLegend()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("Метки и цели").performClick()
        compose.mainClock.advanceTimeBy(600)
        goalsHeading().assertIsDisplayed()
        capture("$name-goals", withDialog = true)
        compose.onNodeWithText("Новая метка").performScrollTo().assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Ввести координаты").performScrollTo().assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Широта").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Сохранить на телефоне").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Отмена").assertDoesNotExist()
        compose.onNodeWithText("Выбрать на карте").assertDoesNotExist()
        capture("$name-coordinates", withDialog = true)
    }

    private fun checkTabs(scale: Float, name: String) {
        val vm = activeHome(scale, seedHistory = true, freezeClock = true)
        fun select(label: String) {
            compose.onNodeWithText(label).performClick()
            settleHomeTransition()
            compose.onNodeWithText("ДЕМО").assertIsDisplayed()
        }
        val original = checkNotNull(vm.repo.status.value)
        compose.runOnIdle {
            vm.repo.status.value = original.copy(sdOk = false, gps = original.gps.copy(fix = GpsFix.SEARCHING))
        }
        select("Карта")
        compose.onNodeWithContentDescription("Текущая позиция GPS").assertDoesNotExist()
        compose.onNodeWithContentDescription("Последняя известная позиция").assertIsDisplayed()
        compose.onNodeWithText("Точки").assertDoesNotExist()
        compose.onNodeWithText("Точка трека").assertIsDisplayed()
        compose.onNodeWithText("Участок без GPS", substring = true).assertExists()
        capture("$name-map")
        if (scale > 1f) {
            compose.runOnIdle {
                vm.repo.status.value = original.copy(
                    distanceKm = 12345.6, lat = 60.1, lon = 30.5,
                    positionSource = com.vabugeode.app.model.PositionSource.GPS, mode = PowerMode.MOVING,
                    gps = original.gps.copy(fix = GpsFix.FIX_3D, speedKmh = 123.4, spoof = false, uncertain = false, spoofMask = 0),
                )
            }
            compose.mainClock.advanceTimeBy(300)
            capture("$name-map-long")
            for (tag in listOf("map-distance", "map-current-speed")) {
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                val text = if (tag == "map-distance") "12345,6 км" else "123,4 км/ч"
                compose.onNode(hasAnyAncestor(hasTestTag(tag)) and androidx.compose.ui.test.hasText(text))
                    .assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                org.junit.Assert.assertFalse(layouts.single().hasVisualOverflow)
            }
        }
        if (scale == 1f) {
            val history = vm.repo.track.value
            compose.runOnIdle { vm.repo.track.value = emptyList() }
            settleHomeTransition()
            compose.onNodeWithText("позиции нет", substring = true).assertIsDisplayed()
            compose.onNodeWithContentDescription("Последняя известная позиция").assertDoesNotExist()
            capture("tabs-map-empty")
            compose.runOnIdle {
                vm.repo.track.value = history
                vm.repo.status.value = original.copy(
                    gps = original.gps.copy(fix = GpsFix.FIX_3D, spoof = false, uncertain = false, spoofMask = 0),
                    positionSource = com.vabugeode.app.model.PositionSource.GPS,
                    lat = history.last().lat, lon = history.last().lon, mode = PowerMode.CAMP,
                )
            }
            settleHomeTransition()
            compose.onNodeWithContentDescription("Стоянка на карте").assertIsDisplayed()
            capture("tabs-camp-fix")
            compose.runOnIdle { vm.repo.status.value = original }
        }
        select("Графики")
        compose.onNodeWithText("За поход").assertIsDisplayed()
        capture("$name-charts")
        select("Походы")
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodesWithTag("hike-search-toggle").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitUntil(10_000) {
            settleHomeTransition()
            compose.onAllNodesWithTag("archive-imprint", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("archive-imprint-loading", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Название или дата").assertDoesNotExist()
        compose.onNodeWithText("Достижения").assertDoesNotExist()
        capture("$name-list")
        compose.runOnIdle { vm.repo.status.value = original.copy(sdOk = false) }
        select("Устройство")
        compose.onNodeWithText("Синхронизация завершена").assertDoesNotExist()
        capture("$name-device")
        compose.runOnIdle { vm.repo.status.value = original }
        settleHomeTransition()
        capture("$name-normal")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun opensWithSavedActiveEmulatorHike() {
        val vm = activeHome()
        val status = checkNotNull(vm.repo.status.value)
        val start = checkNotNull(vm.repo.hikeStartMs.value)
        compose.onNodeWithText(Fmt.duration(status.timeUtcMs - start)).assertIsDisplayed()
        compose.onNodeWithContentDescription("Длительность похода").assertIsDisplayed()
        compose.onNodeWithText("ПРОЙДЕНО").assertIsDisplayed()
        compose.onNodeWithText("Без остановки").assertIsDisplayed()
        val finish = compose.onNodeWithContentDescription("Завершить поход").fetchSemanticsNode().boundsInRoot
        val pause = compose.onNodeWithText("Пауза").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("Пауза слева от завершения", pause.right <= finish.left)
        org.junit.Assert.assertEquals(finish.height, pause.height, 1f)
        // The general screenshot helper advances Android by six seconds.
        // Capture the verified live state before it can age into the offline view.
        settleHomeTransition()
        compose.onNodeWithText("Идёт запись").assertIsDisplayed()
        capture("home-console-live")
        assertMotionAboveNavigation()
        captureMotionReadout(vm, 22, PowerMode.MOVING, "home-pace-short")
        captureMotionReadout(vm, 52, PowerMode.CAMP, "home-pace-stopped")
        val current = checkNotNull(vm.repo.status.value)
        val gps = compose.onNodeWithTag("home-gps").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val battery = compose.onNodeWithTag("home-battery").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(gps.bottom <= battery.top)
        compose.onNodeWithText("HDOP ", substring = true).assertIsDisplayed()
        compose.onNodeWithText(Fmt.batteryRunTime(current.power)).assertIsDisplayed()
        compose.onNodeWithTag("home-motion-summary").assertIsDisplayed()
        compose.onNodeWithTag("home-gps").assertHasNoClickAction()
        compose.onNodeWithTag("home-battery").assertHasNoClickAction()
        compose.onNodeWithText("Чем ниже HDOP", substring = true).assertDoesNotExist()
        compose.onNodeWithText("График заряда →").assertDoesNotExist()
        compose.onNodeWithText("до разряда", substring = true).assertDoesNotExist()
        captureFinishSheet("home-finish-sheet")
        val healthy = checkNotNull(vm.repo.status.value)
        compose.runOnIdle { vm.repo.status.value = healthy.copy(gps = healthy.gps.copy(uncertain = true)) }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("GPS: позиция проверяется").assertIsDisplayed()
        compose.onNodeWithText("HDOP ", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Уровень сигнала недоступен").assertIsDisplayed()
        capture("home-gps-checking")
        compose.runOnIdle { vm.repo.status.value = healthy.copy(gps = healthy.gps.copy(fix = GpsFix.SEARCHING)) }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("GPS: ищет спутники").assertIsDisplayed()
        compose.onNodeWithText("HDOP ", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Уровень сигнала недоступен").assertIsDisplayed()
        capture("home-gps-searching")
        compose.runOnIdle {
            vm.repo.status.value = healthy.copy(power = healthy.power.copy(percent = 12), lowBattery = true)
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("home-device-issue").assertDoesNotExist()
        compose.runOnIdle { vm.repo.status.value = healthy }
        compose.mainClock.advanceTimeBy(13_000)
        compose.onNodeWithTag("home-device-issue").assertDoesNotExist()
        compose.runOnIdle {
            vm.repo.status.value = healthy.copy(power = healthy.power.copy(percent = 12), lowBattery = true)
        }
        compose.mainClock.advanceTimeBy(13_000)
        compose.onNodeWithTag("home-device-issue").assertIsDisplayed()
        compose.onNodeWithText("Заряд 12 % →").assertDoesNotExist()
        compose.onNodeWithContentDescription("Предупреждение устройства").assertExists()
        compose.onNodeWithText("Заряд: 12 %").assertIsDisplayed()
        compose.onNodeWithTag("home-battery").assertHasNoClickAction()
        capture("home-gadget-warning")
        compose.runOnIdle { vm.repo.status.value = healthy }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("Подробнее").assertDoesNotExist()
        compose.onNodeWithText("НАБОР").assertExists()
        compose.onNodeWithText("Точка росы ", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("home-sensors").assertHasNoClickAction()
        compose.onNodeWithText("шаг/мин", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Точка росы ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Осадки 0%").assertDoesNotExist()
        compose.onNodeWithText("Средняя ", substring = true).assertDoesNotExist()
        compose.mainClock.autoAdvance = true
        compose.onRoot().performTouchInput { swipeUp(startY = height * .78f, endY = height * .42f) }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("ВЛАЖНОСТЬ").assertIsDisplayed()
        capture("home-six-sensors")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
    fun replayShowsOvernightStopWithoutInventingCoordinates() = overnightStop(1.6f, "narrow")

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun replayShowsOvernightStopAtNormalSize() = overnightStop(1f, "normal")

    private fun overnightStop(scale: Float, name: String) {
        val original = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
        try {
            showOvernightStop(name)
        } finally {
            RuntimeEnvironment.setFontScale(original)
        }
    }

    private fun showOvernightStop(name: String) {
        val start = LocalDateTime.parse("2026-09-30T22:00").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val path = com.vabugeode.app.data.HikeImprintTest().walk(1)
        val track = (0..540).map { minute ->
            val i = when {
                minute <= 57 -> minute
                minute <= 448 -> 57
                else -> minute - 360
            }
            val fix = path[i]
            val sleeping = minute in 58..448
            fix.copy(tsUtcMs = start + minute * 60_000L,
                src = if (minute in 50..451) com.vabugeode.app.model.PositionSource.NONE else fix.src,
                speedKmh = if (sleeping) 0.0 else fix.speedKmh)
        }
        val hike = com.vabugeode.app.data.summarize("sample", start / 1000, null, track, emptyList())
        val review = com.vabugeode.app.data.reviewHike(track, start, track.last().tsUtcMs, .75)
        val stop = review.stops.single()
        org.junit.Assert.assertNull(stop.position)
        org.junit.Assert.assertEquals(391 * 60_000L, stop.endMs - stop.startMs)
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                        com.vabugeode.app.ui.screens.HikeDetailsReview(
                            hike, track to emptyList(), .75, true, {}, {}, {}, {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("review-timeline").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Развернуть карту").performScrollTo().performClick()
        val dialog = hasAnyAncestor(androidx.compose.ui.test.isDialog())
        val slider = compose.onNode(dialog and hasContentDescription("Время на треке"))
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        val time = slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        org.junit.Assert.assertTrue(time, time.endsWith("02:30"))
        capture("overnight-$name", withDialog = true)
        val badge = compose.onNode(dialog and androidx.compose.ui.test.hasText("Стоянка · ${Fmt.duration(stop.endMs - stop.startMs)}"))
        badge.assertIsDisplayed()
        compose.onNodeWithText("Стоянка > 10 мин").assertDoesNotExist()
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.90f) }
        badge.assertDoesNotExist()
        capture("overnight-after-$name", withDialog = true)
        compose.onNodeWithContentDescription("Закрыть карту").performClick()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun homeShowsSdFailureThenDisconnection() {
        val vm = activeHome()
        compose.onNodeWithText("Устройство").performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.statusFresh.value && compose.onAllNodesWithText("Готова").fetchSemanticsNodes().isNotEmpty()
        }
        settleHomeTransition()
        capture("device-indicators")
        compose.onNodeWithText("Подключено").assertExists()
        compose.onNodeWithText("Отключить").assertDoesNotExist()
        compose.onNodeWithText("Идёт").assertExists()
        compose.onNodeWithText("Готова").assertExists()
        compose.onNodeWithText("Главная").performClick()
        settleHomeTransition()
        compose.onNodeWithTag("home-sensors").assertHasNoClickAction()
        compose.mainClock.advanceTimeBy(350)
        compose.onRoot().performTouchInput { swipeUp(startY = height * .78f, endY = height * .42f) }
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("ВЛАЖНОСТЬ").assertIsDisplayed()
        captureSdFailure(vm, "home-gadget-critical")
        compose.runOnIdle { vm.demo.losePower() }
        compose.waitUntil(5_000) {
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            vm.repo.link.value == LinkState.DISCONNECTED
        }
        shot("device-indicators-offline")
        compose.onNodeWithText("Нет связи").assertExists()
        compose.onAllNodesWithText("Нет данных").assertCountEquals(2)
        compose.onNodeWithContentDescription("Критическая проблема устройства").assertDoesNotExist()
        compose.onNodeWithText("Главная").performClick()
        shot("home-gadget-offline")
        compose.onNodeWithText("Было в ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Последние данные ·", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("home-device-issue").assertDoesNotExist()
        compose.onNodeWithText("Переподключаемся…").assertIsDisplayed()
        compose.onNodeWithText("ДЕМО").assertIsDisplayed()
        compose.onNodeWithText("GPS: нет данных").assertIsDisplayed()
        compose.onNodeWithText("Последний заряд:", substring = true).assertIsDisplayed()
        compose.onNodeWithText("до разряда", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun homeSensorsWithoutMotionEvidence() {
        val vm = activeHome(freezeClock = true)
        val current = checkNotNull(vm.repo.status.value)
        val readings = vm.repo.track.value.map {
            it.copy(src = com.vabugeode.app.model.PositionSource.NONE, lat = Double.NaN, lon = Double.NaN,
                steps = 0, speedKmh = 0.0)
        }
        compose.runOnIdle {
            vm.repo.track.value = readings
            vm.repo.status.value = current.copy(steps = 0, distanceKm = 0.0,
                gps = current.gps.copy(fix = GpsFix.OFF))
        }
        compose.mainClock.advanceTimeBy(600)
        val panel = hasAnyAncestor(hasTestTag("home-motion-summary"))
        compose.onNode(panel and androidx.compose.ui.test.hasText("Нет данных о движении")).assertIsDisplayed()
        for (text in listOf("Стоянки", "В движении", "Без замеров", "100%")) {
            compose.onNode(panel and androidx.compose.ui.test.hasText(text, substring = true)).assertDoesNotExist()
        }
        assertMotionAboveNavigation()
        capture("home-sensors-only")
    }

    private fun captureMotionReadout(vm: AppViewModel, minutes: Int, mode: PowerMode, name: String) {
        val current = checkNotNull(vm.repo.status.value)
        val track = vm.repo.track.value
        val time = checkNotNull(vm.repo.hikeStartMs.value) + minutes * 60_000L
        val past = track.takeWhile { it.tsUtcMs <= time }
        val last = past.last()
        compose.runOnIdle {
            vm.repo.track.value = past
            vm.repo.status.value = current.copy(
                timeUtcMs = time, mode = mode, steps = last.steps, distanceKm = trackKm(past),
                env = current.env.copy(tempRaw = last.tempRaw),
                gps = if (mode == PowerMode.CAMP) current.gps.copy(fix = GpsFix.OFF) else current.gps,
            )
        }
        compose.mainClock.advanceTimeBy(500)
        if (mode == PowerMode.CAMP) {
            assertMotionAboveNavigation()
            compose.onNodeWithText("Стоянка · запись идёт").assertIsDisplayed()
            compose.onNodeWithText("На стоянке").assertIsDisplayed()
            compose.onNodeWithText("Без остановки").assertDoesNotExist()
            compose.onNodeWithText("GPS: выключен").assertIsDisplayed()
            compose.onNodeWithText("HDOP —").assertDoesNotExist()
            compose.onNodeWithContentDescription("Уровень сигнала недоступен").assertIsDisplayed()
        } else {
            compose.onNodeWithText("Без остановки").assertIsDisplayed()
            compose.onNodeWithText("Темп за 3 км").assertDoesNotExist()
        }
        capture(name)
        compose.runOnIdle {
            vm.repo.track.value = track
            vm.repo.status.value = current
        }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun largeReviewLabelsStayAboveTheirValues() {
        RuntimeEnvironment.setFontScale(1.8f)
        val start = 1_798_410_000_000L
        val row = com.vabugeode.app.data.HikeSummary("test", start / 1000, null,
            start, start + 525 * 60_000L, 0.0, 0.0, 0.0, 0, 0, 0)
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        com.vabugeode.app.ui.screens.HikeDetailsReview(
                            row, emptyList<com.vabugeode.app.model.TrackPoint>() to emptyList(),
                            .75, true, {}, {}, {}, {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("hike-measurements").fetchSemanticsNodes().isNotEmpty()
        }
        val panel = hasAnyAncestor(hasTestTag("review-glass"))
        val lines = listOf("РАССТОЯНИЕ", "0 км", "ДЛИТЕЛЬНОСТЬ", "8 ч 45 мин").map {
            compose.onNode(panel and androidx.compose.ui.test.hasText(it))
                .assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        lines.zipWithNext().forEach { (above, below) ->
            org.junit.Assert.assertTrue("Overlapping summary rows: $lines", above.bottom <= below.top)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun finishedHikeOnHome() = finishedHikeScreenshot("home-finished-hike")

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun loopHikeShowsBothStopsAndSeeksToBoundaryTimes() {
        val start = LocalDateTime.parse("2026-07-14T10:00").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val sample = com.vabugeode.app.data.HikeImprintTest().walk(0).first()
        var walked = 0
        val track = (0..121).map { minute ->
            val moving = minute in 1..120 && minute !in 21..36 && minute !in 61..84
            if (moving) walked++
            val angle = 2 * Math.PI * walked / 80
            sample.copy(
                tsUtcMs = start + minute * 60_000L, steps = walked * 81,
                lat = 60.1 + .006 * (1 - kotlin.math.cos(angle)) + .00048 * sin(5 * angle),
                lon = 30.4 + .011 * sin(angle) + .002 * sin(3 * angle) + .0045 * (1 - kotlin.math.cos(angle)),
                tempRaw = 16.5, tempCorr = 16.5,
                speedKmh = if (moving) 4.3 else 0.0, relativeAltitudeM = 0.0,
            )
        }
        val hike = com.vabugeode.app.data.summarize("sample", start / 1000, null, track, emptyList())
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                        com.vabugeode.app.ui.screens.HikeDetailsReview(
                            hike, track to emptyList(), .75, true, {}, {}, {}, {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("hike-moments").fetchSemanticsNodes().isNotEmpty()
        }
        val inMoments = hasAnyAncestor(hasTestTag("hike-moments"))
        fun moment(text: String) = compose.onNode(inMoments and androidx.compose.ui.test.hasText(text))
        val slider = compose.onNodeWithContentDescription("Время на треке")
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
        compose.onNodeWithTag("hike-moments").performScrollTo()
        fun checkMapReadings(fullscreen: Boolean) {
            val panel = hasAnyAncestor(hasTestTag("review-map-readings"))
            val onMap = if (fullscreen) panel and hasAnyAncestor(androidx.compose.ui.test.isDialog()) else panel
            compose.onAllNodes(onMap and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).assertCountEquals(3)
            for (unit in listOf(" °C", " км/ч", " м")) {
                compose.onNode(onMap and androidx.compose.ui.test.hasText(unit, substring = true)).assertIsDisplayed()
            }
            compose.onNode(onMap and androidx.compose.ui.test.hasText("%", substring = true)).assertDoesNotExist()
        }
        checkMapReadings(fullscreen = false)
        moment("Старт").assertIsDisplayed()
        moment("Привал").assertIsDisplayed()
        moment("Самый долгий привал").assertIsDisplayed()
        moment("Дальше всего от старта").assertIsDisplayed()
        moment("Снова у старта").assertIsDisplayed()
        moment("Финиш").assertIsDisplayed()
        capture("loop-moments")
        fun checkSeek(label: String, expected: String) {
            moment(label).performScrollTo().performClick()
            val full = compose.onNode(hasAnyAncestor(androidx.compose.ui.test.isDialog()) and hasContentDescription("Время на треке"))
            org.junit.Assert.assertEquals(expected, full.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            if (label == "Привал") checkMapReadings(fullscreen = true)
            compose.onNodeWithContentDescription("Закрыть карту").performClick()
        }
        checkSeek("Старт", "10:00")
        checkSeek("Привал", "10:20")
        checkSeek("Дальше всего от старта", "10:51")
        checkSeek("Самый долгий привал", "11:00")
        checkSeek("Снова у старта", "12:00")
        checkSeek("Финиш", "12:01")
        compose.onNodeWithTag("hike-moments-toggle").performScrollTo().performClick()
        compose.onNodeWithTag("hike-moments").performScrollTo()
        capture("loop-all-moments")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun reviewFrameButtonDoesNotChangeLayerOrCloseMap() {
        var fits = 0
        var switches = 0
        var closes = 0
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)
            ) {
                VabuTheme {
                    Surface(color = Palette.Surface) {
                        Column(Modifier.padding(horizontal = 10.dp)) {
                            com.vabugeode.app.ui.screens.ReviewMapHeader(
                                onExpand = { closes++ }, expanded = true, onFit = { fits++ },
                                baseMapLabel = "Подложка", onBaseMapChange = { switches++ },
                            )
                        }
                    }
                }
            }
        }
        val fit = compose.onNodeWithContentDescription("Весь трек")
        val layer = compose.onNodeWithContentDescription("Подложка")
        val close = compose.onNodeWithContentDescription("Закрыть карту")
        fit.assertIsDisplayed().assertWidthIsEqualTo(48.dp).performClick()
        org.junit.Assert.assertEquals(listOf(1, 0, 0), listOf(fits, switches, closes))
        layer.assertIsDisplayed().performClick()
        close.assertIsDisplayed().performClick()
        org.junit.Assert.assertEquals(listOf(1, 1, 1), listOf(fits, switches, closes))
        compose.onNodeWithContentDescription("Развернуть карту").assertDoesNotExist()
        capture("review-fit-header-200")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
    fun narrowReplayKeepsSliderStableAcrossMidnightAndMomentsReadable() {
        val start = LocalDateTime.parse("2026-09-30T22:00").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val track = com.vabugeode.app.data.HikeImprintTest().walk(1).mapIndexed { i, point ->
            point.copy(tsUtcMs = start + i * 60_000L, pressureHpa = 1015.0 - i * .05)
        }
        val hike = com.vabugeode.app.data.HikeSummary(
            "narrow", start / 1000, null, start, track.last().tsUtcMs, 9.7, -9.0, 5.0, 0, 0, track.size,
        )
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.7f)
            ) {
                VabuTheme {
                    Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                            com.vabugeode.app.ui.screens.HikeDetailsReview(
                                hike, track to emptyList(), .75, true, {}, {}, {}, {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("hike-moments-toggle").fetchSemanticsNodes().isNotEmpty()
        }
        val slider = compose.onNodeWithContentDescription("Время на треке").performScrollTo().assertIsDisplayed()
        val before = slider.fetchSemanticsNode().boundsInRoot
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.25f) }
        val label = compose.onNodeWithText(" · 22:45", substring = true, useUnmergedTree = true).performScrollTo()
        val bounds = slider.fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertEquals(before.width, bounds.width, 1f)
        org.junit.Assert.assertTrue(label.fetchSemanticsNode().boundsInRoot.top >= bounds.bottom)
        capture("review-narrow-timeline")
        compose.onNodeWithContentDescription("Весь трек").assertDoesNotExist()
        compose.onNodeWithContentDescription("Развернуть карту").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        val file = compose.onNode(hasAnyAncestor(androidx.compose.ui.test.isDialog()) and
            androidx.compose.ui.test.hasText("Файл карты")).assertIsDisplayed()
        capture("review-fit-narrow", withDialog = true)
        file.performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("К карте").performScrollTo().assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNode(hasContentDescription("Весь трек") or androidx.compose.ui.test.hasText("Весь трек"))
            .assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Закрыть карту").performClick()
        compose.onNodeWithTag("hike-moments-toggle").performScrollTo().performClick()
        val pressure = compose.onNodeWithText("Минимум давления", useUnmergedTree = true).performScrollTo()
        val value = compose.onNodeWithText("1006,0 гПа", useUnmergedTree = true).performScrollTo()
        org.junit.Assert.assertTrue(value.fetchSemanticsNode().boundsInRoot.top >= pressure.fetchSemanticsNode().boundsInRoot.bottom)
        capture("review-narrow-moments")
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp-xhdpi")
    fun pressFeedbackStaysInsideItsControl() {
        activeHome(freezeClock = true)
        fun checkPress(node: androidx.compose.ui.test.SemanticsNodeInteraction, name: String,
                       inside: (Int, Int, Int, Int) -> Boolean) {
            val before = nodePixels(node)
            node.performTouchInput { down(center) }
            val pressed = try {
                compose.mainClock.advanceTimeBy(260)
                capture("press-$name")
                nodePixels(node)
            } finally {
                node.performTouchInput { cancel() }
                compose.mainClock.advanceTimeBy(300)
            }
            val w = before.width
            val h = before.height
            org.junit.Assert.assertFalse(name, before.sameAs(pressed))
            for (y in 0 until h) for (x in 0 until w) {
                if (before.getPixel(x, y) != pressed.getPixel(x, y)) {
                    org.junit.Assert.assertTrue("$name at $x,$y of $w x $h", inside(x, y, w, h))
                }
            }
        }
        compose.onNodeWithTag("home-sensors").assertHasNoClickAction()
        checkPress(compose.onNodeWithText("ДАВЛЕНИЕ"), "pressure") { x, y, w, h ->
            minOf(x, y, w - 1 - x, h - 1 - y) < 14
        }
        compose.onNodeWithText("Карта").performClick()
        settleHomeTransition()
        checkStaticGpsStatus()
        capture("map-gps-static")
    }

    private fun nodePixels(node: androidx.compose.ui.test.SemanticsNodeInteraction): Bitmap {
        val r = node.assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(r.width.toInt(), r.height.toInt(), Bitmap.Config.ARGB_8888)
        compose.runOnUiThread {
            val canvas = Canvas(image)
            canvas.translate(-r.left, -r.top)
            view.draw(canvas)
        }
        return image
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
    fun openSavedHikeWithInvalidIntroFlag() {
        val app = RuntimeEnvironment.getApplication()
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 1, live = false)
        val point = demo.recorded().first.last()
        val dao = StoreDb.get(app).dao()
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val reviews = app.getSharedPreferences("finish-reviews", 0)
        val device = "review-test"
        val start = point.timeUtc
        val name = "Тропа к озеру"
        val id = "$device|$start"
        reviews.edit().putString(id, "legacy").commit()
        runBlocking(Dispatchers.IO) {
            StoreDb.get(app).clearAllTables()
            dao.putPoints(listOf(PointRow(device, start, start, Codec.encode(point))))
            dao.putHike(HikeRow(device, start, name))
            val state = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, start, start + 60, 0)
            dao.putHikeState(HikeStateRow(device, start, state.revision, Codec.encode(state)))
        }
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.onNodeWithText("Походы").performClick()
        compose.waitUntil(15_000) {
            settleHomeTransition()
            compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(15_000) {
            settleHomeTransition()
            compose.onAllNodesWithTag("hike-measurements").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(name).assertIsDisplayed()
        org.junit.Assert.assertEquals("legacy", reviews.getString(id, null))
        capture("open-hike-with-broken-intro")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun archiveShowsDistinctImprintsAndSkipsTheIntroOnlyOnce() {
        RuntimeEnvironment.setFontScale(1f)
        val app = RuntimeEnvironment.getApplication()
        val sample = com.vabugeode.app.data.HikeImprintTest()
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 1, live = false)
        val point = demo.recorded().first.last()
        val device = "imprint-demo"
        val names = listOf("Ночная петля", "Три подъёма", "За околицей", "Летняя тропа", "На перевал")
        val dao = StoreDb.get(app).dao()
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val reviews = app.getSharedPreferences("finish-reviews", 0)
        runBlocking(Dispatchers.IO) {
            StoreDb.get(app).clearAllTables()
            listOf(4, 3, 0, 2, 1).forEachIndexed { index, kind ->
                val track = sample.walk(kind).take(if (kind == 0) 15 else 181)
                val shift = 86400L * index
                val start = track.first().tsUtcMs / 1000 - shift
                val end = track.last().tsUtcMs / 1000 - shift
                dao.putPoints(track.map { p ->
                    val time = p.tsUtcMs / 1000 - shift
                    val record = point.copy(
                        timeUtc = time, lat = p.lat, lon = p.lon, src = 1, steps = p.steps.toLong(),
                        speedKmh = p.speedKmh, hdop = 1.0, tempRaw = p.tempRaw,
                        altitude = PointAltitude(p.relativeAltitudeM, null, null, 0, 3, null),
                        breakBefore = false, measurementGap = false, uncertain = false, spoof = false,
                    )
                    PointRow(device, start, time, Codec.encode(record))
                })
                dao.putHike(HikeRow(device, start, names[index]))
                val state = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, start, end, 0)
                dao.putHikeState(HikeStateRow(device, start, state.revision, Codec.encode(state)))
                if (index < 2) reviews.edit().putBoolean("$device|$start", false).commit()
            }
        }
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.onNodeWithText("Походы").performClick()
        compose.waitUntil(15_000) {
            settleHomeTransition()
            compose.onAllNodesWithText(names.first()).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("archive-imprint-loading", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
        capture("imprint-archive")
        val stampNode = compose.onAllNodesWithTag("archive-imprint", useUnmergedTree = true)[0]
        val still = nodePixels(stampNode)
        compose.mainClock.advanceTimeBy(1250)
        org.junit.Assert.assertFalse("Visible archive stamp should move", still.sameAs(nodePixels(stampNode)))
        val power = org.robolectric.Shadows.shadowOf(app.getSystemService(android.os.PowerManager::class.java))
        fun setSaving(saving: Boolean) {
            power.setIsPowerSaveMode(saving)
            app.sendBroadcast(android.content.Intent(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            settleHomeTransition()
        }
        try {
            setSaving(true)
            val frozen = nodePixels(stampNode)
            compose.mainClock.advanceTimeBy(1100)
            org.junit.Assert.assertTrue("Power saver should freeze the rings", frozen.sameAs(nodePixels(stampNode)))
            setSaving(false)
            org.junit.Assert.assertFalse("Waves should resume", frozen.sameAs(nodePixels(stampNode)))
        } finally {
            setSaving(false)
        }
        // LazyColumn only composes visible rows. Check every fixture, including rows below the fold.
        compose.mainClock.autoAdvance = true
        for (name in names.reversed()) {
            val title = androidx.compose.ui.test.hasText(name)
            compose.onNodeWithTag("hike-list").performScrollToNode(title)
            val row = androidx.compose.ui.test.hasParent(androidx.compose.ui.test.hasAnyDescendant(title))
            val stamp = hasTestTag("archive-imprint") and row
            compose.waitUntil(10_000) {
                compose.onAllNodes(stamp, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(stamp, useUnmergedTree = true).assertIsDisplayed()
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(names.first()).performClick()
        // A semantics node can exist one frame before it has visible bounds.
        // Wait for actual layout within the same three-second opening window.
        val reveal = compose.onNodeWithTag("finish-imprint", useUnmergedTree = true)
        val openedAt = compose.mainClock.currentTime
        compose.waitUntil(10_000) {
            compose.mainClock.advanceTimeBy(50)
            ShadowLooper.idleMainLooper()
            reveal.isDisplayed() || compose.mainClock.currentTime - openedAt >= 3_000
        }
        reveal.assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1400)
        capture("imprint-resumed")
        compose.onNodeWithText("Пропустить").performClick()
        settleHomeTransition()
        compose.onNodeWithTag("finish-imprint", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Открыть отпечаток похода").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад к походам").performClick()
        settleHomeTransition()
        compose.onNodeWithText(names.first()).performClick()
        compose.mainClock.advanceTimeBy(1600)
        compose.onNodeWithText("Пропустить").assertDoesNotExist()
        compose.onNodeWithTag("finish-imprint", useUnmergedTree = true).assertDoesNotExist()
        val detailStamp = compose.onNodeWithContentDescription("Открыть отпечаток похода")
        // A new detail screen builds full-size art on Dispatchers.Default.
        // Advancing Compose time alone doesn't wait for that worker. Check
        // motion only once the real stamp, rather than its placeholder, is ready.
        val readyStamp = androidx.compose.ui.test.hasContentDescription("Открыть отпечаток похода") and
            androidx.compose.ui.test.isEnabled()
        compose.waitUntil(10_000) {
            compose.mainClock.advanceTimeBy(50)
            ShadowLooper.idleMainLooper()
            compose.onAllNodes(readyStamp).fetchSemanticsNodes().isNotEmpty() && detailStamp.isDisplayed()
        }
        compose.mainClock.advanceTimeBy(150)
        val small = nodePixels(detailStamp)
        compose.mainClock.advanceTimeBy(1400)
        org.junit.Assert.assertFalse("Small header stamp should move", small.sameAs(nodePixels(detailStamp)))
        compose.onNodeWithContentDescription("Назад к походам").performClick()
        app.getSharedPreferences("pocket-eyes", 0).edit().putBoolean("motion", false).commit()
        settleHomeTransition()
        val quiet = nodePixels(stampNode)
        compose.mainClock.advanceTimeBy(1300)
        org.junit.Assert.assertTrue("Disabled motion should stay still", quiet.sameAs(nodePixels(stampNode)))
        compose.onNodeWithText(names[1]).performClick()
        settleHomeTransition()
        compose.onNodeWithTag("finish-eyes").assertDoesNotExist()
        compose.onNodeWithText("Пропустить").assertDoesNotExist()
        compose.waitUntil(10_000) {
            settleHomeTransition()
            compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Открыть отпечаток похода") and
                androidx.compose.ui.test.isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Открыть отпечаток похода").performClick()
        shot("imprint-motion-off", withDialog = true)
        compose.onNodeWithTag("imprint-dial").assertIsDisplayed()
        compose.onNodeWithContentDescription("Остановить волны").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun saveCompletedGpxShowsCurrentPinsAndSkipsTheDeletedOne() = openGpx(1f, "normal", save = true)

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun smallGpxSheetFitsAndProtectsTheStartAndFinish() = openGpx(1.6f, "large", save = false)

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun gpxRejectsAReplacementDuringFileSelection() = openGpx(2f, "changed", save = true, replace = true)

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun compareTwoFinishedTracksFromTheArchive() {
        val app = RuntimeEnvironment.getApplication()
        val device = "two-local-recordings"
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 1, live = false)
        val seed = demo.recorded().first.last()
        val dao = StoreDb.get(app).dao()
        runBlocking(Dispatchers.IO) {
            for (day in 0..1) {
                val start = 1_798_761_600L + day * 86400
                dao.putPoints((0..180).map { i ->
                    val time = start + i * 30L
                    val phi = 2 * Math.PI * i / 180
                    val change = if (day == 1 && i in 20..110) .002 * kotlin.math.sin((i-20) * Math.PI/90) else 0.0
                    val p = seed.copy(timeUtc = time, lat = 60.1 + .004 * kotlin.math.cos(phi) + change,
                        lon = 30.1 + .016 * kotlin.math.sin(phi) + .002 * kotlin.math.sin(phi*4),
                        src = 1, sats = 8, hdop = 1.2, steps = 42L*i, speedKmh = 4.5,
                        breakBefore = i == 150, measurementGap = false, uncertain = false, spoof = false)
                    PointRow(device,start,time,Codec.encode(p))
                })
                dao.putHike(HikeRow(device, start, if (day==0) "Старая тропа" else "К водопаду"))
                val state = HikeStateMsg(HikeStateMsg.ENDED,HikeStateMsg.ARCHIVE,1,start,start+5400,0)
                dao.putHikeState(HikeStateRow(device,start,state.revision,Codec.encode(state)))
            }
        }
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { App(vm) } }
        fun awaitLabel(value: String) {
            compose.waitUntil(20_000) {
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(100)
                compose.onAllNodesWithText(value, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.onNodeWithText("Походы").performClick()
        awaitLabel("К водопаду")
        compose.onNodeWithText("К водопаду").performClick()
        awaitLabel("Тогда и сейчас")
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Тогда и сейчас").performScrollTo().performClick()
        compose.onNodeWithText("Сравнить треки").performScrollTo().performClick()
        awaitLabel("По координатам GPS")
        compose.onNodeWithText("Сейчас").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Оба").performClick().assertIsSelected()
        compose.onNodeWithText("Старая тропа").assertExists()
        capture("two-tracks-archive")
    }

    private fun openGpx(scale: Float, name: String, save: Boolean, replace: Boolean = false) {
        RuntimeEnvironment.setFontScale(scale)
        val app = RuntimeEnvironment.getApplication()
        val start = 1_798_761_600L
        val device = "gpx-device"
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 1, live = false)
        val first = demo.recorded().first.last()
        val dao = StoreDb.get(app).dao()
        runBlocking(Dispatchers.IO) {
            dao.putPoints((0..60).map { i ->
                val time = start + i * 60L
                val point = first.copy(timeUtc = time, lat = 60.1 + i * .00065, lon = 30.4,
                    src = 1, sats = 8, hdop = 1.2, steps = 83L * i, speedKmh = 4.3,
                    breakBefore = i == 30, measurementGap = false, uncertain = false, spoof = false)
                PointRow(device, start, time, Codec.encode(point))
            })
            dao.putMarks(listOf("Родник", "Потерянная стоянка").mapIndexed { i, label ->
                val mark = com.vabugeode.app.protocol.MarkMsg(i + 1, start + 900 + i, 0,
                    60.11, 30.4, label)
                com.vabugeode.app.store.MarkRow(device, start, i + 1, Codec.encode(mark))
            })
            dao.putHike(HikeRow(device, start, "Тропа к озеру"))
            val state = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, start, start + 3600, 0)
            dao.putHikeState(HikeStateRow(device, start, state.revision, Codec.encode(state)))
        }
        val vm = AppViewModel(app)
        val key = com.vabugeode.app.data.HikeGoalKey(device, start)
        val removed = runBlocking { vm.loadHike(device, start).second.single { it.id == 2 } }
        vm.hikeGoals.deleteMark(key, removed, archive = true)
        vm.hikeGoals.select(key)
        checkNotNull(vm.hikeGoals.saveMark(key, 60.12, 30.4, "Мост"))
        compose.mainClock.autoAdvance = false
        compose.setContent { VabuTheme { App(vm) } }
        fun awaitLabel(value: String) {
            compose.waitUntil(20_000) {
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(100)
                compose.onAllNodesWithText(value, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.onNodeWithText("Походы").performClick()
        awaitLabel("Тропа к озеру")
        compose.onNodeWithText("Тропа к озеру").performClick()
        awaitLabel("Темп ходьбы")
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("Действия с походом").performClick()
        compose.onNodeWithText("Сохранить GPX").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(400)
        capture("gpx-menu-$name", withMenu = true)
        compose.onNodeWithText("Сохранить GPX").performClick()
        awaitLabel("Точки GPS · 61")
        compose.onNodeWithText("Участки · 2").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(500)
        capture("gpx-$name", withDialog = true)
        val include = compose.onNodeWithText("Метки · 3")
        include.performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Скрыть по 300\u00a0м").performScrollTo().performClick()
        awaitLabel("Точки GPS · 51")
        compose.onNodeWithText("Метки · 2").assertExists()
        val confirm = compose.onNodeWithText("Сохранить GPX").performScrollTo().assertIsDisplayed()
        compose.mainClock.advanceTimeBy(400)
        capture("gpx-private-$name", withDialog = true)
        if (!save) return

        val data = java.io.ByteArrayOutputStream()
        val uri = android.net.Uri.parse("content://test/polimer.gpx")
        Shadows.shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) { data }
        val host = Shadows.shadowOf(compose.activity)
        confirm.performClick()
        val firstChoice = checkNotNull(host.nextStartedActivityForResult)
        compose.runOnIdle {
            host.receiveResult(firstChoice.intent, android.app.Activity.RESULT_CANCELED, null)
        }
        compose.mainClock.advanceTimeBy(300)
        org.junit.Assert.assertEquals(0, data.size())
        confirm.performClick()
        val request = checkNotNull(host.nextStartedActivityForResult)
        org.junit.Assert.assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        org.junit.Assert.assertEquals("application/gpx+xml", request.intent.type)
        if (replace) {
            val original = checkNotNull(vm.hikes.value).single { it.device == device && it.hike == start }
            org.junit.Assert.assertTrue(runBlocking { vm.hikeRevisionMatches(original) })
            compose.runOnIdle {
                runBlocking(Dispatchers.IO) {
                    val time = start + 600
                    val point = first.copy(timeUtc = time, lat = 60.1065, lon = 30.4, src = 1,
                        steps = 830, uncertain = true, spoof = false)
                    dao.putPoints(listOf(PointRow(device, start, time, Codec.encode(point))))
                    check(!vm.hikeRevisionMatches(original))
                }
                host.receiveResult(request.intent, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
            }
            awaitLabel("Точки GPS · 50")
            compose.onNodeWithText("Скрыть по 300\u00a0м").performScrollTo().assertIsDisplayed()
            compose.mainClock.advanceTimeBy(300)
            capture("gpx-refreshed-$name", withDialog = true)
            org.junit.Assert.assertEquals(0, data.size())
            compose.onNodeWithText("Файл GPX сохранён").assertDoesNotExist()
            return
        }
        compose.runOnIdle {
            host.receiveResult(request.intent, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
        }
        awaitLabel("Файл GPX сохранён")
        compose.mainClock.advanceTimeBy(400)
        capture("gpx-saved-$name", withDialog = true)
        val text = data.toString("UTF-8")
        org.junit.Assert.assertTrue(text.contains("Мост") && text.contains("Родник"))
        org.junit.Assert.assertFalse(text.contains("Потерянная стоянка") || text.contains("Старт") ||
            text.contains("<time>") || text.contains(device))
        org.junit.Assert.assertEquals(51, "<trkpt ".toRegex().findAll(text).count())
        org.junit.Assert.assertEquals(61, runBlocking { vm.loadHike(device, start).first.size })
    }



    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun completedHikeShowsPaceReplayAndElevation() {
        val app = RuntimeEnvironment.getApplication()
        val start = LocalDateTime.parse("2026-11-29T22:00:00").atZone(ZoneId.systemDefault()).toEpochSecond()
        val end = start + 3 * 3600
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 1, live = false)
        val point = demo.recorded().first.last()
        val device = "review-gadget"
        val note = com.vabugeode.app.ui.screens.HikeNote(app, device, start)
        note.save("Тропа у ручья")
        val photo = android.net.Uri.parse("content://test/images/37")
        val photoBytes = java.io.ByteArrayOutputStream().use { out ->
            val image = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
            image.eraseColor(android.graphics.Color.rgb(40, 82, 102))
            check(image.compress(Bitmap.CompressFormat.JPEG, 95, out))
            image.recycle()
            out.toByteArray()
        }
        Shadows.shadowOf(app.contentResolver).registerInputStreamSupplier(photo) { photoBytes.inputStream() }
        app.getSharedPreferences("journal-photos", 0).edit()
            .putString("$device/$start", photo.toString()).commit()
        val dao = StoreDb.get(app).dao()
        runBlocking(Dispatchers.IO) {
            dao.putPoints((0..180).map { minute ->
                val station = minute in 61..120
                val missingGps = station || minute in 16..35
                val moved = minOf(minute, 60) + maxOf(0, minute - 120)
                val distance = if (moved <= 60) moved.toDouble() else 60 + (moved - 60) * 1.48
                val altitude = minOf(minute, 60) * 2.2 - maxOf(0, minute - 120) * 1.25 + sin(minute * .33) * 1.3
                val speed = when {
                    station -> 0.0
                    moved <= 60 -> 2.0 + moved * .025
                    else -> 3.5 + (moved - 60) * .041
                }
                val timestamp = start + minute * 60
                val sample = point.copy(
                    timeUtc = timestamp,
                    lat = if (missingGps) null else 60.1 + distance * .00032 + .002 * sin(moved * .057),
                    lon = if (missingGps) null else 30.4 + distance * .00058 + .003 * sin(moved * .12),
                    src = if (missingGps) 0 else 1, steps = moved * 81L,
                    speedKmh = speed, hdop = if (missingGps) null else 1.2,
                    tempRaw = 1.5 + 3 * sin(minute * .023) + .6 * sin(minute * .66),
                    humidity = 71 + 12 * sin(minute * .04),
                    pressureHpa = 1013.5 - altitude * .12 + .8 * sin(minute * .035),
                    altitude = PointAltitude(altitude, null, null, 0, 3, null),
                    breakBefore = false, measurementGap = false, uncertain = minute == 20, spoof = false,
                    spoofLat = if (minute == 20) 59.0 else null,
                    spoofLon = if (minute == 20) 31.0 else null,
                )
                PointRow(device, start, timestamp, Codec.encode(sample))
            })
            dao.putHike(HikeRow(device, start, "Тропа у озера"))
            val state = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, start, end, 0)
            dao.putHikeState(HikeStateRow(device, start, state.revision, Codec.encode(state)))
        }
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.onNodeWithText("Походы").performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodesWithText("Тропа у озера").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Тропа у озера").performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodesWithText("Темп ходьбы", ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(850)
        val glass = hasAnyAncestor(hasTestTag("review-glass"))
        compose.onNodeWithText("29–30 ноября 2026").assertIsDisplayed()
        compose.onNode(glass and androidx.compose.ui.test.hasText("3 ч 00 мин")).assertIsDisplayed()
        compose.onNodeWithText("В движении 2 ч").assertIsDisplayed()
        compose.onNodeWithText("Стоянки 1 ч").assertIsDisplayed()
        compose.onNode(glass and androidx.compose.ui.test.hasText("67%")).assertIsDisplayed()
        compose.onNode(glass and androidx.compose.ui.test.hasText("33%")).assertIsDisplayed()
        capture("completed-review-summary")
        compose.onNodeWithContentDescription("Открыть отпечаток похода").performClick()
        shot("imprint-moving", withDialog = true)
        compose.onNodeWithText("Отпечаток похода").assertIsDisplayed()
        compose.onNodeWithContentDescription("Остановить волны").performClick()
        compose.mainClock.advanceTimeBy(180)
        capture("imprint-inspect", withDialog = true)
        compose.onNodeWithTag("imprint-dial").performTouchInput {
            click(Offset(width * .48f, height * .83f))
        }
        compose.mainClock.advanceTimeBy(180)
        settleHomeTransition()
        compose.onNodeWithText("На месте ", substring = true).assertIsDisplayed()
        capture("imprint-stop", withDialog = true)
        compose.onNodeWithContentDescription("Следующий отрезок").performClick()
        compose.onNodeWithContentDescription("Включить волны").performClick()
        compose.onNodeWithContentDescription("Закрыть отпечаток").performClick()
        compose.mainClock.advanceTimeBy(300)

        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("Действия с походом").performClick()
        compose.onNodeWithText("Переименовать поход").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("hike-actions").assertIsDisplayed()
        capture("review-actions", withMenu = true)
        compose.onNodeWithText("Скопировать итоги").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(400)
        val copied = app.getSystemService(android.content.ClipboardManager::class.java)!!
            .primaryClip!!.getItemAt(0).text.toString()
        org.junit.Assert.assertTrue(copied.startsWith("Поход · ") && copied.contains("км · 3 ч 00 мин"))
        org.junit.Assert.assertTrue(copied.contains("Температура"))
        org.junit.Assert.assertFalse(copied.contains("Тропа у озера"))
        compose.onNodeWithContentDescription("Действия с походом").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Удалить поход").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Удалить поход?").assertIsDisplayed()
        capture("review-delete", withDialog = true)
        compose.onNodeWithText("Отмена").performClick()
        compose.onNodeWithText("Удалить поход?").assertDoesNotExist()
        compose.onNodeWithText("Тропа у озера").assertIsDisplayed()
        compose.onNodeWithText("Добавить заметку").assertDoesNotExist()
        compose.onNodeWithText("Сведения о записи").assertDoesNotExist()
        compose.onNodeWithText("Добавить в статистику").assertDoesNotExist()
        compose.onNodeWithText("Тропа у ручья").performScrollTo().assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Тропа у ручья").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Полевая заметка").assertIsDisplayed()
        capture("review-saved-note", withDialog = true)
        compose.onNodeWithText("Отмена").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Фото похода").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodes(hasContentDescription("Снимок")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Снимок").assertIsDisplayed()
        compose.onNodeWithText("Открыть оригинал").assertIsEnabled().assertIsDisplayed()
        compose.onNodeWithText("Закрыть").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.mainClock.autoAdvance = true
        org.junit.Assert.assertEquals("Тропа у ручья", note.read())
        compose.onNodeWithText("Моменты похода").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Самый долгий привал").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Закрыть карту").performClick()
        compose.mainClock.advanceTimeBy(400)
        val chart = compose.onNodeWithContentDescription("График темпа по километрам").performScrollTo().assertIsDisplayed()
        capture("review-moments")
        val toggle = compose.onNodeWithTag("hike-moments-toggle")
        toggle.performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(320)
        compose.onNodeWithText("Пик влажности").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Минимум давления").performScrollTo().assertIsDisplayed()
        toggle.performScrollTo().assertIsDisplayed()
        capture("review-all-moments")
        toggle.performClick()
        compose.mainClock.advanceTimeBy(320)
        chart.performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("По часам").assertDoesNotExist()
        compose.onNodeWithText("Километр 1").assertDoesNotExist()
        capture("hike-review-kilometer-points")
        chart.performTouchInput { click(Offset(width * .15f, height * .48f)) }
        compose.mainClock.advanceTimeBy(250)
        chart.assertIsDisplayed()
        capture("hike-review-kilometer-selection")
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Все интервалы (8)").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Разбор километров").assertDoesNotExist()
        compose.onNodeWithTag("pace-intervals").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Км 1").assertIsDisplayed()
        compose.onNodeWithContentDescription("Открыть на карте · км 1").performClick()
        compose.onNodeWithContentDescription("Закрыть карту").assertIsDisplayed()
        capture("km-replay-jump", withDialog = true)
        compose.onNodeWithContentDescription("Закрыть карту").performClick()

        val mapButton = compose.onNodeWithContentDescription("Развернуть карту")
        mapButton.performScrollTo().assertIsDisplayed().performClick()
        val inMapDialog = hasAnyAncestor(androidx.compose.ui.test.isDialog())
        compose.onNode(inMapDialog and hasContentDescription("Закрыть карту")).assertIsDisplayed()
        for (label in listOf("Развернуть карту", "Весь маршрут")) {
            compose.onNode(inMapDialog and hasContentDescription(label)).assertDoesNotExist()
        }
        compose.onNode(
            hasAnyAncestor(androidx.compose.ui.test.isDialog()) and androidx.compose.ui.test.hasText("Скорость, км/ч"),
        ).assertIsDisplayed()
        compose.onNode(hasAnyAncestor(androidx.compose.ui.test.isDialog()) and hasContentDescription("Время на треке"))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNode(hasAnyAncestor(androidx.compose.ui.test.isDialog()) and androidx.compose.ui.test.hasText("Стоянка · 1 ч 00 мин")).assertIsDisplayed()
        val timeline = compose.onNode(inMapDialog and hasContentDescription("Время на треке"))
        val timeBeforeFit = timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        compose.onNode(inMapDialog and androidx.compose.ui.test.hasText("Весь трек")).assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(300)
        org.junit.Assert.assertEquals(timeBeforeFit, timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.onNode(inMapDialog and hasContentDescription("Закрыть карту")).assertIsDisplayed()
        capture("completed-review-map-expanded", withDialog = true)
        compose.onNode(hasAnyAncestor(androidx.compose.ui.test.isDialog()) and hasContentDescription("Время на треке"))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.onNodeWithContentDescription("Закрыть карту").performClick()
        compose.onNodeWithContentDescription("Закрыть карту").assertDoesNotExist()
        mapButton.performScrollTo().assertIsDisplayed().performClick()
        compose.onNode(inMapDialog and hasContentDescription("Закрыть карту")).assertIsDisplayed().performClick()
        val slider = compose.onNodeWithContentDescription("Время на треке")
        compose.onNodeWithText("Качество GPS").assertDoesNotExist()
        compose.onNodeWithText("Непроверено", substring = true, ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Непроверенных GPS-точек", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Подозрение на подмену").assertDoesNotExist()
        compose.onAllNodesWithText("Старт").assertCountEquals(2)
        compose.onAllNodesWithText("Финиш").assertCountEquals(2)
        compose.onNodeWithText("Стоянка > 10 мин").assertExists()
        compose.onNodeWithText("Пунктир · оценка без GPS").performScrollTo().assertIsDisplayed()
        org.junit.Assert.assertTrue(slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription].endsWith(" · 01:00"))
        val play = compose.onNodeWithContentDescription("Воспроизвести маршрут").assertIsDisplayed()
        val playBounds = play.fetchSemanticsNode().boundsInRoot
        val sliderBounds = slider.fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("Play $playBounds, scrubber $sliderBounds", playBounds.center.x < sliderBounds.left)
        org.junit.Assert.assertEquals(playBounds.center.y, sliderBounds.center.y, 1f)
        compose.onNodeWithText("Эффекты", substring = true).assertDoesNotExist()
        compose.onNodeWithText("×300").assertDoesNotExist()
        capture("completed-review-route-card")
        play.performClick()
        compose.mainClock.advanceTimeBy(450)
        val pause = compose.onNodeWithContentDescription("Пауза воспроизведения").assertIsDisplayed()
        capture("review-player-running")
        pause.performClick()
        compose.mainClock.advanceTimeBy(200)
        val pausedAt = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        org.junit.Assert.assertTrue(pausedAt > 0f && pausedAt < 1f)
        compose.mainClock.advanceTimeBy(500)
        org.junit.Assert.assertEquals(pausedAt, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        compose.onNodeWithText("Скорость, км/ч").performScrollTo().assertIsDisplayed()
        slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.14f) }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText(" · 22:25", substring = true, useUnmergedTree = true).assertIsDisplayed()
        capture("completed-review-gps-gap")
        slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.25f) }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText(" · 22:45", substring = true, useUnmergedTree = true).assertIsDisplayed()
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText(" · 23:30", substring = true, useUnmergedTree = true).assertIsDisplayed()
        org.junit.Assert.assertEquals(.5f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
        compose.onNodeWithText("Стоянка · 1 ч 00 мин").performScrollTo().assertIsDisplayed()
        capture("completed-review-mid-stop")
        slider.performScrollTo().assertIsDisplayed()
        slider.performTouchInput {
            down(center)
            moveTo(Offset(width * .61f, centerY))
            moveTo(Offset(width * .75f, centerY))
        }
        try {
            val whileDragging = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
            org.junit.Assert.assertTrue("Progress before lifting the finger: $whileDragging", whileDragging > .60f)
            capture("completed-review-dragging")
        } finally {
            slider.performTouchInput { up() }
        }
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        compose.mainClock.advanceTimeBy(500)
        capture("completed-review-replay")

        val measurements = hasAnyAncestor(hasTestTag("hike-measurements"))
        val temperature = compose.onNode(measurements and androidx.compose.ui.test.hasText("Температура"))
        val altitude = compose.onNode(measurements and androidx.compose.ui.test.hasText("Высота"))
        val humidity = compose.onNode(measurements and androidx.compose.ui.test.hasText("Влажность"))
        val detail = hasAnyAncestor(hasTestTag("hike-measurement-detail"))
        val zoom = compose.onNode(detail and hasContentDescription("Приблизить график"))
        temperature.performScrollTo().assertIsSelected()
        compose.onNodeWithText("Замеры за поход").assertExists()
        compose.onNode(measurements and androidx.compose.ui.test.hasText("Заряд")).performScrollTo().assertIsDisplayed()
        capture("completed-review-measurements")

        compose.onNode(measurements and androidx.compose.ui.test.hasText("Скорость"))
            .performScrollTo().performClick()
        compose.onNodeWithText("Скорость · км/ч").assertIsDisplayed()
        compose.onNodeWithText("средняя в движении").assertExists()
        capture("completed-review-speed")

        altitude.performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Высота от старта · м").assertIsDisplayed()
        compose.onNodeWithText("подъём / спуск").assertExists()
        zoom.performClick()
        compose.onNode(detail and hasContentDescription("Показать весь период")).assertIsEnabled().performClick()
        capture("completed-review-altitude")
        humidity.performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Влажность · %").assertIsDisplayed()
        compose.onNodeWithText("Закат", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun activeHikeDetailKeepsTheSelectedTimeAndMeasurementAsPointsArrive() {
        val app = RuntimeEnvironment.getApplication()
        val start = LocalDateTime.parse("2026-11-29T10:00").atZone(ZoneId.systemDefault()).toEpochSecond()
        val device = "active-review-gadget"
        val name = "Тропа вдоль реки"
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 1, live = false)
        val seed = demo.recorded().first.first()
        fun sample(minute: Int): PointRow {
            val ts = start + minute * 60
            val point = seed.copy(
                timeUtc = ts, lat = 60.1 + minute * .0004, lon = 30.4 + minute * .0002,
                src = 1, steps = minute * 65L, speedKmh = 3.2, uncertain = false, spoof = false,
                breakBefore = false, measurementGap = false,
            )
            return PointRow(device, start, ts, Codec.encode(point))
        }

        val state = HikeStateMsg(HikeStateMsg.ACTIVE, HikeStateMsg.SNAPSHOT, 1, start, 0, 0)
        val dao = StoreDb.get(app).dao()
        runBlocking(Dispatchers.IO) {
            dao.putPoints((0..60).map(::sample))
            dao.putHike(HikeRow(device, start, name))
            dao.putHikeState(HikeStateRow(device, start, state.revision, Codec.encode(state)))
        }
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        fun waitForText(text: String, ignoreCase: Boolean = false) {
            compose.waitUntil(10_000) {
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(100)
                compose.onAllNodesWithText(text, ignoreCase = ignoreCase).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.onNodeWithText("Походы").performClick()
        waitForText(name)
        compose.onNodeWithText(name).performClick()
        waitForText("Темп ходьбы", ignoreCase = true)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("· в процессе").assertIsDisplayed()
        compose.onNodeWithTag("review-glass").assertIsDisplayed()
        capture("active-hike-summary")
        compose.onNodeWithText("Последняя точка").assertExists()
        compose.onNodeWithText("Финиш").assertDoesNotExist()
        val slider = compose.onNodeWithContentDescription("Время на треке")
        slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        fun selectedTime(time: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, time)
        compose.onNode(selectedTime("10:30")).assertExists()
        capture("active-hike-replay")

        val humidity = compose.onNode(hasAnyAncestor(hasTestTag("hike-measurements")) and androidx.compose.ui.test.hasText("Влажность"))
        humidity.performScrollTo().performClick().assertIsSelected()
        compose.mainClock.autoAdvance = false
        runBlocking(Dispatchers.IO) { dao.putPoints((61..70).map(::sample)) }
        // The summary and the loaded track are independent Room queries. Wait for
        // the slider itself to reflect 30 min selected on the updated 70 min track.
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            val fraction = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
            kotlin.math.abs(fraction - 30f / 70f) < .001f
        }
        compose.mainClock.autoAdvance = true
        humidity.assertIsSelected()
        compose.onNode(selectedTime("10:30")).assertExists()
        slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.onNode(selectedTime("11:10")).assertExists()

        compose.mainClock.autoAdvance = false
        val ended = state.copy(phase = HikeStateMsg.ENDED, revision = 2, endedAt = start + 70 * 60)
        runBlocking(Dispatchers.IO) {
            dao.putHikeState(HikeStateRow(device, start, ended.revision, Codec.encode(ended)))
        }
        waitForText("Финиш")
        compose.onNodeWithText("Последняя точка").assertDoesNotExist()
        humidity.assertIsSelected()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h720dp-xhdpi")
    fun kilometerPaceShowsExactIntervalOnTapAndWhileDragging() {
        val zone = ZoneId.systemDefault()
        val start = LocalDateTime.parse("2026-11-29T10:00").atZone(zone).toInstant().toEpochMilli()
        val minute = 60_000L
        val samples = listOf(
            ActivitySample(start, start + 5 * minute, 300.0),
            ActivitySample(start + 5 * minute, start + 10 * minute, 600.0),
            // The scrub target needs a recorded stop, not a missing part of the kilometre.
            ActivitySample(start + 10 * minute, start + 15 * minute, 0.0),
            ActivitySample(start + 15 * minute, start + 20 * minute, 0.0),
            ActivitySample(start + 20 * minute, start + 25 * minute, 0.0),
            ActivitySample(start + 25 * minute, start + 30 * minute, 300.0),
        )
        val review = HikeReview(
            start, start + 30 * minute, samples, emptyList(), AltitudeReview(emptyList(), null, null), zone,
            fromTrack = true,
        )
        compose.setContent { VabuTheme { PaceHistory(review) } }
        val chart = compose.onNodeWithContentDescription("График темпа по километрам").assertIsDisplayed()
        chart.performTouchInput { click(Offset(width * .50f, height * .48f)) }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Км 1 · 11:40 мин/км"))
            .assertIsDisplayed()
        chart.performTouchInput {
            down(Offset(width * .55f, height * .48f))
            moveTo(Offset(width * .96f, height * .48f))
        }
        try {
            compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1–1,2 км · 16:40 мин/км"))
                .assertIsDisplayed()
            capture("pace-kilometer-scrub")
            chart.performTouchInput { moveTo(Offset(width * .55f, height * .48f)) }
            compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Км 1 · 11:40 мин/км"))
                .assertIsDisplayed()
        } finally {
            chart.performTouchInput { up() }
        }

        // A vertical page scroll through the chart must leave the selected kilometer alone.
        chart.performTouchInput {
            down(Offset(width * .96f, height * .32f))
            moveTo(Offset(width * .96f, height * .68f))
            up()
        }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Км 1 · 11:40 мин/км"))
            .assertIsDisplayed()
        compose.onNodeWithText("Все интервалы (2)").performClick()
        compose.onNodeWithText("11:40 мин/км").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h720dp-xhdpi")
    fun legacyPaceKeepsTheOriginalIntervalValueOnTap() {
        val zone = ZoneId.systemDefault()
        val hour = 3_600_000L
        val samples = listOf(
            ActivitySample(0, hour, 3_600.0),
            ActivitySample(hour, 2 * hour, 0.0),
            ActivitySample(2 * hour, 2 * hour + hour / 2, 1_800.0),
            ActivitySample(26 * hour, 27 * hour, 4_000.0),
        )
        val review = HikeReview(0, 27 * hour, samples, emptyList(), AltitudeReview(emptyList(), null, null), zone)
        compose.setContent { VabuTheme { PaceHistory(review) } }
        val chart = compose.onNodeWithContentDescription("График темпа по километрам").assertIsDisplayed()
        chart.performTouchInput { click(Offset(width * .61f, height * .48f)) }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "3,6–5,4 км · 16:40 мин/км"))
            .assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h720dp-xhdpi")
    fun hikeHeaderFitsLongNameAndDateOnNarrowScreen() {
        val app = RuntimeEnvironment.getApplication()
        val zone = ZoneId.systemDefault()
        val start = LocalDateTime.parse("2026-11-29T10:00").atZone(zone).toEpochSecond()
        val end = LocalDateTime.parse("2026-12-01T14:00").atZone(zone).toEpochSecond()
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 1, live = false)
        val point = demo.recorded().first.first()
        val name = "Прогулка у озера и вдоль северного берега"
        val device = "header-gadget"
        val dao = StoreDb.get(app).dao()
        runBlocking(Dispatchers.IO) {
            dao.putPoints(listOf(PointRow(device, start, start, Codec.encode(point.copy(timeUtc = start)))))
            dao.putHike(HikeRow(device, start, name))
            val state = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, start, end, 0)
            dao.putHikeState(HikeStateRow(device, start, state.revision, Codec.encode(state)))
        }
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        val deviceLabel = "Устройство"
        val labelLayouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(deviceLabel, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(labelLayouts) }
        val layout = labelLayouts.single()
        org.junit.Assert.assertEquals(deviceLabel.length, layout.getLineEnd(0, visibleEnd = true))
        val lastLetter = layout.getBoundingBox(deviceLabel.lastIndex)
        org.junit.Assert.assertTrue("The last letter must fit in the tab", lastLetter.right <= layout.size.width + 1f)
        capture("device-label-narrow")
        compose.onNodeWithText("Походы").performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(name).performClick()
        val dateLabel = "29 ноября — 1 декабря 2026"
        compose.waitUntil(5_000) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodesWithText(dateLabel).fetchSemanticsNodes().isNotEmpty()
        }
        capture("hike-header-narrow")
        val title = compose.onNodeWithText(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val date = compose.onNodeWithText(dateLabel).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val edit = compose.onNodeWithContentDescription("Действия с походом")
            .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp).fetchSemanticsNode().boundsInRoot
        val back = compose.onNodeWithContentDescription("Назад к походам")
            .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(title.right <= edit.left + 1f)
        org.junit.Assert.assertTrue(back.bottom <= title.top)
        org.junit.Assert.assertTrue(title.top in edit.top..edit.center.y)
        org.junit.Assert.assertEquals(title.left, date.left, 1f)
        org.junit.Assert.assertTrue(title.bottom <= date.top)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("Действия с походом").performClick()
        compose.onNodeWithText("Скопировать итоги").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(400)
        capture("review-actions-narrow", withMenu = true)
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun finishedHikeOnNarrowHome() = finishedHikeScreenshot("home-finished-hike-narrow", captureSheet = true)

    private fun finishedHikeScreenshot(name: String, captureSheet: Boolean = false) {
        val app = RuntimeEnvironment.getApplication()
        val preferences = app.getSharedPreferences("emulator-v2", 0)
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false, storage = object : EmulatorStorage {
            override fun load(): ByteArray? = null
            override fun save(bytes: ByteArray): Boolean =
                preferences.edit().putString("checkpoint", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        })
        demo.restart(historyMin = 34, day = LocalDate.of(2026, 12, 3), live = false)
        val state = demo.stateMessage()
        org.junit.Assert.assertEquals(Proto.ACK_OK, demo.hikeAction(Cmd.HikeAction(HikeStateMsg.FINISH, state.hike, state.revision, 1)))

        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(app)
        compose.setContent { VabuTheme { App(vm) } }
        compose.waitUntil(15_000) {
            compose.mainClock.advanceTimeBy(100)
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            vm.repo.lifecycle.value?.phase == HikeStateMsg.ENDED && vm.repo.lifecycleFresh.value &&
                vm.repo.statusFresh.value && !vm.repo.stats.value.syncing
        }
        shot(name)
        compose.onNodeWithText("Поход завершён").assertIsDisplayed()
        compose.onNodeWithText("GPS: выключен").assertIsDisplayed()
        compose.onNodeWithTag("home-gps").assertHasNoClickAction()
        compose.onNodeWithText("GPS выключен после завершения похода.").assertDoesNotExist()
        compose.onNodeWithText(Fmt.dateTime(demo.stateMessage().endedAt * 1000)).assertIsDisplayed()
        compose.onNodeWithText("Начать поход").assertIsEnabled().assertIsDisplayed().performClick()
        compose.waitUntil(5000) {
            compose.mainClock.advanceTimeBy(100)
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            vm.repo.lifecycle.value?.phase == HikeStateMsg.ACTIVE && vm.repo.status.value?.recording == true &&
                vm.repo.statusFresh.value && !vm.repo.hikeBusy.value && !vm.repo.stats.value.syncing
        }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("Начать поход?").assertDoesNotExist()
        compose.onNodeWithText("Идёт запись").assertIsDisplayed()
        if (captureSheet) {
            val distanceLabel = compose.onNodeWithText("ПРОЙДЕНО").fetchSemanticsNode().boundsInRoot
            val temperatureLabel = compose.onNodeWithText("НА ПРИБОРЕ").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue(distanceLabel.right <= temperatureLabel.left)
            capture("home-glass-live-narrow")
            compose.onNodeWithText("Пауза").assertHeightIsEqualTo(48.dp).performClick()
            compose.mainClock.advanceTimeBy(50)
            compose.onNodeWithText("Ждём ответ…").assertIsDisplayed()
            compose.onNodeWithText("Пауза").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Завершить поход").assertIsNotEnabled()
            compose.waitUntil(5000) {
                ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
                vm.repo.status.value?.recording == false
            }
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("Запись на паузе").assertIsDisplayed()
            capture("home-controls-paused-narrow")
            compose.onNodeWithContentDescription("Завершить поход").assertWidthIsEqualTo(48.dp).performClick()
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("Вернуться").performClick()
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("Запись на паузе").assertIsDisplayed()
            compose.onNodeWithText("Продолжить").performClick()
            compose.waitUntil(5000) {
                ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
                vm.repo.status.value?.recording == true
            }
            compose.mainClock.advanceTimeBy(500)
            val start = checkNotNull(vm.repo.hikeStartMs.value)
            val status = checkNotNull(vm.repo.status.value)
            compose.runOnIdle {
                vm.repo.hikeStartMs.value = status.timeUtcMs - (44 * 60 + 54) * 60_000L
            }
            compose.mainClock.advanceTimeBy(250)
            compose.onNodeWithText("1 д 20:54").assertIsDisplayed()
            capture("home-glass-long-duration-narrow")
            compose.runOnIdle { vm.repo.hikeStartMs.value = start }
            compose.mainClock.advanceTimeBy(250)
            captureFinishSheet("home-finish-sheet-narrow")
            captureSdFailure(vm, "home-gadget-critical-narrow")
        }
    }

    private fun captureSdFailure(vm: AppViewModel, name: String) {
        compose.runOnIdle { vm.demo.setSdFailure(true) }
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.status.value?.sdOk == false
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Запись не подтверждена").assertIsDisplayed()
        compose.onNodeWithText("Состояние похода сохранено").assertDoesNotExist()
        compose.onNodeWithContentDescription("Критическая проблема устройства").assertExists()
        compose.onNodeWithTag("home-device-issue").assertIsDisplayed()
        compose.onNodeWithText("SD недоступна", substring = true).assertDoesNotExist()
        capture(name)
        compose.onNodeWithTag("home-device-issue").performClick()
        // shot() advances the demo by six seconds, which can expire the status
        // snapshot while its replacement is still in the transport queue.
        compose.waitUntil(5_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.statusFresh.value && vm.repo.status.value?.sdOk == false &&
                compose.onAllNodesWithText("SD недоступна").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Сбой SD").fetchSemanticsNodes().isNotEmpty()
        }
        // A node is visible before the crossfade has finished. Capture only
        // the settled device panel while the same STATUS is still fresh.
        settleHomeTransition()
        org.junit.Assert.assertTrue(vm.repo.statusFresh.value && vm.repo.status.value?.sdOk == false)
        capture("device-sd-unavailable-$name")
        compose.onNodeWithText("Устройство").assertIsSelected()
        compose.onNodeWithText("SD недоступна").assertIsDisplayed()
        compose.onNodeWithText("Сбой SD").assertExists()
    }

    private fun captureFinishSheet(name: String) {
        compose.onNodeWithContentDescription("Завершить поход").assertIsEnabled().performClick()
        // Let the sheet settle without advancing beyond the five-second STATUS lifetime.
        settleHomeTransition()
        capture(name, withDialog = true)
        compose.onNodeWithText("Завершить поход?").assertIsDisplayed()
        compose.onNodeWithText("Длительность").assertIsDisplayed()
        val finish = compose.onNodeWithTag("finish-hike-confirm").assertIsEnabled().assertIsDisplayed()
        val keepRecording = compose.onNodeWithText("Вернуться").assertIsDisplayed()
        val finishBounds = finish.fetchSemanticsNode().boundsInRoot
        val keepBounds = keepRecording.fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(keepBounds.right < finishBounds.left)
        org.junit.Assert.assertEquals(keepBounds.height, finishBounds.height, 1f)
        org.junit.Assert.assertEquals(keepBounds.top, finishBounds.top, 1f)
        keepRecording.performClick()
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("Идёт запись").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp-xhdpi")
    fun multiDayChartsShowRecordedDatesAndDuration() {
        compose.mainClock.autoAdvance = false
        val demo = DemoDevice(CoroutineScope(Dispatchers.Unconfined), autoStart = false)
        demo.restart(historyMin = 20, live = false)
        val sample = demo.recorded().first.first().toTrackPoint()
        val zone = ZoneId.of("Europe/Moscow")
        val start = LocalDateTime.parse("2026-11-13T09:53").atZone(zone).toInstant().toEpochMilli()
        val duration = (269 * 60L + 19) * 60_000
        val end = start + duration
        val windowMinutes = 4 * 24 * 60
        val track = (0..windowMinutes step 5).filterNot { it in 540..3_600 }.map { minute ->
            val wave = sin(minute * 0.005)
            sample.copy(
                tsUtcMs = end - (windowMinutes - minute) * 60_000L,
                tempCorr = 19.0 + 6 * wave,
                tempRaw = 20.0 + 6 * wave,
                humidity = 54.0 + 9 * wave,
                pressureHpa = 1003.0 + 7 * wave,
                relativeAltitudeM = 85 * wave,
                battPercent = 100 - minute * 75 / windowMinutes,
                steps = 44,
            )
        }
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        val metric = androidx.compose.runtime.remember {
                            androidx.compose.runtime.mutableStateOf(com.vabugeode.app.ui.screens.Metric.TEMP)
                        }
                        ChartsBody(track, start, null, "Сводка похода", metric.value) { metric.value = it }
                    }
                }
            }
        }
        shot("charts-multi-day")
        compose.onAllNodesWithText(Fmt.num(track.last().tempRaw)).assertCountEquals(2)
        compose.onNodeWithText("с поправкой", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Замер · 24 ноября, 15:12").assertExists()
        compose.onNodeWithText("Последняя запись").assertExists()
        compose.onNodeWithText("11 д 5 ч 19 мин").assertExists()
        compose.onNodeWithContentDescription("Следующие показатели").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("ЗАРЯД").performScrollTo().performClick()
        shot("charts-battery")
        compose.onNodeWithText("Колебания оценки заряда сглажены.").assertExists()
        compose.onNodeWithText("Замер · 24 ноября, 15:12").assertIsDisplayed()
    }

    @Test
    fun compassSettings() {
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        vm.repo.use(com.vabugeode.app.transport.NoTransport)
        vm.repo.compassState.value = 3
        vm.repo.info.value = com.vabugeode.app.model.DeviceInfo("vabuGEOde", "ESP32-S3", "0.1.16", 10, 7600, 7500, "GPS", emptyList())
        vm.repo.navigationState.value = 19
        compose.setContent { VabuTheme {
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())
            ) { com.vabugeode.app.ui.screens.CompassPanel(vm) }
        } }
        shot("11_compass_settings")
        compose.onNodeWithText("GPS И ШАГИ").assertExists()
        compose.onNodeWithText("Начало от телефона").assertDoesNotExist()
        compose.onNodeWithText("Сохранить калибровку").assertDoesNotExist()
        compose.onNodeWithText("ПОПРАВКА ТЕМПЕРАТУРЫ").assertDoesNotExist()
        compose.onNodeWithText("Шаг · 75 см").performClick()
        shot("12_navigation_advanced")
        compose.onNodeWithTag("step-save").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("151")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Введите от 30 до 150 см").assertIsDisplayed()
        compose.onNodeWithTag("step-save").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("88")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("step-save").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Сохранить шаг 88 см?").assertIsDisplayed()
        capture("step-legacy", withDialog = true)
        compose.onNodeWithText("Отмена").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Шаг · 75 см").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    fun mapPointLinkOnlyCreatesTheConfirmedLocalPin() {
        val vm = startedMap()
        fun tap(text: String) {
            compose.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
            compose.mainClock.advanceTimeBy(600)
        }
        tap("Метки и цели")
        tap("Новая метка")
        compose.mainClock.advanceTimeBy(600)
        tap("Ввести координаты")
        compose.onNodeWithText("Широта").assertIsDisplayed()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        capture("pin-link-hint", withDialog = true)
        compose.onNodeWithText("Название (по желанию)").performTextReplacement("Родник")
        compose.onNodeWithText("Широта").performTextReplacement("https://maps.google.com/?q=61.1,33.2")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("61.1").assertExists()
        compose.onNodeWithText("33.2").assertExists()
        compose.onNodeWithText("Долгота").performTextReplacement("https://yandex.ru/maps/?ll=20,50")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Сохранить на телефоне").assertIsNotEnabled()
        compose.onNodeWithText("Точка не найдена. Вставьте координаты.").assertIsDisplayed()
        compose.onNodeWithText("https://", substring = true).assertDoesNotExist()
        capture("pin-link-rejected", withDialog = true)
        compose.onNodeWithText("Долгота").performTextReplacement(
            "https://yandex.ru/maps/?ll=20%2C50&whatshere%5Bpoint%5D=30.31%2C59.93")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Точка не найдена. Вставьте координаты.").assertDoesNotExist()
        compose.onNodeWithText("59.93").assertExists()
        compose.onNodeWithText("30.31").assertExists()
        compose.onNodeWithText("Родник").assertExists()
        org.junit.Assert.assertTrue(vm.hikeGoals.plan.value.savedMarks.isEmpty())
        compose.onNodeWithText("По прямой", substring = true).assertIsDisplayed()
        capture("pin-link-ready", withDialog = true)
        tap("Сохранить на телефоне")
        val plan = vm.hikeGoals.plan.value
        org.junit.Assert.assertTrue(plan.goals.isEmpty())
        org.junit.Assert.assertNull(vm.demo.hikeTarget)
        org.junit.Assert.assertEquals("Родник", plan.savedMarks.single().text)
        org.junit.Assert.assertEquals(59.93 to 30.31, plan.savedMarks.single().let { it.lat to it.lon })
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun mapPointLinkWithLargeTextAndNarrowScreen() {
        var result: Pair<Double, Double>? = null
        val origin = androidx.compose.runtime.mutableStateOf<com.vabugeode.app.data.GoalFix?>(
            com.vabugeode.app.data.GoalFix(123, -3.21, 120.34))
        compose.setContent { VabuTheme {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)
            ) {
                Surface {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        com.vabugeode.app.ui.screens.HikeTargetForm("", "", true, localName = "Лагерь", origin = origin.value,
                            onConfirm = { a, b -> result = a to b }, onClearTarget = {})
                    }
                }
            }
        } }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Широта").performScrollTo().performTextReplacement("https://maps.app.goo.gl/example")
        compose.onNodeWithText("Точка не найдена. Вставьте координаты.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("По прямой", substring = true).assertDoesNotExist()
        capture("pin-link-large-error")
        compose.onNodeWithText("Широта").performTextReplacement("https://openstreetmap.org/?mlat=-3.2&mlon=120.34#map=10/1/2")
        compose.onNodeWithText("Сохранить на телефоне").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("По прямой", substring = true).assertIsDisplayed()
        capture("pin-link-large")
        for (noFix in listOf(null, com.vabugeode.app.data.GoalFix(0, 59.0, 30.0),
            com.vabugeode.app.data.GoalFix(2, 0.0, 0.0))) {
            compose.runOnIdle { origin.value = noFix }
            compose.onNodeWithText("По прямой", substring = true).assertDoesNotExist()
        }
        compose.runOnIdle { origin.value = com.vabugeode.app.data.GoalFix(6, -3.2, 120.34) }
        compose.onNodeWithText("Рядом", substring = true).assertExists()
        org.junit.Assert.assertNull(result)
        compose.onNodeWithText("Сохранить на телефоне").performClick()
        org.junit.Assert.assertEquals(-3.2 to 120.34, result)
    }

    @Test
    fun mapPointLinkKeepsSameFrameManualEditsAndNeverConfirmsOldValues() {
        var result: Pair<Double, Double>? = null
        compose.setContent { VabuTheme {
            com.vabugeode.app.ui.screens.HikeTargetForm("10", "20", true, localName = "Лагерь",
                onConfirm = { a, b -> result = a to b }, onClearTarget = {})
        } }
        compose.mainClock.advanceTimeBy(300)
        fun edit(label: String) = requireNotNull(compose.onNodeWithText(label).fetchSemanticsNode()
            .config[SemanticsActions.SetText].action)
        val north = edit("Широта")
        val east = edit("Долгота")
        val save = requireNotNull(compose.onNodeWithText("Сохранить на телефоне").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action)
        compose.runOnIdle {
            north(AnnotatedString("59.95"))
            east(AnnotatedString("30.32"))
            save()
        }
        compose.mainClock.advanceTimeBy(300)
        org.junit.Assert.assertNull(result)
        compose.onNodeWithText("59.95").assertExists()
        compose.onNodeWithText("30.32").assertExists()
        compose.onNodeWithText("Сохранить на телефоне").performClick()
        org.junit.Assert.assertEquals(59.95 to 30.32, result)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun markedCoordinatesMayOnlyBeSwappedExplicitly() {
        var result: Pair<Double, Double>? = null
        compose.setContent { VabuTheme {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)
            ) {
                Surface {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        com.vabugeode.app.ui.screens.HikeTargetForm("30.31", "59.93", true, localName = "Лагерь",
                            origin = com.vabugeode.app.data.GoalFix(1000, 59.92, 30.31),
                            onConfirm = { a, b -> result = a to b }, onClearTarget = {})
                    }
                }
            }
        } }
        compose.mainClock.autoAdvance = true
        val swap = "Поменять широту и долготу местами"
        val action = compose.onNodeWithContentDescription(swap)
        val stale = requireNotNull(action.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        action.assertIsDisplayed().assertHeightIsEqualTo(48.dp).assertWidthIsEqualTo(48.dp)
        capture("pin-swap-before")
        action.performClick()
        compose.onNodeWithText("1,11", substring = true).assertIsDisplayed()
        capture("pin-swap-after")
        action.performClick()
        compose.onNodeWithText("1,11", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Долгота").performTextReplacement("120")
        compose.runOnIdle { stale() }
        compose.onNodeWithText("120").assertExists()
        compose.onNodeWithContentDescription(swap).assertDoesNotExist()
        compose.onNodeWithText("Долгота").performTextReplacement("−3,2")
        compose.onNodeWithText("Широта").performTextReplacement("120.34")
        compose.onNodeWithContentDescription(swap).performScrollTo().performClick()
        compose.onNodeWithText("−3,2").assertExists()
        org.junit.Assert.assertNull(result)
        compose.onNodeWithText("Сохранить на телефоне").performScrollTo().performClick()
        org.junit.Assert.assertEquals(-3.2 to 120.34, result)
    }

    @Test
    fun hikeTargetFormLocksTheExactCoordinatesAwaitingConfirmation() {
        compose.setContent { VabuTheme {
            com.vabugeode.app.ui.screens.HikeTargetForm(
                "60.1", "30.2", true, {}, {}, { _, _ -> }, {}, active = true, saving = true,
            )
        } }
        compose.onNodeWithText("Широта").assertIsNotEnabled()
        compose.onNodeWithText("Долгота").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Изменить знак · Широта").assertIsNotEnabled()
        compose.onNodeWithText("Убрать цель").assertIsNotEnabled()
        compose.onNodeWithText("Ждём подтверждение…").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun hikeTargetFormAcceptsPaperCoordinatesWithoutSending() {
        var result: Pair<Double, Double>? = null
        compose.setContent { VabuTheme {
            com.vabugeode.app.ui.screens.HikeTargetForm("", "", true, {}, {},
                onConfirm = { lat, lon -> result = lat to lon }, onClearTarget = {})
        } }
        compose.mainClock.advanceTimeBy(300)
        capture("target-minute-hint")
        compose.onNodeWithText("Широта").performTextReplacement("S 59°55.800′ W 120°07.407′")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("-59.93").assertExists()
        compose.onNodeWithText("-120.12345").assertExists()
        org.junit.Assert.assertNull(result)
        capture("target-minute-paste")
        compose.onNodeWithText("Долгота").performTextReplacement("S 59°55′48.0″ W 120°07′24.4″")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("-59.93").assertExists()
        compose.onNodeWithText("-120.1234444").assertExists()
        org.junit.Assert.assertNull(result)
        compose.onNodeWithText("Сохранить на устройстве").performClick()
        org.junit.Assert.assertEquals(-59.93 to -120.1234444, result)
    }

    @Test
    fun hikeTargetFormValidatesCoordinates() {
        compose.mainClock.autoAdvance=true
        var result:Pair<Double,Double>?=null
        compose.setContent { VabuTheme {
            com.vabugeode.app.ui.screens.HikeTargetForm("", "", true, {}, {}, onConfirm = { lat, lon -> result = lat to lon }, onClearTarget = {})
        } }
        compose.onNodeWithText("Широта").performSemanticsAction(SemanticsActions.SetText) {it(AnnotatedString("91"))}
        compose.onNodeWithText("Долгота").performSemanticsAction(SemanticsActions.SetText) {it(AnnotatedString("30.2"))}
        compose.onNodeWithText("Сохранить на устройстве").assertIsNotEnabled()
        compose.onNodeWithText("Широта от −90 до 90°").assertIsDisplayed()
        capture("target-range-error")
        compose.onNodeWithText("Широта").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("−42,5")) }
        compose.onNodeWithText("Сохранить на устройстве").performClick()
        org.junit.Assert.assertEquals(-42.5 to 30.2, result)
        compose.onNodeWithText("Широта").performSemanticsAction(SemanticsActions.SetText) {it(AnnotatedString("60.1"))}
        compose.onNodeWithText("Сохранить на устройстве").assertIsEnabled()
        capture("hike-target-coordinate-validation")
        compose.onNodeWithText("Сохранить на устройстве").performClick()
        org.junit.Assert.assertEquals(60.1 to 30.2,result)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w393dp-h873dp-xxhdpi")
    fun hikeTargetFormConfirmsOrClearsThePoint() {
        var result: Pair<Double, Double>? = null
        compose.setContent { VabuTheme {
            com.vabugeode.app.ui.screens.HikeTargetForm(
                "60.1", "30.2", true, {}, {},
                onConfirm = { lat, lon -> result = lat to lon },
                onClearTarget = { result = null },
            )
        } }
        compose.onNodeWithText("Цель следующего похода").assertIsDisplayed()
        capture("hike-target-form")
        compose.onNodeWithText("Сохранить на устройстве").performClick()
        org.junit.Assert.assertEquals(60.1 to 30.2, result)
        compose.onNodeWithText("Убрать цель").performClick()
        org.junit.Assert.assertNotNull(result)
        compose.onNodeWithText("Убрать с прибора").performClick()
        org.junit.Assert.assertNull(result)
    }

    @Test
    fun achievementsKeepLockedSecretsOutOfUi() {
        compose.mainClock.autoAdvance=true
        val all=com.vabugeode.app.achievements.AchievementCatalog.all.map {
            com.vabugeode.app.achievements.AchievementProgress(it,it.target*.25)
        }
        compose.setContent {VabuTheme {com.vabugeode.app.ui.screens.AchievementCollection(all,true,androidx.compose.foundation.layout.PaddingValues())}}
        compose.onNodeWithText("0 / 150").assertExists()
        shot("14_achievements")
        compose.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).performScrollToNode(
            androidx.compose.ui.test.hasText("Секретный архив",ignoreCase=true))
        shot("15_achievements_hidden")
        all.filter{it.badge.secret}.forEachIndexed {index,p ->
            org.junit.Assert.assertTrue("Closed secret leaked: $index",compose.onAllNodesWithText(p.badge.title).fetchSemanticsNodes().isEmpty())
            org.junit.Assert.assertTrue("Closed condition leaked: $index",compose.onAllNodesWithText(p.badge.condition).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun obtainedSecretBecomesVisible() {
        val badge=com.vabugeode.app.achievements.Achievement("fixture","Тестовая награда","Условие выполнено",com.vabugeode.app.achievements.BadgeGroup.JOURNAL,com.vabugeode.app.achievements.Rarity.COMMON,"fixture",1.0,secret=true)
        compose.setContent {VabuTheme {com.vabugeode.app.ui.screens.AchievementCollection(listOf(com.vabugeode.app.achievements.AchievementProgress(badge,1.0,1000000000000)),true,androidx.compose.foundation.layout.PaddingValues())}}
        compose.onNodeWithText("Тестовая награда").assertExists()
        compose.onNodeWithText("Условие выполнено").assertExists()
    }

    /** Вечер: после заката, идёт подмена GPS (сценарий, минута ~255). */
    @Test
    fun evening() {
        compose.mainClock.autoAdvance = false
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        vm.demo.restart(historyMin = 255)
        compose.setContent { VabuTheme { App(vm) } }
        shot("6_home_evening_spoof")
        compose.onNodeWithText("Графики").performClick()
        shot("7_charts_evening")
    }

    private fun startGpsSettings(fontScale: Float): AppViewModel {
        val app = RuntimeEnvironment.getApplication()
        RuntimeEnvironment.setFontScale(fontScale)
        app.getSharedPreferences("link", 0).edit().putString("source", "GADGET")
            .putString("gadget", "AA:BB:CC:DD:EE:01").commit()
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    com.vabugeode.app.ui.screens.SettingsScreen(
                        vm, androidx.compose.foundation.layout.PaddingValues(0.dp),
                        com.vabugeode.app.ui.screens.SettingsPage.GPS,
                    ) {}
                }
            }
        }
        compose.runOnIdle {
            vm.demo.handle(Cmd.PdrSettings(98, -120, true))
            vm.demo.handle(Cmd.SetIntervals(17, 129))
            vm.repo.use(com.vabugeode.app.transport.VirtualTransport(vm.viewModelScope, vm.demo))
            vm.repo.connect()
        }
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.deviceOptions.value?.movingSec == 17 && vm.repo.pdrSettings.value.strideCm == 98
        }
        compose.mainClock.advanceTimeBy(500)
        return vm
    }

    private fun editStepInGpsSettings(label: String, scale: Float) {
        val vm = startGpsSettings(scale)
        compose.onNodeWithText("Шаг · 98 см").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("109")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("step-save").performScrollTo().assertIsDisplayed()
        compose.mainClock.advanceTimeBy(300)
        capture("settings-step-$label")
        compose.onNodeWithTag("step-save").performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.pdrSettings.value.strideCm == 109 && !vm.repo.settingBusy.value
        }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("step-save").assertIsNotEnabled()
        val result = vm.demo.infoMsg(withOptions = true)
        org.junit.Assert.assertEquals(109, result.strideCm)
        org.junit.Assert.assertEquals(-120, result.options!!.headingOffset10)
        org.junit.Assert.assertTrue(result.options!!.inverted)
        compose.onNodeWithText("Шаг · 109 см").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        capture("settings-step-saved-$label")
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun gpsSettingsChangeStepWithoutMovingCompass() = editStepInGpsSettings("normal", 1f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun gpsSettingsChangeStepWithLargeText() = editStepInGpsSettings("large", 2f)

    private fun editRecordingIntervals(label: String, scale: Float) {
        val vm = startGpsSettings(scale)
        compose.onNodeWithText("17 с").assertExists()
        compose.onNodeWithText("129 с").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Интервалы записи").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("interval-save").assertIsNotEnabled()
        compose.onNodeWithTag("interval-moving").performScrollTo().performTextReplacement("0")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("От 1 до 3600 секунд").assertExists()
        compose.onNodeWithTag("interval-save").assertIsNotEnabled()
        compose.onNodeWithTag("interval-moving").performTextReplacement("5")
        // Let the disappearing validation row settle before scrolling again.
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("interval-camp").performTextReplacement("3601")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("interval-save").assertIsNotEnabled()
        val warning = compose.onNodeWithText("При интервале больше 330 с", substring = true)
        compose.onNodeWithTag("interval-camp").performTextReplacement("330")
        compose.mainClock.advanceTimeBy(300)
        warning.assertDoesNotExist()
        compose.onNodeWithTag("interval-camp").performTextReplacement("331")
        compose.mainClock.advanceTimeBy(300)
        warning.assertExists()
        compose.onNodeWithTag("interval-save").assertIsEnabled()
        compose.onNodeWithTag("interval-camp").performTextReplacement("300")
        compose.mainClock.advanceTimeBy(300)
        // Scroll the actual page. A focused TextField has its own scroll
        // semantics, which may compete with a synchronous performScrollTo.
        if (scale > 1f) {
            compose.onRoot().performTouchInput {
                swipeUp(startY = height * .74f, endY = height * .44f, durationMillis = 600)
            }
            compose.mainClock.advanceTimeBy(700)
        }
        compose.onNodeWithTag("interval-save").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(300)
        warning.assertDoesNotExist()
        capture("recording-edit-$label")
        compose.onNodeWithTag("interval-save").performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.deviceOptions.value?.campSec == 300 && !vm.repo.settingBusy.value
        }
        compose.mainClock.advanceTimeBy(300)
        val actual = vm.demo.infoMsg(withOptions = true).options!!
        org.junit.Assert.assertEquals(5, actual.movingSec)
        org.junit.Assert.assertEquals(300, actual.campSec)
        org.junit.Assert.assertEquals(-120, actual.headingOffset10)
        compose.onNodeWithText("5 с").assertExists()
        compose.onNodeWithText("300 с").performScrollTo().assertIsDisplayed()
        compose.mainClock.advanceTimeBy(300)
        capture("recording-saved-$label")
        compose.onNodeWithText("Интервалы записи").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("interval-moving").performTextReplacement("3")
        compose.onNodeWithText("Интервалы записи").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("5 с").assertExists()
        compose.runOnIdle { vm.repo.disconnect() }
        shot("recording-offline-$label")
        compose.onNodeWithText("Интервалы записи").assertDoesNotExist()
        compose.onNodeWithText("10 с").assertDoesNotExist()
        compose.onNodeWithText("60 с").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun gpsSettingsIntervalsRoundTrip() = editRecordingIntervals("normal", 1f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun gpsSettingsIntervalsAtDoubleScale() = editRecordingIntervals("large", 2f)

    /** Bound every gesture so a bad scroll target reports a test failure instead of hanging. */
    private fun showLongInterval(label: String, scale: Float) {
        startGpsSettings(scale)
        val title = compose.onNodeWithText("Интервалы записи")
        revealSetting(title)
        title.performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("interval-moving").performTextReplacement("3600")
        compose.mainClock.advanceTimeBy(500)
        val warning = compose.onNodeWithText("При интервале больше 330 с", substring = true)
        revealSetting(warning)
        compose.onNodeWithTag("interval-save").assertIsEnabled()
        capture("recording-warning-$label")
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun gpsSettingsIntervalsLong() = showLongInterval("normal", 1f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun gpsSettingsIntervalsLongLarge() = showLongInterval("large", 2f)

    private fun revealSetting(node: androidx.compose.ui.test.SemanticsNodeInteraction) {
        repeat(10) {
            val item = node.fetchSemanticsNode()
            if (item.boundsInRoot.height >= item.size.height - 1 && item.size.height > 0) {
                node.assertIsDisplayed()
                return
            }
            compose.onRoot().performTouchInput {
                swipeUp(startY = height * .78f, endY = height * .49f, durationMillis = 600)
            }
            compose.mainClock.advanceTimeBy(700)
        }
        node.assertIsDisplayed()
    }

    private fun editObservationArea(label: String, scale: Float) {
        val vm = startGpsSettings(scale)
        val before = vm.repo.blacklist.value.toList()
        org.junit.Assert.assertTrue(before.size >= 2)
        val first = before[0]
        val second = before[1]
        fun title(meters: Int) = "Диаметр · " + Fmt.num(meters / 500.0, 3).trimEnd('0').trimEnd(',') + " км"
        revealSetting(compose.onAllNodesWithText(title(first.radiusM))[0])
        compose.mainClock.advanceTimeBy(300)
        capture("gps-areas-$label")
        compose.onAllNodesWithText(title(first.radiusM))[0].performClick()
        compose.mainClock.advanceTimeBy(300)
        revealSetting(compose.onNodeWithTag("area-save"))
        compose.onNodeWithTag("area-save").assertIsNotEnabled()
        compose.onNodeWithTag("area-diameter").performTextReplacement("0,1")
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("area-save").assertIsNotEnabled()
        compose.onNodeWithText("От 0,2 до 100 км").assertExists()
        compose.onNodeWithTag("area-diameter").performTextReplacement("2,5")
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Радиус · 1,25 км").assertExists()
        capture("gps-diameter-$label")
        compose.onNodeWithTag("area-save").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText(title(1250)).assertExists()
        org.junit.Assert.assertEquals(1250, vm.repo.blacklist.value.first().radiusM)
        org.junit.Assert.assertEquals(second, vm.repo.blacklist.value[1])
        revealSetting(compose.onAllNodesWithText(title(second.radiusM))[0])
        compose.onAllNodesWithText(title(second.radiusM))[0].performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("area-diameter").performTextReplacement("3")
        compose.mainClock.advanceTimeBy(300)
        compose.onAllNodesWithText(title(second.radiusM))[0].performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("area-diameter").assertDoesNotExist()
        org.junit.Assert.assertEquals(second, vm.repo.blacklist.value[1])
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun gpsSettingsAreas() = editObservationArea("normal", 1f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun gpsSettingsAreasAtDoubleScale() = editObservationArea("large", 2f)

    private fun satelliteReadings(label: String, scale: Float) {
        RuntimeEnvironment.setFontScale(scale)
        val fix = com.vabugeode.app.model.GpsState(GpsFix.FIX_3D, 12, 0,
            1.1, 0.0, 0.0, null, emptyList(), false, 0)
        val withBars = fix.copy(satsInView = 16, satellites = List(16) {
            com.vabugeode.app.model.Satellite("GPS", it + 1, (it * 7) % 39 + 10, it < 12)
        })
        val value = androidx.compose.runtime.mutableStateOf(fix)
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    androidx.compose.foundation.layout.Column(
                        Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    ) {
                        com.vabugeode.app.ui.screens.SatelliteReadings(value.value)
                        com.vabugeode.app.ui.screens.SatelliteReadings(withBars)
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("12").assertIsDisplayed()
        compose.onNodeWithText("12 из 0", substring = true).assertDoesNotExist()
        compose.onNodeWithText("12 из 16").assertIsDisplayed()
        capture("satellites-$label")
        compose.runOnIdle { value.value = fix.copy(satsInView = 10) }
        compose.waitForIdle()
        compose.onNodeWithText("12").assertIsDisplayed()
        compose.runOnIdle { value.value = fix.copy(satsInView = 9, satsUsed = 0, fix = GpsFix.SEARCHING) }
        compose.waitForIdle()
        compose.onNodeWithText("Видно").assertIsDisplayed()
        compose.runOnIdle {
            value.value = fix.copy(satsInView = 24, satellites = List(24) {
                com.vabugeode.app.model.Satellite("BDS", 180 + it, it + 18, it < 12)
            })
        }
        compose.waitForIdle()
        compose.onNodeWithText("12 из 24").assertIsDisplayed()
        capture("satellites-dense-$label")
        compose.runOnIdle { value.value = withBars.copy(fix = GpsFix.OFF) }
        compose.waitForIdle()
        compose.onNodeWithText("GPS выключен").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun satellitesWithoutViewCount() = satelliteReadings("normal", 1f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun satellitesWithoutViewCountLarge() = satelliteReadings("large", 2f)
}
