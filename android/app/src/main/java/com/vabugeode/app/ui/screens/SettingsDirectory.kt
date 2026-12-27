package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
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
import com.vabugeode.app.ui.components.IconBadge
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.linkDisplay
import com.vabugeode.app.ui.theme.Palette

internal enum class SettingsPage(
    val title: String, val icon: ImageVector, val hint: String,
    val keywords: String = "", val source: Source? = null,
) {
    CONNECTION("Связь с прибором", Icons.Filled.Bluetooth, "Поиск и выбор устройства",
        "bluetooth блютуз блютус ble подключение сопряжение разрешения", Source.GADGET),
    FIRMWARE("Прошивка прибора", Icons.Filled.SystemUpdate, "Проверка обновлений",
        "версия ota установка обновить", Source.GADGET),
    WATCH("Фоновое наблюдение", Icons.Filled.Notifications, "Маячок и уведомления",
        "поиск сигнал xos инфиникс infinix батарея разрешения фон", Source.GADGET),
    WALK("Эмулятор V2", Icons.AutoMirrored.Filled.DirectionsWalk, "Скорость, привал и проверка сбоев",
        "сценарий движение ходьба время перезапуск sd", Source.EMULATOR),
    CLIMATE("Климатическая камера", Icons.Filled.Cloud, "Погода учебного похода",
        "эмулятор дождь снег температура ветер гроза", Source.EMULATOR),
    DEPARTURE("Перед выходом", Icons.Filled.FactCheck, "Заряд, SD и сигнал GPS",
        "проверка готовность старт подготовка карта памяти питание аккумулятор"),
    GPS("GPS и запись", Icons.Filled.GpsFixed, "Шаги, интервалы и аномалии GPS",
        "компас азимут длина шага шаг калибровка геолокация жпс гпс зоны диаметр радиус подмена области наблюдения трек"),
    MAPS("Офлайн-карты", Icons.Filled.Map, "Схема и спутниковые снимки",
        "карта спутник без интернета офлайн карты mbtiles pmtiles дороги тропы"),
    BACKUPS("Резервные копии", Icons.Filled.Save, "Сохранение и восстановление походов",
        "автокопии автокопия бэкап бекап backup архив импорт экспорт файл вернуть восстановить polymer"),
    LOOK("Оформление и отклик", Icons.Filled.Tune, "Стекло, спутник, звук и журнал",
        "вибрация тактильный эффекты нашивки глаза погода анимация обложки"),
    ABOUT("О приложении", Icons.Filled.Info, "ПОЛИМЕР · ${BuildConfig.VERSION_NAME}",
        "версия шрифты лицензии авторы"),
    GUIDE("Фоновый режим", Icons.AutoMirrored.Filled.Help, "");
}

private fun String.searchKey() = lowercase().replace('ё', 'е').replace('-', ' ')

internal fun matchingSettings(source: Source, query: String): List<SettingsPage> {
    val words = query.searchKey().split(Regex("\\s+")).filter { it.isNotBlank() }
    return SettingsPage.entries.filter { page ->
        page != SettingsPage.GUIDE && (page.source == null || page.source == source) &&
            words.all { it in "${page.title} ${page.hint} ${page.keywords}".searchKey() }
    }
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

@Composable
internal fun SettingsDirectory(
    vm: AppViewModel, source: Source, query: String, onQuery: (String) -> Unit,
    open: (SettingsPage) -> Unit,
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
    val pages = remember(source, query) { matchingSettings(source, query) }
    OutlinedTextField(
        value = query, onValueChange = { onQuery(it.take(80)) },
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        placeholder = { Text("Поиск настроек") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = if (query.isEmpty()) null else ({
            IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Close, "Очистить поиск настроек") }
        }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
    if (query.isBlank()) {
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
        } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Source.entries.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = source == option, enabled = canSwitch,
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = Palette.Geo.copy(alpha = 0.18f),
                        activeContentColor = Palette.Geo, inactiveContentColor = Palette.Text,
                    ),
                    onClick = { if (option != source) vm.link.setSource(option) },
                    shape = SegmentedButtonDefaults.itemShape(index, Source.entries.size),
                ) { Text(option.title) }
            }
        }
        if (source == Source.EMULATOR) {
            Text("Учебный поход без прибора. Достижения не начисляются.",
                style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
    }
    if (pages.isEmpty()) {
        Text("Нет подходящих настроек", color = Palette.Text)
        val other = if (source == Source.EMULATOR) Source.GADGET else Source.EMULATOR
        val suggestion = if (matchingSettings(other, query).isNotEmpty()) {
            "Очистите поиск и выберите режим «${other.title}»."
        } else {
            "Попробуйте «карты», «копии» или «звук»."
        }
        Text(suggestion, color = Palette.TextDim)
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
        SectionLabel(group, Modifier.semantics { heading() })
        Panel(fill = Palette.Surface, padding = PaddingValues(horizontal = 12.dp)) {
            items.forEachIndexed { index, page ->
                if (index != 0) HorizontalDivider(color = Palette.Outline)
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
                Row(
                    Modifier.fillMaxWidth().quietClick { focus.clearFocus(); open(page) }
                        .heightIn(min = 64.dp).padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconBadge(page.icon, if (page == SettingsPage.CONNECTION) connection.lamp ?: Palette.Geo else Palette.Geo)
                    Column(Modifier.weight(1f)) {
                        Text(page.title, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                        Text(hint, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.TextDim)
                }
            }
        }
    }
}
