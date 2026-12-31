package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette

internal enum class TipSection(val title: String) {
    TRAIL("На маршруте"),
    PLACES("Метки"),
    ARCHIVE("После похода"),
    DEVICE("Прибор и телефон"),
}

internal enum class FieldTip(
    val section: TipSection, val title: String, val icon: ImageVector, val tint: Color,
    val path: String, val keywords: String = "", val phrases: List<String> = emptyList(),
) {
    RETURN(TipSection.TRAIL, "Обратно через цели", Icons.Filled.Flag, Palette.Good,
        "После последней цели откройте «Цели» → «К старту» → «Через цели». Участки показаны по прямой.",
        phrases = listOf("обратно к старту", "вернуться к старту", "обратный путь", "возврат через цели")),

    GLANCE(TipSection.TRAIL, "На ходу", Icons.Filled.Straighten, Palette.Good,
        "Во время записи нажмите на расстояние на главной. Крупные цифры покажут, сколько метров до следующего километра.",
        keywords = "на ходу крупно крупные цифры метры метр километр километра счётчик остаток"),

    RULER(TipSection.TRAIL, "Линейка карты", Icons.Filled.Straighten, Palette.Warn,
        "Нажмите линейку на карте, затем точки пути. В архиве сначала разверните карту.",
        keywords = "линейка линейку измерить отмерить замерить длину обхода обход расстояние карта карте карты"),

    QR(TipSection.TRAIL, "QR-код места", Icons.Filled.QrCode, Palette.Good,
        "На карте откройте «Метки и цели». Нажмите ⋮ у точки с координатами и выберите «Показать QR-код». Код содержит точное место.",
        keywords = "qr qrкод куар код координаты координатами сканировать показать отправить передать"),

    PHOTO(TipSection.PLACES, "Место съёмки", Icons.Filled.PhotoCamera, Palette.Warn,
        "«Метки и цели» → «Новая метка» → «Место съёмки». Выберите снимок с GPS и проверьте координаты.",
        phrases = listOf("метка по снимку", "метка по фото", "координаты из фото", "метка из фотографии")),

    LINK(TipSection.PLACES, "Метка из ссылки", Icons.Filled.Link, Palette.Geo,
        "«Новая метка» → «Ввести координаты». Вставьте ссылку с координатами точки в любое поле. Короткие ссылки не подойдут.",
        phrases = listOf("ссылка на место", "ссылка на точку", "вставить ссылку", "ссылка из карт")),

    TRACK_CLOCK(TipSection.PLACES, "Метка по времени", Icons.Filled.AccessTime, Palette.Geo,
        "Во время записи откройте «Новая метка» → «Из трека» → «Найти». Введите время или выберите снимок без GPS. Проверьте время найденной точки.",
        phrases = listOf("метка из трека", "найти точку по времени", "фото без gps")),

    PAST_SEARCH(TipSection.PLACES, "Старые метки рядом", Icons.Filled.NearMe, Palette.Good,
        "«Новая метка» → «Из прошлых походов». Нажмите лупу, введите название и выберите «Ближе». Для расстояний нужна позиция GPS.",
        phrases = listOf("ближайшие метки", "метки рядом", "ближайший родник", "ближе")),

    PAST(TipSection.PLACES, "Метки из прошлых походов", Icons.Filled.History, Palette.Good,
        "«Метки и цели» → «Новая метка» → «Из прошлых походов». Выберите точку и сохраните.",
        keywords = "метку метка метки перенести прошлые старые прошлых старого походов прошлого из скопировать копировать родник"),

    FIVE(TipSection.ARCHIVE, "Лучшие 5 км", Icons.AutoMirrored.Filled.DirectionsWalk, Palette.Good,
        "«Моменты похода» → «Все моменты» → «Лучшие 5 км». Время включает остановки. Нажмите отрезок со значком карты, чтобы увидеть его финиш.",
        phrases = listOf("лучшие пять километров", "лучшие 5 километров", "быстрые 5 км", "лучшая пятёрка")),

    TRAIL_DAYS(TipSection.ARCHIVE, "По дням", Icons.Filled.CalendarMonth, Palette.Geo,
        "В завершённом походе с ночёвкой раскройте «По дням» под метками. Нажмите день со значком карты, чтобы увидеть начало его трека.",
        phrases = listOf("дни похода по отдельности", "разбивка по дням", "поход с ночёвкой")),

    TRACKS(TipSection.ARCHIVE, "Сравнить треки", Icons.Filled.Route, Palette.Geo,
        "В завершённом походе раскройте «Тогда и сейчас». Выберите прежний поход и нажмите «Сравнить треки». Прежний путь показан пунктиром.",
        phrases = listOf("два трека", "сравнение треков", "сравнить маршруты", "наложить треки")),

    REPLAY(TipSection.ARCHIVE, "Метка после финиша", Icons.Filled.AddLocationAlt, Palette.Good,
        "В завершённом походе нажмите время под картой. Найдите момент по часам или фото и нажмите «Поставить метку».",
        phrases = listOf("добавить метку после похода", "забыл поставить метку", "метка задним числом")),

    MELODY(TipSection.ARCHIVE, "Мелодия похода", Icons.Filled.MusicNote, Palette.Warn,
        "Откройте завершённый поход и нажмите на цветной отпечаток рядом с названием. Выберите «Послушать поход».",
        keywords = "напев музыка мелодия мелодию послушать воспроизвести отпечаток отпечатка"),

    NAME(TipSection.ARCHIVE, "Название похода", Icons.Filled.AutoAwesome, Palette.Warn,
        "В завершённом походе нажмите ⋮, затем «Переименовать поход» и «Подобрать». Кнопка «Вернуть» восстановит ваш текст.",
        keywords = "имя переименовать название названия подобрать придумать"),

    PAIR(TipSection.ARCHIVE, "Тогда и сейчас", Icons.AutoMirrored.Filled.CompareArrows, Palette.Geo,
        "Раскройте «Тогда и сейчас» под моментами завершённого похода. Нажмите на название, чтобы выбрать другой, более ранний поход.",
        keywords = "сравнить сравнение сравнения разница тогда сейчас"),

    GPX(TipSection.ARCHIVE, "Путь в GPX", Icons.Filled.Route, Palette.Good,
        "В завершённом походе нажмите ⋮ и «Сохранить GPX». Можно скрыть по 300 м у старта и финиша. Перед отправкой проверьте названия меток.",
        keywords = "gpx гпх экспортировать выгрузить поделиться файл скрыть адрес сохранить"),

    CLOCK(TipSection.ARCHIVE, "Момент на треке", Icons.Filled.AccessTime, Palette.Geo,
        "Нажмите время под картой похода. Введите цифры или нажмите «По фото», затем «Показать».",
        keywords = "фото по снимку фотография фотографии снимок найти время времени момент перейти треке трека перемотка ко"),

    DAYS(TipSection.ARCHIVE, "Год походов", Icons.Filled.CalendarMonth, Palette.Geo,
        "В «Походах» нажмите значок диаграммы и выберите «Дни». Нажмите на месяц, чтобы увидеть все походы по датам старта.",
        keywords = "год календарь даты дни календаря выходов"),

    CHARGE(TipSection.DEVICE, "Прогноз заряда", Icons.Filled.BatteryStd, Palette.Good,
        "В настройках откройте «Перед выходом». Прогноз на 8, 24 и 48 часов рассчитан по текущему расходу.",
        phrases = listOf("заряд на сутки", "хватит ли заряда", "сколько останется заряда")),

    JOURNAL(TipSection.DEVICE, "Сравнить запуски", Icons.Filled.History, Palette.Geo,
        "«Устройство» → «Диагностика» → «Журнал» → «Прибор» → «Журнал с карты». Выберите два файла одного прибора, сначала старый.",
        phrases = listOf("журнал с карты", "счётчики запусков", "сравнить перезагрузки", "причины перезагрузки", "all.bin")),

    WIDGET(TipSection.DEVICE, "Виджет похода", Icons.Filled.Widgets, Palette.Geo,
        "На рабочем столе телефона откройте виджеты и добавьте «Снимок похода». Под цифрами указано время последнего обновления.",
        keywords = "виджет виджеты виджета рабочий стол экран снимок установить поставить добавить"),

    FIND(TipSection.DEVICE, "Найти прибор", Icons.AutoMirrored.Filled.VolumeUp, Palette.Warn,
        "Подключите прибор, откройте «Устройство» и нажмите динамик рядом с его названием. Сигнал прозвучит только после подтверждения.",
        keywords = "пищалка пищать прозвонить найти потерял прибор прибору"),
}

private val guideQueries = setOf("новое", "новинки", "что нового", "что попробовать", "подсказки")
// General search words still lead straight to the regular pages and map actions.
private val genericActions = setOf("перейти", "прибор", "прибору", "экран", "установить", "добавить", "поставить", "сохранить", "поиск")
private val genericWords = setOf("метка", "метки", "метку", "карта", "карте", "карты", "походов", "расстояние",
    "время", "времени", "найти", "треке", "трека", "из", "ко", "по")
private val fillers = setOf("", "как", "где", "мне", "в", "на", "и", "для", "с", "похода", "поход", "походы")
private val split = Regex("""[^\p{L}\p{N}]+""")

private fun String.guideKey() = lowercase().replace('ё', 'е').replace(split, " ").trim()
private fun String.guideTerms() = split(' ').filterNot { it in fillers }

// Full phrases avoid adding guides to general settings queries such as “карта”.
private val guidePhrases = FieldTip.entries.associateWith { tip ->
    (tip.phrases + tip.title).map { it.guideKey().guideTerms() }
}

internal fun findFieldTips(text: String): List<FieldTip> {
    val key = text.guideKey()
    if (key in guideQueries) return FieldTip.entries
    val terms = key.guideTerms()
    if (terms.isEmpty()) return emptyList()
    val exact = FieldTip.entries.filter { terms in guidePhrases.getValue(it) }
    if (exact.isNotEmpty()) return exact
    if (terms.singleOrNull() in genericActions || terms.all { it in genericWords }) return emptyList()
    if (terms.all { it.length < 3 && it != "qr" }) return emptyList()
    return FieldTip.entries.filter { tip ->
        tip.keywords.isNotEmpty() && tip.keywords.guideKey().split(' ').containsAll(terms)
    }
}

@Composable
internal fun FieldTips(items: List<FieldTip> = FieldTip.entries) {
    if (items.isEmpty()) return
    var open by rememberSaveable(items) { mutableStateOf(items.singleOrNull()?.name) }
    val grouped = items.size == FieldTip.entries.size
    if (grouped) {
        Text("Что попробовать", Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium, color = Palette.Text)
    } else {
        SectionLabel("Что попробовать", Modifier.semantics { heading() })
    }
    items.groupBy { if (grouped) it.section else null }.forEach { (section, rows) ->
        TipRows(section, rows, open) { open = it }
    }
}

@Composable
private fun TipRows(section: TipSection?, items: List<FieldTip>, open: String?, onOpen: (String?) -> Unit) {
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp)) {
        if (section != null) {
            SectionLabel(section.title, Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() })
        }
        items.forEachIndexed { index, tip ->
            val expanded = open == tip.name
            if (index > 0) HorizontalDivider(color = Palette.Outline)
            Row(
                Modifier.fillMaxWidth().quietClick(if (expanded) "Свернуть" else "Раскрыть") {
                    onOpen(if (expanded) null else tip.name)
                }.heightIn(min = 52.dp).padding(vertical = 6.dp)
                    .semantics { stateDescription = if (expanded) "Раскрыто" else "Свёрнуто" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(tip.icon, null, tint = tip.tint, modifier = Modifier.size(20.dp))
                Text(tip.title, Modifier.weight(1f), color = if (expanded) Palette.Geo else Palette.Text,
                    style = MaterialTheme.typography.titleMedium)
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    null, Modifier.size(18.dp), tint = Palette.TextDim)
            }
            if (expanded) Text(tip.path, Modifier.padding(bottom = 14.dp), color = Palette.Text,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}
