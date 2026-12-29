package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.CompareArrows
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

internal enum class FieldTip(
    val title: String, val icon: ImageVector, val tint: Color, val terms: String, val path: String,
) {
    GLANCE("На ходу", Icons.Filled.Straighten, Palette.Good,
        "на ходу крупно крупные цифры метры метр километр километра счётчик остаток",
        "Во время записи нажмите на расстояние на главной. Крупные цифры покажут, сколько метров до следующего километра."),
    MELODY("Мелодия похода", Icons.Filled.MusicNote, Palette.Warn,
        "напев музыка мелодия мелодию послушать воспроизвести отпечаток отпечатка",
        "Откройте завершённый поход и нажмите на цветной отпечаток рядом с названием. Выберите «Послушать поход»."),
    DAYS("Год походов", Icons.Filled.CalendarMonth, Palette.Geo,
        "год календарь даты дни календаря выходов",
        "В «Походах» нажмите значок диаграммы и выберите «Дни». Нажмите на месяц, чтобы увидеть все походы по датам старта."),
    QR("QR-код места", Icons.Filled.QrCode, Palette.Good,
        "qr qrкод куар код координаты координатами сканировать показать отправить передать",
        "На карте откройте «Метки и цели». Нажмите ⋮ у точки с координатами и выберите «Показать QR-код». Код содержит точное место."),
    NAME("Название похода", Icons.Filled.AutoAwesome, Palette.Warn,
        "имя переименовать название названия подобрать придумать",
        "В завершённом походе нажмите ⋮, затем «Переименовать поход» и «Подобрать». Кнопка «Вернуть» восстановит ваш текст."),
    PAIR("Тогда и сейчас", Icons.AutoMirrored.Filled.CompareArrows, Palette.Geo,
        "сравнить сравнение сравнения разница тогда сейчас",
        "Раскройте «Тогда и сейчас» под моментами завершённого похода. Нажмите на название, чтобы выбрать другой, более ранний поход."),
    GPX("Путь в GPX", Icons.Filled.Route, Palette.Good,
        "gpx гпх экспортировать выгрузить поделиться файл скрыть адрес сохранить",
        "В завершённом походе нажмите ⋮ и «Сохранить GPX». Можно скрыть по 300 м у старта и финиша. Перед отправкой проверьте названия меток."),
    WIDGET("Виджет похода", Icons.Filled.Widgets, Palette.Geo,
        "виджет виджеты виджета рабочий стол экран снимок установить поставить добавить",
        "На рабочем столе телефона откройте виджеты и добавьте «Снимок похода». Под цифрами указано время последнего обновления."),
    RULER("Линейка карты", Icons.Filled.Straighten, Palette.Warn,
        "линейка линейку измерить отмерить замерить длину обхода обход расстояние карта карте карты",
        "Нажмите линейку на карте, затем точки пути. В архиве сначала разверните карту."),
    PAST("Метки из прошлых походов", Icons.Filled.History, Palette.Good,
        "метку метка метки перенести прошлые старые прошлых старого походов прошлого из скопировать копировать родник",
        "«Метки и цели» → «Новая метка» → «Из прошлых походов». Выберите точку и сохраните."),
    CLOCK("Момент на треке", Icons.Filled.AccessTime, Palette.Geo,
        "фото по снимку фотография фотографии снимок найти время времени момент перейти треке трека перемотка ко",
        "Нажмите время под картой похода. Введите цифры или нажмите «По фото», затем «Показать»."),
    FIND("Найти прибор", Icons.AutoMirrored.Filled.VolumeUp, Palette.Warn,
        "пищалка пищать прозвонить найти потерял прибор прибору",
        "Подключите прибор, откройте «Устройство» и нажмите динамик рядом с его названием. Сигнал прозвучит только после подтверждения."),
}

private val guideQueries = setOf("новое", "новинки", "что нового", "что попробовать", "подсказки")
// General search words still lead straight to the regular pages and map actions.
private val genericActions = setOf("перейти", "прибор", "прибору", "экран", "установить", "добавить", "поставить", "сохранить", "поиск")
private val genericWords = setOf("метка", "метки", "метку", "карта", "карте", "карты", "походов", "расстояние",
    "время", "времени", "найти", "треке", "трека", "из", "ко", "по")
private val fillers = setOf("", "как", "где", "мне", "в", "на", "и", "для", "с", "похода", "поход", "походы")
private val split = Regex("""[^\p{L}\p{N}]+""")

internal fun findFieldTips(text: String): List<FieldTip> {
    val key = text.lowercase().replace('ё', 'е').replace(split, " ").trim()
    if (key in guideQueries) return FieldTip.entries
    val terms = key.split(' ').filterNot { it in fillers }
    if (terms.singleOrNull() in genericActions || terms.all { it in genericWords }) return emptyList()
    if (terms.all { it.length < 3 && it != "qr" }) return emptyList()
    return FieldTip.entries.filter { tip ->
        val words = tip.terms.replace('ё', 'е').split(' ')
        terms.all { it in words }
    }
}

@Composable
internal fun FieldTips(items: List<FieldTip> = FieldTip.entries) {
    if (items.isEmpty()) return
    var open by rememberSaveable(items) { mutableStateOf(items.singleOrNull()?.name) }
    SectionLabel("Что попробовать", Modifier.semantics { heading() })
    Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp)) {
        items.forEachIndexed { index, tip ->
            val expanded = open == tip.name
            if (index > 0) HorizontalDivider(color = Palette.Outline)
            Row(
                Modifier.fillMaxWidth().quietClick(if (expanded) "Свернуть" else "Раскрыть") {
                    open = if (expanded) null else tip.name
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
