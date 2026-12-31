package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import com.vabugeode.app.backup.HikeBackups
import com.vabugeode.app.data.OfflineMap
import com.vabugeode.app.ui.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.BuildConfig
import com.vabugeode.app.data.Source
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.linkDisplay
import com.vabugeode.app.ui.theme.Palette

internal enum class SettingsPage(
    val title: String, val icon: ImageVector, val hint: String,
    val keywords: String = "", val source: Source? = null,
) {
    CONNECTION("Связь с прибором", Icons.Filled.Bluetooth, "Поиск и выбор устройства",
        "bluetooth блютуз блютус ble подключение подключить сопряжение разрешения устройство поиск прибора", Source.GADGET),
    FIRMWARE("Прошивка прибора", Icons.Filled.SystemUpdate, "Проверка обновлений",
        "версия ota установка обновить обновление прошивки прошивку", Source.GADGET),
    WATCH("Фоновое наблюдение", Icons.Filled.Notifications, "Маячок и уведомления",
        "поиск сигнал xos инфиникс infinix батарея разрешения фон", Source.GADGET),
    WALK("Эмулятор V2", Icons.AutoMirrored.Filled.DirectionsWalk, "Скорость, привал и проверка сбоев",
        "сценарий движение ходьба время перезапуск sd", Source.EMULATOR),
    CLIMATE("Климатическая камера", Icons.Filled.Cloud, "Погода учебного похода",
        "эмулятор дождь снег температура ветер гроза", Source.EMULATOR),
    DEPARTURE("Перед выходом", Icons.AutoMirrored.Filled.FactCheck, "Заряд, SD и сигнал GPS",
        "проверка готовность старт подготовка карта памяти питание аккумулятор сколько заряда перед походом прогноз заряда расход батареи на сколько хватит"),
    GPS("GPS и запись", Icons.Filled.GpsFixed, "Шаги, интервалы и аномалии GPS",
        "компас азимут длина длину шага шаг калибровка геолокация жпс гпс интервал частота секунды в движении на стоянке зоны диаметр радиус подмена области наблюдения трек"),
    MAPS("Офлайн-карты", Icons.Filled.Map, "Схема и спутниковые снимки",
        "карта карту выбрать файл загрузить спутник без интернета сети офлайн карты mbtiles pmtiles дороги тропы"),
    BACKUPS("Резервные копии", Icons.Filled.Save, "Сохранение и восстановление походов",
        "автокопии автокопия резервная копия резервную копию сохранить поход бэкап бекап backup архив импорт экспорт файл вернуть восстановить polymer"),
    LOOK("Оформление и отклик", Icons.Filled.Tune, "Стекло, спутник, звук и журнал",
        "вибрация вибро отклик отключить звук сигналы тактильный эффекты нашивки глаза погода анимация обложки"),
    ABOUT("О приложении", Icons.Filled.Info, "ПОЛИМЕР · ${BuildConfig.VERSION_NAME}",
        "версия шрифты лицензии авторы"),
    GUIDE("Фоновый режим", Icons.AutoMirrored.Filled.Help, "");
}

private val separators = Regex("""[^\p{L}\p{N}]+""")
private fun String.searchKey() = lowercase().replace('ё', 'е').replace(separators, " ").trim()
private val filler = setOf("как", "где", "мне", "найти", "настроить", "изменить", "на", "в", "для", "с", "и")
private fun SettingsPage.index() = "$title $hint $keywords".searchKey()
private fun SettingsPage.visible(source: Source) = this != SettingsPage.GUIDE && (this.source == null || this.source == source)

internal fun matchingSettings(source: Source, query: String): List<SettingsPage> {
    val key = query.searchKey()
    if (key.isEmpty() && query.isNotBlank()) return emptyList()
    val words = key.split(' ')
    val meaningful = words.filterNot { it in filler }.ifEmpty { words }
    return SettingsPage.entries.filter { page ->
        val index = page.index()
        page.visible(source) && meaningful.all { it in index }
    }
}

// A physical keyboard can still be in the other layout. Offer only known
// vocabulary in the current source, never an arbitrary decoded suggestion.
internal fun layoutSuggestion(source: Source, query: String): String? {
    val text = query.trim().lowercase()
    if (text.length !in 3..42) return null
    val latin = "qwertyuiop[]asdfghjkl;'zxcvbnm,."
    val russian = "йцукенгшщзхъфывапролджэячсмитьбю"
    val (from, to) = if (text.any { it in 'а'..'я' }) russian to latin else latin to russian
    val converted = buildString {
        for (letter in text) {
            if (letter == ' ') append(letter)
            else append(to.getOrNull(from.indexOf(letter)) ?: return null)
        }
    }.searchKey()
    val words = converted.split(' ')
    if (words.none { it.length >= 3 && it !in filler }) return null
    if (words.any { mapWord(it) != null } && words.all { it in filler || mapWord(it) != null }) return converted
    return converted.takeIf {
        matchingSettings(source, it).any { page ->
            val tokens = page.index().split(' ')
            words.all { word -> word in filler || word in tokens }
        }
    }
}

// Only suggest a single explicit correction. Never open a guessed page on the keyboard action.
internal fun settingsCorrection(source: Source, query: String): String? {
    layoutSuggestion(source, query)?.let { return it }
    val word = query.searchKey()
    if (word.length !in 5..32 || ' ' in word) return null
    fun oneEdit(candidate: String): Boolean {
        if (candidate.length < 5 || kotlin.math.abs(candidate.length - word.length) > 1) return false
        val i = candidate.commonPrefixWith(word).length
        if (word.length != candidate.length) {
            val (short, long) = if (candidate.length < word.length) candidate to word else word to candidate
            return short.substring(i) == long.substring(i + 1)
        }
        if (i == word.length) return false
        return candidate.substring(i + 1) == word.substring(i + 1) ||
            i + 1 < word.length && candidate[i] == word[i + 1] && candidate[i + 1] == word[i] &&
            candidate.substring(i + 2) == word.substring(i + 2)
    }
    return SettingsPage.entries.filter { it.visible(source) }.flatMap { it.index().split(' ') }
        .distinct().filter(::oneEdit).singleOrNull()
}

internal fun offlineSummary(scheme: OfflineMap.State?, satellite: OfflineMap.State?): String = when {
    scheme is OfflineMap.State.Copying || satellite is OfflineMap.State.Copying -> "Копирование карты…"
    scheme == null || satellite == null -> "Проверяем файлы…"
    scheme is OfflineMap.State.Ready && satellite is OfflineMap.State.Ready -> "На телефоне · схема и спутник"
    scheme is OfflineMap.State.Ready -> "На телефоне · схема"
    satellite is OfflineMap.State.Ready -> "На телефоне · спутник"
    else -> "Нет загруженных карт"
}

internal fun backupSummary(enabled: Boolean, busy: Boolean, latest: Long?): String {
    if (busy) return "Идёт работа с копиями…"
    val state = if (enabled) "Автокопии вкл." else "Автокопии выкл."
    return if (latest != null) "$state · ${Fmt.dayMonth(latest)}" else "$state · копий пока нет"
}

internal data class PhoneFiles(val maps: String, val copies: String)

@Composable
internal fun rememberPhoneFiles(): PhoneFiles {
    val context = LocalContext.current
    val scheme by OfflineMap.state(OfflineMap.Kind.SCHEME).collectAsStateWithLifecycle()
    val satellite by OfflineMap.state(OfflineMap.Kind.SATELLITE).collectAsStateWithLifecycle()
    val copies by HikeBackups.copies.collectAsStateWithLifecycle()
    val copying by HikeBackups.busy.collectAsStateWithLifecycle()
    val autoBackup = remember(context) { HikeBackups.enabled(context) }
    LaunchedEffect(context) {
        HikeBackups.refresh(context)
        withContext(Dispatchers.IO) { OfflineMap.refresh(context) }
    }
    return PhoneFiles(
        offlineSummary(scheme, satellite),
        backupSummary(autoBackup, copying, copies.firstOrNull()?.nameWithoutExtension?.toLongOrNull()),
    )
}

internal enum class MapTool(val title: String, val symbol: ImageVector, val hint: String) {
    MARKS("Метки", Icons.Filled.Place, "Найти или поставить метку"),
    GOALS("Цели маршрута", Icons.Filled.Flag, "Добавить точку или сверить путь"),
}

private fun mapWord(token: String): MapTool? = when (token) {
    "метка", "метку", "метки", "меток", "меткам", "меткой", "метке", "метками" -> MapTool.MARKS
    "цель", "цели", "целью", "целей", "целям", "точку", "точка", "точки", "точек", "точке",
    "маршрут", "маршрута", "маршруту", "маршруте" -> MapTool.GOALS
    else -> null
}

internal fun requestedMapTools(query: String): List<MapTool> {
    val words = query.searchKey().split(' ')
    if ("доступа" in words) return emptyList()
    return words.mapNotNull(::mapWord).distinct()
}

@Composable
internal fun SettingsDirectory(
    vm: AppViewModel, source: Source, query: String, onQuery: (String) -> Unit,
    open: (SettingsPage) -> Unit,
    onMapTool: ((MapTool) -> Unit)?,
) {
    val focus = LocalFocusManager.current
    val files = rememberPhoneFiles()
    val departure = rememberDeparture(vm)
    val areas by vm.repo.blacklist.collectAsStateWithLifecycle()
    val stride by vm.pdrSettings.collectAsStateWithLifecycle()
    val ota by vm.repo.ota.state.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val transfer by vm.repo.transfer.collectAsStateWithLifecycle()
    val archive by vm.repo.archiveProgress.collectAsStateWithLifecycle()
    val watch by vm.watchState.collectAsStateWithLifecycle()
    val device by vm.link.selectedId.collectAsStateWithLifecycle()
    val connection = linkDisplay(link, fresh, transfer != null || archive.active)
    val tips = remember(query) { findFieldTips(query) }
    val pages = remember(source, query) {
        if (tips == FieldTip.entries) emptyList() else matchingSettings(source, query)
    }
    val tools = remember(query) { requestedMapTools(query) }
    OutlinedTextField(
        value = query, onValueChange = { onQuery(it.take(80)) },
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(7.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = Palette.Surface,
            unfocusedBorderColor = Palette.Outline,
            focusedBorderColor = Palette.Geo,
        ),
        placeholder = { Text("Поиск настроек") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = if (query.isEmpty()) null else ({
            IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Close, "Очистить поиск настроек") }
        }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            focus.clearFocus()
            if (query.isNotBlank() && tools.isEmpty() && tips.isEmpty()) pages.singleOrNull()?.let(open)
        }),
    )
    if (query.isBlank() && !BuildConfig.INTERFACE_LAB) {
        val canSwitch = !ota.busy && !ota.awaitingBoot
        if (LocalDensity.current.fontScale > 1.3f) {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                Source.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().selectable(source == option, enabled = canSwitch,
                            role = Role.RadioButton, onClick = { if (option != source) vm.link.setSource(option) })
                            .heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = source == option, enabled = canSwitch, onClick = null)
                        Text(option.title, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        } else Row(
            Modifier.fillMaxWidth().selectableGroup().clip(RoundedCornerShape(7.dp)).readingPanelSurface(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Source.entries.forEach { option ->
                val selected = source == option
                val tint = if (selected && canSwitch) Palette.Geo else Palette.TextDim
                ConsoleKey(Palette.Geo, { if (!selected) vm.link.setSource(option) },
                    Modifier.weight(1f), selected = selected, enabled = canSwitch) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Icon(if (option == Source.EMULATOR) Icons.AutoMirrored.Filled.DirectionsWalk else Icons.Filled.Memory,
                            null, Modifier.size(18.dp), tint = tint)
                        Text(option.title, style = MaterialTheme.typography.labelLarge, color = tint)
                    }
                }
            }
        }
        if (source == Source.EMULATOR) {
            Text("Учебный поход без прибора. Достижения не начисляются.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
    }
    if (tips.isNotEmpty()) {
        FieldTips(tips)
    }
    if (tools.isNotEmpty()) {
        val plan by vm.hikeGoals.plan.collectAsStateWithLifecycle()
        val start by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
        val enabled = onMapTool != null && start != null && plan.key?.device == vm.repo.currentTransport.key &&
            plan.key?.hike == start?.div(1000)
        SectionLabel("На карте")
        Column(Modifier.fillMaxWidth().readingPanelSurface()) {
            tools.forEachIndexed { index, tool ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 44.dp), color = Palette.Outline)
                val action = if (!enabled) Modifier else Modifier.quietClick {
                    focus.clearFocus()
                    onMapTool?.invoke(tool)
                }
                Row(Modifier.fillMaxWidth().then(action).heightIn(min = 60.dp).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(tool.symbol, null, Modifier.size(20.dp), tint = Palette.Geo)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tool.title, color = Palette.Text, style = MaterialTheme.typography.titleMedium)
                        if (enabled) Text(tool.hint, color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
                    }
                    if (enabled) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.TextDim)
                }
            }
            if (!enabled) Text("Доступно на карте во время похода.", Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                color = Palette.TextDim, style = MaterialTheme.typography.labelMedium)
        }
    }
    if (pages.isEmpty() && tools.isEmpty() && tips.isEmpty()) {
        Text("Нет подходящих настроек", color = Palette.Text)
        val other = if (source == Source.EMULATOR) Source.GADGET else Source.EMULATOR
        val otherMode = !BuildConfig.INTERFACE_LAB && matchingSettings(other, query).isNotEmpty()
        val correction = remember(source, query, otherMode) {
            if (otherMode) null else settingsCorrection(source, query)
        }
        if (correction != null) {
            Row(Modifier.fillMaxWidth().readingPanelSurface().quietClick {
                focus.clearFocus()
                onQuery(correction)
            }.heightIn(min = 52.dp).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Искать «$correction»", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Palette.Geo)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.TextDim)
            }
        }
        val suggestion = if (otherMode) {
            "Очистите поиск и выберите режим «${other.title}»."
        } else {
            "Попробуйте «карты», «копии» или «звук»."
        }
        if (correction == null) Text(suggestion, color = Palette.TextDim)
        TextButton(onClick = { onQuery(""); focus.clearFocus() }) { Text("Все настройки") }
    }
    pages.groupBy { page ->
        when (page) {
            SettingsPage.CONNECTION, SettingsPage.FIRMWARE, SettingsPage.WATCH -> "Прибор"
            SettingsPage.WALK, SettingsPage.CLIMATE -> "Учебный поход"
            SettingsPage.DEPARTURE, SettingsPage.GPS, SettingsPage.MAPS -> "Маршрут"
            else -> "Приложение"
        }
    }.forEach { (group, items) ->
        SectionLabel(group, Modifier.padding(top = 3.dp).semantics { heading() })
        Column(Modifier.fillMaxWidth().readingPanelSurface().padding(horizontal = 12.dp)) {
            items.forEachIndexed { index, page ->
                if (index != 0) HorizontalDivider(Modifier.padding(start = 32.dp), color = Palette.Outline)
                val hint = when (page) {
                    SettingsPage.CONNECTION -> if (device == null) page.hint else connection.title
                    SettingsPage.WATCH -> when {
                        !watch.enabled || device == null -> "Выключено"
                        watch.problem != null -> "Приостановлено"
                        watch.runningId == device -> "Включено"
                        else -> "Запуск…"
                    }
                    SettingsPage.FIRMWARE -> when {
                        ota.busy -> "Обновление · ${ota.progress}%"
                        ota.awaitingBoot -> "Ожидаем перезапуск"
                        ota.canUpdate -> "Доступно обновление"
                        else -> ota.caps?.let { "Версия ${it.version}" } ?: page.hint
                    }
                    SettingsPage.GPS -> if (source == Source.EMULATOR) "Областей наблюдения · ${areas.size}"
                        else "Шаг ${stride.strideCm} см · зон GPS ${areas.size}"
                    SettingsPage.DEPARTURE -> departure?.summary ?: page.hint
                    SettingsPage.MAPS -> files.maps
                    SettingsPage.BACKUPS -> files.copies
                    else -> page.hint
                }
                val accent = when (page) {
                    SettingsPage.CONNECTION -> connection.lamp
                    SettingsPage.WATCH -> if (watch.enabled && device != null && watch.problem != null) Palette.Warn else null
                    SettingsPage.FIRMWARE -> if (ota.canUpdate || ota.busy) Palette.Geo else null
                    SettingsPage.DEPARTURE -> departure?.issues?.maxByOrNull { it.critical }?.color
                    else -> null
                }
                Row(
                    Modifier.fillMaxWidth().quietClick { focus.clearFocus(); open(page) }
                        .heightIn(min = 55.dp).padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(page.icon, null, Modifier.size(20.dp), tint = accent ?: Palette.Geo)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(page.title, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                        Text(hint, style = MaterialTheme.typography.labelMedium, color = accent ?: Palette.TextDim)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Palette.TextDim)
                }
            }
        }
    }
}
