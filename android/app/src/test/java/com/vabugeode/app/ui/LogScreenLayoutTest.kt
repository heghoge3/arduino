package com.vabugeode.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.Source
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.ui.screens.LogScreen
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogScreenLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String, withDialog: Boolean = false) {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread {
            val canvas = Canvas(bitmap)
            view.draw(canvas)
            if (withDialog) {
                val dialog = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog()).window!!.decorView
                val base = IntArray(2).also(view::getLocationOnScreen)
                val pos = IntArray(2).also(dialog::getLocationOnScreen)
                canvas.translate((pos[0] - base[0]).toFloat(), (pos[1] - base[1]).toFloat())
                dialog.draw(canvas)
            }
        }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "log-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun show(label: String, scale: Float) {
        val app = RuntimeEnvironment.getApplication()
        RuntimeEnvironment.setFontScale(scale)
        app.getSharedPreferences("demo", 0).edit().putBoolean("seeded", true).commit()
        val vm = AppViewModel(app)
        vm.demo.handle(Cmd.SetDebug(false))
        vm.link.setSource(Source.EMULATOR)
        compose.mainClock.autoAdvance = false
        var closed = false
        compose.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    LogScreen(vm, PaddingValues(0.dp)) { closed = true }
                }
            }
        }
        compose.runOnIdle { vm.repo.connect() }
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.deviceOptions.value?.debug == false
        }
        repeat(5) {
            ShadowLooper.idleMainLooper(150, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(150)
        }
        compose.onNodeWithContentDescription("Поделиться журналом").assertIsDisplayed()
        compose.onNodeWithText("Только на телефоне").assertIsDisplayed()
        capture("mismatch-$label")
        compose.onNodeWithText("Включить на приборе").assertIsDisplayed().performClick()
        compose.waitUntil(10_000) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            compose.mainClock.advanceTimeBy(100)
            vm.repo.deviceOptions.value?.debug == true
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("В пути · 1 мин", substring = true).assertIsDisplayed()
        capture("current-$label")
        compose.onNodeWithContentDescription("Только проблемы").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Только проблемы").assertIsDisplayed()
        compose.onNodeWithText("Телефон").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(300)
        capture("filtered-$label")
        compose.onNodeWithContentDescription("Поделиться журналом").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("В записях могут быть личные данные.").assertIsDisplayed()
        compose.onNodeWithText("Только лента").assertExists()
        capture("export-$label", withDialog = true)
        val full = compose.onNodeWithText("Полный журнал")
        if (scale > 1f) {
            compose.onNode(hasScrollAction() and hasAnyAncestor(isDialog())).performTouchInput { swipeUp() }
            compose.mainClock.advanceTimeBy(500)
        }
        full.assertIsDisplayed()
        compose.onNodeWithText("Получателя выберете", substring = true).assertIsDisplayed()
        capture("export-end-$label", withDialog = true)
        compose.onNodeWithContentDescription("Закрыть").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Поделиться").assertDoesNotExist()
        compose.onNodeWithContentDescription("Назад к диагностике").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    private fun card(label: String, scale: Float) {
        RuntimeEnvironment.setFontScale(scale)
        val app = RuntimeEnvironment.getApplication()
        val vm = AppViewModel(app)
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent {
            VabuTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg) {
                    LogScreen(vm, PaddingValues(0.dp)) {}
                }
            }
        }
        val activity = org.robolectric.Shadows.shadowOf(compose.activity)
        fun select(button: String, path: String, source: String?, duringPicker: Boolean = false) {
            compose.onNodeWithText(button).performScrollTo().performClick()
            val request = activity.nextStartedActivityForResult
            if (duringPicker) restore.emulateSavedInstanceStateRestore()
            val uri = android.net.Uri.parse("content://test/$path")
            org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
                source.orEmpty().byteInputStream()
            }
            compose.runOnUiThread {
                activity.receiveResult(request.intent,
                    if (source == null) android.app.Activity.RESULT_CANCELED else android.app.Activity.RESULT_OK,
                    android.content.Intent().setData(uri))
            }
        }
        compose.onNodeWithText("Прибор").performClick()
        val pick = "Журнал с карты"
        compose.onNodeWithText(pick).assertIsDisplayed()
        capture("card-entry-$label")
        select(pick, "cancel", null)
        compose.onNodeWithContentDescription("Назад в журнал").assertDoesNotExist()
        select(pick,"bad","not a log")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Нужен файл", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val text = listOf("SYS включение #42: питание (код 1), прошивка 0.1.64",
            "SYS перезагрузки: питание 11, сбой 0, сторож 0, про",
            "SYS ST mode=0 rec=1 gps=0/0",
            "SENS ENV T=21.1 U=4.058 I=15.3 90% mAh=365 avg=17.6",
            "SYS SYS heap=304K min=296K psram=2045K sd=? up=128901s boots=1983",
            "SYS ERR env=0 pwr=0 acc=0 sd=0",
            "PWR CAMP light=63483s naps=237746 park=1217 fail=0 gap=1525ms",
            "PWR CAMP polls 100ms=35685 250ms=29319 500ms=108126",
            "PWR DEEP ok=765 miss=0 last=51808ms mA=10.0",
            "SYS WAKE timer=1980 btn=2 motion=0 ble=4 reject=0").joinToString("\n") { "2026-12-30 02:39:07 +100 I $it" }
        val withDelays = text.replace("2026-12-30 02:39:07 +100 I SYS ST",
            "2026-12-28 18:05:23 +4 W SYS цикл стоял 9397624 мс\n" +
            "2026-12-30 02:35:49 +5 W SYS цикл стоял 2050 мс | POINT 2042\n" +
            "2026-12-30 02:39:07 +100 I SYS ST")
        select("Другой файл","same",withDelays)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Включена").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("90% · 4,058 В").assertExists()
        compose.onNodeWithContentDescription("Поделиться журналом").assertDoesNotExist()
        capture("card-summary-$label")
        compose.onNodeWithText("1982").performScrollTo().assertIsDisplayed()
        val breakdown = if (scale > 1.15f) "Таймер 1980\nКнопки 2" else "Таймер 1980 · Кнопки 2"
        compose.onNodeWithText(breakdown).performScrollTo().assertIsDisplayed()
        capture("wakes-$label")
        compose.onNodeWithText("Нет данных").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Другой файл").performScrollTo().assertIsDisplayed()
        capture("card-end-$label")
        val compare = "Сравнить запуски"
        val again = "Сравнить ещё"
        val newer = withDelays.replace("#42", "#4243").replace("питание 11,", "питание 4212,")
        compose.onNodeWithText(compare).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Нужен более свежий", substring = true).performScrollTo().assertIsDisplayed()
        capture("compare-choose-$label")
        select(compare, "same", null)
        compose.onNodeWithText(compare).assertExists()
        select(compare, "same", withDelays.replace("#42", "#41"))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Проверьте порядок файлов и прибор.").fetchSemanticsNodes().isNotEmpty()
        }
        select(compare, "same", newer, duringPicker = true)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(again).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("№42 → №4243").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("+4201").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(again).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Столько же", substring = true).assertExists()
        compose.onNodeWithText("№42 → №4243").performScrollTo().assertIsDisplayed()
        capture("compare-ok-$label")
        // Do not reread the first URI on rotation. The same URI already
        // points to the NEW data, so a second read could hide the delta.
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("+4201").assertExists()
        compose.onNodeWithText("№42 → №4243").assertIsDisplayed()
        compose.onNodeWithText("90% · 4,058 В").assertExists()
        capture("compare-restored-$label")
        select(again, "same", null)
        compose.onNodeWithText("+4201").assertExists()
        select(again, "same", newer.replace("питание 4212, сбой 0", "питание 4210, сбой 2"))
        compose.waitUntil(10_000) { compose.onAllNodesWithText("+2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Столько же", substring = true).assertDoesNotExist()
        compose.onNodeWithText("+4199").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(again).performScrollTo()
        capture("compare-types-$label")
        select(again, "same", "bad")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Нужен журнал", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("+4201").assertDoesNotExist()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Нужен журнал", substring = true).assertExists()
        compose.onNodeWithText("+4201").assertDoesNotExist()
        select(compare, "same", withDelays)
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Новых запусков").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("№42 → №42").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Задержки > 2\u00a0с · 2").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("2,05 с").assertIsDisplayed()
        val stage = if (scale > 1.15f) "Запись точки\n2,042 с" else "Запись точки · 2,042 с"
        compose.onNodeWithText(stage).assertIsDisplayed()
        capture("delay-$label")
        compose.onNodeWithText("2 ч 36 мин").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Пуск чипа").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Нумерация запусков").assertDoesNotExist()
        val incomplete = listOf(17, 20, 21, 22, 25).joinToString("\n") {
            "2026-12-27 09:14:23 +0 I SYS включение #$it: питание (код 1), прошивка 0.1.51"
        }
        select("Другой файл", "gaps", incomplete)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Нумерация запусков").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("4").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("№23–24").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Новых запусков").assertDoesNotExist()
        compose.onNodeWithText(compare).assertDoesNotExist()
        capture("gaps-$label")
        select("Другой файл","usb","2026-12-30 02:40:00 +0 I SYS включение #43: другое [0] 0.1.62 ROM=15")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Сброс через USB").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("0x15").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("90% · 4,058 В").assertDoesNotExist()
        compose.onNodeWithText("Последняя").assertDoesNotExist()
        compose.onNodeWithText("Выходы из сна").assertDoesNotExist()
        compose.onNodeWithText("Нумерация запусков").assertDoesNotExist()
        capture("card-usb-$label")
        compose.onNodeWithText("Режим экрана").assertDoesNotExist()
        for ((mode, description) in listOf("без ACK" to "Без подтверждения", "0x3E" to "Адрес 0x3E")) {
            select("Другой файл","panel","2026-12-30 02:40:00 +0 I SYS включение #44: пуск чипа [1] 0.1.64 ROM=01\n" +
                "2026-12-30 02:40:01 +1 I SENS I2C: LCD=$mode BME280=да INA219=да MPU6050=0x72 QMC=да")
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(description).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(description).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Режим экрана").assertIsDisplayed()
            if (mode == "без ACK") capture("panel-$label")
        }
        for ((code, labelText) in listOf(10 to "Сброс SDIO", 127 to "Причина неизвестна")) {
            select("Другой файл","other","2026-12-30 02:40:00 +0 I SYS включение #44: другое [$code] 0.1.62")
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(labelText).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(labelText).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("0x15").assertDoesNotExist()
            compose.onNodeWithText("Режим экрана").assertDoesNotExist()
        }
        for ((code, expected) in listOf("idle" to "Без опроса", "mount" to "Нет доступа", "io" to "Объём не прочитан")) {
            select("Другой файл", "card-$code", text.replace("sd=?", "sd=$code"))
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(expected).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Ошибки SD").assertDoesNotExist()
            compose.onNodeWithText("Сброс через USB").assertDoesNotExist()
            capture("probe-$code-$label")
        }
        select("Другой файл", "card-old", text.replace("sd=0", "sd=3"))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Ошибки SD").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Карта SD").assertDoesNotExist()
        compose.onNodeWithText("Объём не прочитан").assertDoesNotExist()
        compose.onNodeWithText("3").assertExists()
        compose.onNodeWithContentDescription("Назад в журнал").performClick()
        compose.onNodeWithText(pick).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun cardNormal() = card("normal", 1f)

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun cardNarrow() = card("large", 2f)

    @Test
    @Config(qualifiers = "w393dp-h850dp-xhdpi")
    fun normal() = show("normal", 1f)

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun narrow() = show("large", 2f)
}
