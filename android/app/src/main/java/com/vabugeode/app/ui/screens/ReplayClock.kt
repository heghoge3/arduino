package com.vabugeode.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vabugeode.app.data.ClockProblem
import com.vabugeode.app.data.GOAL_NAME_LIMIT
import com.vabugeode.app.data.replayFix
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.data.replayTimes
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.quietClick
import com.vabugeode.app.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun ReplayClockButton(label: String, width: Dp?, open: () -> Unit) {
    Row(Modifier.heightIn(min = 48.dp).testTag("replay-time")
        .quietClick("Перейти ко времени", open)
        .padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.AccessTime, null, Modifier.size(16.dp), tint = Palette.Geo)
        Text(label, if (width == null) Modifier else Modifier.width(width),
            style = MaterialTheme.typography.labelMedium, color = Palette.Geo, textAlign = TextAlign.End)
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("ru"))
private val editClock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

internal class ReplayPins(
    val track: List<TrackPoint>,
    val saved: List<Mark>,
    val save: (TrackPoint, String) -> Boolean,
)

@Composable
internal fun ReplayClockSheet(
    start: Long, end: Long, selected: Long, zone: ZoneId, close: () -> Unit,
    pins: ReplayPins? = null, available: ((Long) -> Boolean)? = null, jump: (Long) -> Unit,
) {
    val first = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    val last = Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
    val cursor = Instant.ofEpochMilli(selected).atZone(zone)
    var day by rememberSaveable(start, zone.id) { mutableLongStateOf(cursor.toLocalDate().toEpochDay()) }
    val chosen = LocalDate.ofEpochDay(day)
    fun timeField(text: String) = TextFieldValue(text, selection = TextRange(text.length))
    var input by rememberSaveable(start, zone.id, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(timeField(cursor.format(editClock)))
    }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var replace by rememberSaveable(start, zone.id) { mutableStateOf(true) }
    // A real tap first moves the caret. Select the preset after that, only on initial focus.
    LaunchedEffect(focused, replace) {
        if (focused && replace) {
            input = input.copy(selection = TextRange(0, input.text.length))
            replace = false
        }
    }
    var fromPhoto by rememberSaveable(start, zone.id) { mutableStateOf(false) }
    var exact by rememberSaveable(start, zone.id) { mutableStateOf<Long?>(null) }
    var error by rememberSaveable(start, zone.id) { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    fun manual() {
        error = null
        fromPhoto = false
        exact = null
    }
    val time = input.text
    val result = remember(chosen, time, start, end, zone, exact) {
        val options = replayTimes(chosen, time, start, end, zone)
        val captured = exact
        if (captured == null) options
        else {
            // A camera offset distinguishes the two occurrences of a repeated hour.
            val matching = options.choices.filter { it in captured until captured + 1000 }
            if (matching.isEmpty()) options.copy(choices = emptyList(), problem = ClockProblem.OUTSIDE)
            else options.copy(choices = matching)
        }
    }
    val dayStart = maxOf(start, chosen.atStartOfDay(zone).toInstant().toEpochMilli())
    val dayEnd = minOf(end, chosen.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1)
    val chosenTime = result.choices.singleOrNull()?.takeIf { !reading && error == null }
    val fix = chosenTime?.let { pins?.track?.replayFix(it, start, end) }
    val duplicate = fix != null && pins?.saved?.any { it.tsUtcMs == fix.tsUtcMs } == true
    var adding by rememberSaveable(start, chosenTime, fix, duplicate) { mutableStateOf(false) }
    HikeConfirmationSheet(onDismiss = close) {
        if (adding && pins != null && fix != null && !duplicate) {
            ReplayPinEditor(fix, zone, back = { adding = false }) { name ->
                pins.save(fix, name).also { if (it) jump(fix.tsUtcMs) }
            }
            return@HikeConfirmationSheet
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Момент на треке", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleLarge, color = Palette.Text)
            PhotoMomentButton(busy = reading, reading = { reading = it }, zone = zone) { moment, problem ->
                manual()
                when {
                    moment == null -> error = problem
                    moment.date !in first..last -> error = "Снимок вне похода"
                    else -> {
                        day = moment.date.toEpochDay()
                        focusManager.clearFocus()
                        input = timeField(moment.time)
                        replace = true
                        exact = moment.instant
                        fromPhoto = true
                    }
                }
            }
        }
        if (first != last) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = !reading && chosen > first, onClick = { manual(); day-- }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий день")
                }
                Text(chosen.format(dateFormat), Modifier.weight(1f), textAlign = TextAlign.Center,
                    color = Palette.Geo, style = MaterialTheme.typography.titleSmall)
                IconButton(enabled = !reading && chosen < last, onClick = { manual(); day++ }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий день")
                }
            }
        }
        OutlinedTextField(
            input, onValueChange = {
                if (it.text != input.text) {
                    replace = false
                    manual()
                }
                input = if (it.text.length <= 24) it else TextFieldValue(it.text.take(24))
            }, enabled = !reading,
            label = { Text("Время") }, placeholder = { Text("ЧЧ:ММ") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            visualTransformation = ClockDigits,
            singleLine = true, modifier = Modifier.fillMaxWidth().testTag("replay-clock-input")
                .onFocusChanged { focused = it.isFocused },
            textStyle = MaterialTheme.typography.titleLarge, isError = result.problem != null && input.text.length >= 4,
        )
        val range = if (dayStart > dayEnd) "Такого дня нет в этом часовом поясе"
            else "${Fmt.time(dayStart, zone)} – ${Fmt.time(dayEnd, zone)}"
        fun supported(time: Long) = available?.invoke(time) != false
        val missing = result.choices.isNotEmpty() && result.choices.none(::supported)
        val help = error ?: if (missing) "Рядом нет надёжной точки GPS" else when (result.problem) {
            ClockProblem.INPUT -> "Например, 0815 или 08:15:30"
            ClockProblem.SKIPPED -> "При переводе часов это время пропущено"
            ClockProblem.OUTSIDE -> "Вне похода · $range"
            null -> when {
                result.choices.size == 2 -> "В этот день часы перевели назад"
                fromPhoto && exact == null -> "Часовой пояс телефона"
                fromPhoto -> "Учтён часовой пояс снимка"
                else -> range
            }
        }
        Text(help, color = if (result.problem == null && error == null && !missing) Palette.TextDim else Palette.Warn,
            style = MaterialTheme.typography.labelLarge)
        if (result.choices.size <= 1) {
            CompactHikeButton(if (available == null) "Показать" else "Найти точку", Icons.Filled.Map,
                Palette.Good, !reading && error == null && !missing && result.choices.isNotEmpty(),
                true, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { result.choices.singleOrNull()?.let(jump) }
            if (pins != null && chosenTime != null) {
                when {
                    fix == null -> Text("Рядом нет надёжной точки GPS", color = Palette.TextDim,
                        style = MaterialTheme.typography.labelMedium)
                    duplicate -> Text("Здесь уже есть метка", color = Palette.Good,
                        style = MaterialTheme.typography.labelMedium)
                    else -> CompactHikeButton("Поставить метку", Icons.Filled.AddLocationAlt, Palette.Geo,
                        true, true, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        focusManager.clearFocus()
                        adding = true
                    }
                }
            }
        } else for (match in result.choices) {
            val offset = Instant.ofEpochMilli(match).atZone(zone).offset.id
            CompactHikeButton("${Fmt.time(match, zone)} · UTC${if (offset == "Z") "" else offset}",
                Icons.Filled.AccessTime, Palette.Good, !reading && error == null && supported(match),
                true, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                jump(match)
            }
        }
    }
}

@Composable
private fun ReplayPinEditor(fix: TrackPoint, zone: ZoneId, back: () -> Unit, save: (String) -> Boolean) {
    var name by rememberSaveable(fix.tsUtcMs) { mutableStateOf("") }
    var failed by remember(fix) { mutableStateOf(false) }
    val time = Instant.ofEpochMilli(fix.tsUtcMs).atZone(zone)
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Вернуться ко времени", tint = Palette.Geo)
        }
        Text("Метка", style = MaterialTheme.typography.titleLarge)
    }
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("GPS · ${time.format(editClock)}", color = Palette.Geo, style = MaterialTheme.typography.labelLarge)
        Text(time.format(dateFormat), color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
    }
    OutlinedTextField(name, onValueChange = { name = it.take(GOAL_NAME_LIMIT).dropLastWhile(Char::isHighSurrogate) },
        label = { Text("Название") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("replay-pin-name"))
    if (failed) Text("Метка не сохранена. Проверьте список меток.", color = Palette.Warn)
    CompactHikeButton("Сохранить", Icons.Filled.Check, Palette.Good,
        true, true, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { failed = !save(name) }
}

// Preserve the original text for paste, selection and editing. The number pad needs no colon key.
internal object ClockDigits : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (text.length !in 3..6 || text.any { it !in '0'..'9' })
            return TransformedText(text, OffsetMapping.Identity)
        val hours = if (text.length % 2 == 0) 2 else 1
        val cuts = if (text.length > 4) listOf(hours, hours + 2) else listOf(hours)
        val formatted = buildString {
            text.forEachIndexed { index, c ->
                if (index in cuts) append(':')
                append(c)
            }
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + cuts.count { it <= offset }
            override fun transformedToOriginal(offset: Int) = offset - cuts.indices.count { cuts[it] + it < offset }
        }
        return TransformedText(AnnotatedString(formatted), mapping)
    }
}
