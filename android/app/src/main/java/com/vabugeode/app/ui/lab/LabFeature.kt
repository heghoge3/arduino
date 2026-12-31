package com.vabugeode.app.ui.lab

import android.content.SharedPreferences
import androidx.compose.runtime.*

internal enum class LabArea(val title: String) {
    CHARTS("Графики"), HISTORY("Походы"), REVIEW("Итоги"), HOME("Главная"),
    MAP("Карта"), DEVICE("Прибор"), STYLE("Отклик"),
}

internal enum class LabFeature(val area: LabArea, val title: String, val hint: String) {
    CHART_STORY(LabArea.CHARTS, "События на графике", "Самые заметные изменения за 10 минут. Нажми на событие, чтобы рассмотреть его."),
    CHART_COMPARE(LabArea.CHARTS, "Сравнение отрезков", "Выдели часть пути, запомни её и перемести границы второго отрезка."),
    CHART_REST(LabArea.CHARTS, "На ходу и на привале", "Сравни показания во время движения и остановок. Коснись привала."),
    CHART_POSITION(LabArea.CHARTS, "Где это было", "Коснись графика или маршрута. Точка и замер связаны по точному времени."),
    CHART_THRESHOLD(LabArea.CHARTS, "Время за порогом", "Сдвинь линию и посмотри, как долго было холоднее или теплее. Можно сменить датчик."),
    CHART_OVERLAY(LabArea.CHARTS, "Два датчика", "Добавь вторую линию и сравни, как меняются два показателя со временем."),
    CHART_RANGE(LabArea.CHARTS, "Быстрые интервалы", "Переключайся между недавними замерами и всем походом."),
    CHART_PEAKS(LabArea.CHARTS, "Крайние значения", "Перейди к минимуму или максимуму выбранного показателя."),
    MEMORY_SEED(LabArea.HISTORY, "Рождение отпечатка", "На карточке текущего похода из трека вырастают кольца. При паузе рисунок замирает."),
    MEMORY_ALBUM(LabArea.HISTORY, "Альбом отпечатков", "Выбери поход по рисунку колец. Отпечатки собраны по месяцам."),
    MEMORY_CALENDAR(LabArea.HISTORY, "Календарь по дням", "Листай месяцы стрелками. Точка под датой отмечает старт похода."),
    MEMORY_COMPARE(LabArea.HISTORY, "Сравнение отпечатков", "Коснись любого из двух отпечатков, чтобы выбрать другой поход."),
    MEMORY_SEASON(LabArea.HISTORY, "Рекорды сезона", "Коснись столбца, чтобы увидеть рекорды месяца. Ещё раз — вернуться к сезону."),
    MEMORY_RIBBON(LabArea.REVIEW, "Палитра пути", "Веди пальцем по ленте под картой. Нажми на термометр, чтобы увидеть высоту."),
    MEMORY_CHAPTERS(LabArea.REVIEW, "Главы похода", "Стрелки под картой ведут к соседним моментам похода."),
    MEMORY_PLAYBACK(LabArea.REVIEW, "Скорость повтора", "Под картой нажми на множитель ×300 и выбери скорость повтора."),
    MEMORY_CARD(LabArea.REVIEW, "Открытка", "Сохрани в PNG открытку по записи похода."),
    HOME_DIAL(LabArea.HOME, "Сменный датчик", "Нажми на правое число на стекле, чтобы сменить показатель."),
    HOME_LENS(LabArea.HOME, "Лупа графика", "Веди пальцем по графику на стекле для просмотра замеров."),
    HOME_SUN(LabArea.HOME, "Солнечная дуга", "Дуга меняет показания, таймер открывает расчёт светового дня."),
    HOME_LIGHT(LabArea.HOME, "Свет на стекле", "Цвет зависит от времени суток. Проведи пальцем по стеклу."),
    HOME_PINS(LabArea.HOME, "Моя панель", "Выбери любимые показатели через звезду рядом с заголовком."),
    HOME_FOCUS(LabArea.HOME, "Ритм шага", "Режим ходьбы с крупными цифрами. Коснись шкалы, чтобы сменить ориентир шагов в минуту."),
    MAP_TRAIL(LabArea.MAP, "Схема пути", "Выбери точку на треке. Схема работает без интернета."),
    MAP_COLOR(LabArea.MAP, "Цвет маршрута", "Посмотри, как вдоль пути менялись скорость, температура и высота."),
    MAP_PROFILE(LabArea.MAP, "Профиль высоты", "Веди пальцем по профилю и следи за точкой на маршруте."),
    MAP_RULER(LabArea.MAP, "Отрезок А–Б", "Отметь две точки и сравни расстояние и перепад высоты."),
    DEVICE_CHECK(LabArea.DEVICE, "Готовность", "Посмотри, что сейчас происходит с записью, картой памяти, питанием и GPS."),
    DEVICE_SIGNAL(LabArea.DEVICE, "Спутники по группам", "Выбери систему, чтобы сравнить силу сигнала и участие спутников в расчёте."),
    DEVICE_POWER(LabArea.DEVICE, "Пульс питания", "Посмотри, как менялись ток и напряжение на выбранном участке."),
    CAMP_CLOCK(LabArea.STYLE, "Ночлег", "Красный экран с часами и температурой. Нажатие на часы меняет яркость цифр."),
    SKY(LabArea.STYLE, "Погода на стекле", "Переключай сцены прямо на главной. Они не меняют замеры."),
    EYES(LabArea.STYLE, "Характер", "Коснись глаз в букве О несколько раз подряд."),
    PIXELS(LabArea.STYLE, "Пиксельные вкладки", "Набор иконок с подсветкой выбранной вкладки."),
    TACTILE(LabArea.STYLE, "Тактильный отклик", "Перейди на другую вкладку. Отклик зависит от системных настроек."),
}

internal data class LabRequest(val feature: LabFeature, val serial: Int)
internal val LocalLabRequest = compositionLocalOf<LabRequest?> { null }
internal val LocalLab = compositionLocalOf<LabState?> { null }
@Composable internal fun labOn(feature: LabFeature) = LocalLab.current?.enabled?.contains(feature) == true

internal enum class Verdict { KEEP, DROP }

internal val labDefaults = LabFeature.entries.toSet() - setOf(LabFeature.HOME_FOCUS, LabFeature.SKY, LabFeature.TACTILE)

@Stable
internal class LabState(private val prefs: SharedPreferences) {
    private val all = LabFeature.entries
    private fun readSet(key: String, fallback: Set<LabFeature> = emptySet()) =
        prefs.getStringSet(key, null)?.let { names -> all.filterTo(mutableSetOf()) { it.name in names } } ?: fallback
    var enabled by mutableStateOf<Set<LabFeature>>(readSet("enabled", labDefaults))
        private set
    var kept by mutableStateOf<Set<LabFeature>>(readSet("keep"))
        private set
    var dropped by mutableStateOf<Set<LabFeature>>(readSet("drop") - kept)
        private set
    var request by mutableStateOf<LabRequest?>(null)
        private set
    var showGuide by mutableStateOf(false)
    var catalog by mutableStateOf(!prefs.getBoolean("introduced", false))
    var overlay by mutableStateOf<LabFeature?>(null)
    var filter by mutableStateOf<String>("ALL")
    var overview by mutableStateOf(false)
    var lastTried: LabFeature? = null
        private set
    private var serial = 0
    fun dismissCatalog() {
        catalog = false
        prefs.edit().putBoolean("introduced", true).apply()
    }
    fun tryIt(f: LabFeature, guide: Boolean = true) {
        dismissCatalog()
        lastTried = f
        enableOnly(enabled + f)
        request = LabRequest(f, ++serial)
        overlay = if (f == LabFeature.CAMP_CLOCK) f else null
        showGuide = guide
    }
    fun closePreview() {
        request = null
        overlay = null
        showGuide = false
    }
    fun enableOnly(next: Set<LabFeature>) {
        enabled = next.toSet()
        prefs.edit().putStringSet("enabled", next.map { it.name }.toSet()).apply()
    }
    fun toggle(f: LabFeature) = enableOnly(if (f in enabled) enabled - f else enabled + f)
    fun vote(f: LabFeature, v: Verdict?) {
        kept = if (v == Verdict.KEEP) kept + f else kept - f
        dropped = if (v == Verdict.DROP) dropped + f else dropped - f
        if (v != null) enabled = if (v == Verdict.KEEP) enabled + f else enabled - f
        prefs.edit().putStringSet("keep", kept.map { it.name }.toSet())
            .putStringSet("drop", dropped.map { it.name }.toSet())
            .putStringSet("enabled", enabled.map { it.name }.toSet()).apply()
    }
    fun summary(): String = buildString {
        appendLine("ПОЛИМЕР Лаб · 01 · выбор интерфейса")
        fun group(title: String, group: Set<LabFeature>) {
            appendLine()
            appendLine("$title · ${group.size}")
            all.filter { it in group }.forEach { appendLine("${it.area.title} / ${it.title} [${it.name}]") }
        }
        group("Оставить", kept)
        group("Убрать", dropped)
        group("Пока без оценки", all.toSet() - kept - dropped)
        appendLine()
        appendLine("Включены при просмотре")
        appendLine(all.filter { it in enabled }.joinToString { it.name }.ifBlank { "Нет" })
    }
}
