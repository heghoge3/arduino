package com.vabugeode.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.GadgetIssue
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.launch

@Composable
internal fun HikeControls(
    repo: ProtocolDeviceRepository,
    compactOnHome: Boolean = false,
    issues: List<GadgetIssue> = emptyList(),
    onOpenGadget: (() -> Unit)? = null,
    allowStart: Boolean = true,
    atRest: Boolean = false,
) {
    val state = repo.lifecycle.collectAsStateWithLifecycle().value
    val confirmed by repo.lifecycleFresh.collectAsStateWithLifecycle()
    val fresh by repo.statusFresh.collectAsStateWithLifecycle()
    val link by repo.link.collectAsStateWithLifecycle()
    val busy by repo.hikeBusy.collectAsStateWithLifecycle()
    val pending by repo.lifecyclePending.collectAsStateWithLifecycle()
    val stats by repo.stats.collectAsStateWithLifecycle()
    val firmwareConfirmed by repo.firmwareConfirmed.collectAsStateWithLifecycle()
    val status by repo.status.collectAsStateWithLifecycle()
    val startMs by repo.hikeStartMs.collectAsStateWithLifecycle()
    val unsupported = link == LinkState.CONNECTED && firmwareConfirmed && !repo.supportsLifecycle()
    val device = repo.currentTransport.key
    val session = repo.targetSession
    var showFinish by remember(device, session, state?.hike, state?.revision) { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val enabled=confirmed && fresh && link==LinkState.CONNECTED && !busy && !pending && !stats.syncing
    val phase=state?.phase
    val fullPause = firmwareConfirmed && repo.supportsFullPause()
    val paused = fullPause && phase == HikeStateMsg.ACTIVE && status?.recording == false
    val legacyRecording = compactOnHome && phase == null && status?.recording == true
    val commandMessage = when {
        busy -> "Сохраняем. Ожидаем подтверждения устройства…"
        pending -> "Результат команды неизвестен. Проверьте состояние после подключения. Автоматического повтора не будет."
        else -> null
    }
    val finished = LocalFinished.current
    val finishScope = LocalFinishScope.current ?: scope
    fun sendAction(command: Int) {
        if (!enabled) return
        val expected = state
        showFinish = false
        val owner = if (command == HikeStateMsg.FINISH) finishScope else scope
        owner.launch {
            if (repo.changeHike(command, expected, session) && command == HikeStateMsg.FINISH && expected != null) {
                finished(device, expected.hike)
            }
        }
    }
    if (phase == null && !legacyRecording && !busy && !pending && !unsupported) return
    val idle = phase == HikeStateMsg.IDLE
    if (compactOnHome && (idle || phase == HikeStateMsg.ENDED) && confirmed && !busy && !pending && !unsupported) {
        val issue = issues.firstOrNull().takeIf { idle && fresh && link == LinkState.CONNECTED }
        CompactHikeHeader(
            title = when {
                !idle -> "Поход завершён"
                stats.syncing -> "Синхронизация"
                else -> "Ожидание"
            },
            subtitle = state?.endedAt?.takeIf { !idle && it > 0 }?.let { Fmt.dateTime(it * 1000) },
            lamp = issue?.color ?: Palette.Geo,
            issue = issue,
            onOpenGadget = onOpenGadget,
            starting = true,
            enabled = enabled,
            onAction = if (allowStart) ({ sendAction(HikeStateMsg.START) }) else null,
        )
    } else if (compactOnHome && (phase == HikeStateMsg.ACTIVE || legacyRecording)) {
        val online = fresh && link == LinkState.CONNECTED && (confirmed || legacyRecording)
        val issue = issues.firstOrNull().takeIf { online }
        // RECORD is acknowledged by the next status, unlike a lifecycle command.
        var request by rememberSaveable(repo.currentTransport.key, state?.hike) { mutableStateOf<Boolean?>(null) }
        var timedOut by remember { mutableStateOf(false) }
        val awaiting = request != null && request != status?.recording && online
        LaunchedEffect(request, awaiting) {
            if (awaiting) {
                kotlinx.coroutines.delay(ProtocolDeviceRepository.STATUS_FRESH_MS)
                timedOut = true
            }
            request = null
        }
        LaunchedEffect(status?.recording, online) { timedOut = false }
        val recordingUncertain = issues.any { it.recordingUncertain }
        val recording = online && status?.recording == true && !recordingUncertain
        Column {
            CompactHikeHeader(
                title = when {
                    link == LinkState.DISCONNECTED -> "Нет связи"
                    !online -> "Ждём показания"
                    recordingUncertain -> "Запись не подтверждена"
                    awaiting -> "Ждём ответ…"
                    paused -> "Запись на паузе"
                    recording && atRest -> "Стоянка · запись идёт"
                    recording -> "Идёт запись"
                    else -> "Запись не подтверждена"
                },
                issue = issue,
                lamp = issue?.color ?: when {
                    awaiting -> Palette.Warn
                    recording -> Palette.Good
                    online && paused -> Palette.Warn
                    else -> Palette.TextDim
                },
                lampLit = issue != null || recording || (online && paused),
                flickering = recording && !awaiting && issue == null,
                onOpenGadget = onOpenGadget,
                starting = false,
                enabled = enabled && !awaiting,
                paused = paused,
                onAction = if (legacyRecording) null else ({ if (request == null) showFinish = true }),
                onPause = if (fullPause && !legacyRecording) ({
                    if (enabled && request == null) {
                        timedOut = false
                        request = paused
                        repo.setRecording(paused)
                    }
                }) else null,
            )
            val note = when {
                commandMessage != null -> commandMessage
                timedOut -> "Прибор не подтвердил смену режима."
                online && unsupported -> "Для управления походом нужна прошивка 0.1.21 или новее."
                online && firmwareConfirmed && !fullPause && !legacyRecording -> "Полная пауза доступна с прошивкой 0.1.35."
                else -> null
            }
            if (note != null) Text(note, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
            if (pending && link == LinkState.CONNECTED && !busy) {
                TextButton(onClick = { repo.refreshInfo() }) { Text("Проверить результат") }
            }
        }
    } else Panel {
        Text(when (phase) {
            HikeStateMsg.IDLE -> "Поход не начат"
            HikeStateMsg.ACTIVE -> when {
                !confirmed || !fresh -> "Завершение не подтверждено"
                paused -> "Измерения на паузе"
                else -> "Поход идёт"
            }
            HikeStateMsg.RECOVERY -> "Незавершённый поход"
            HikeStateMsg.ENDED -> if (confirmed) "Поход завершён" else "Последний подтверждённый поход завершён"
            HikeStateMsg.ERROR -> "Не удалось прочитать состояние похода"
            else -> "Состояние похода"
        }, style=MaterialTheme.typography.titleMedium, color=Palette.Text)
        val detail = when {
            commandMessage != null -> commandMessage
            phase == HikeStateMsg.RECOVERY -> {
                val track by repo.track.collectAsStateWithLifecycle()
                val start = startMs
                val last = start?.takeIf { it > 0 }?.let { since ->
                    track.lastOrNull { it.tsUtcMs >= since }?.tsUtcMs
                }
                val distance = status?.distanceKm?.takeIf { it.isFinite() && it >= 0 }
                buildString {
                    if (last == null) append("Время последнего замера неизвестно")
                    else {
                        append("Последний замер · ${Fmt.dateTime(last)}\n")
                        append(Fmt.duration(last - start))
                    }
                    if (distance != null) append(" · ${Fmt.num(distance)} км")
                }
            }
            phase==HikeStateMsg.ERROR -> "Проверьте память устройства. Новый поход не создаётся поверх неизвестного состояния."
            unsupported -> "Для управления походом нужна прошивка 0.1.21 или новее."
            !confirmed -> if (link == LinkState.CONNECTED) "Проверяем состояние похода…" else "Состояние обновится при подключении."
            phase==HikeStateMsg.IDLE || phase==HikeStateMsg.ENDED -> null
            else -> "Ночью завершать поход не нужно: прибор сам переходит в режим привала."
        }
        if (detail != null) {
            Spacer(Modifier.height(6.dp))
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
        }
        state?.endedAt?.takeIf { it>0 && phase==HikeStateMsg.ENDED }?.let {
            Text("Завершён: ${Fmt.dateTime(it*1000)}", color=Palette.TextDim)
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (allowStart && (phase == HikeStateMsg.IDLE || phase == HikeStateMsg.ENDED))
                HikeActionButton("Начать поход", Icons.Filled.PlayArrow, Palette.Good, enabled,
                    Modifier.fillMaxWidth().padding(top = 10.dp)) { sendAction(HikeStateMsg.START) }
            if (phase==HikeStateMsg.RECOVERY)
                HikeActionButton("Продолжить поход", Icons.Filled.PlayArrow, Palette.Geo, enabled,
                    Modifier.fillMaxWidth().padding(top = 10.dp)) { sendAction(HikeStateMsg.RESUME) }
            if (phase == HikeStateMsg.ACTIVE || phase == HikeStateMsg.RECOVERY)
                HikeActionButton(
                    "Завершить поход", Icons.Filled.Stop, Palette.Bad, enabled,
                    Modifier.fillMaxWidth().padding(top = if (phase == HikeStateMsg.ACTIVE) 10.dp else 0.dp),
                ) { showFinish = true }
        }
        if (pending && link==LinkState.CONNECTED && !busy)
            TextButton(onClick={repo.refreshInfo()}) { Text("Проверить результат") }
    }
    if (showFinish) {
        FinishHikeSheet(
            distanceKm = status?.distanceKm?.takeIf { phase == HikeStateMsg.ACTIVE && fresh && it.isFinite() && it >= 0 },
            elapsedMs = status?.timeUtcMs?.let { now -> startMs?.takeIf { phase == HikeStateMsg.ACTIVE && fresh && it <= now }?.let { now - it } },
            enabled = enabled,
            onDismiss = { showFinish = false },
            onConfirm = { sendAction(HikeStateMsg.FINISH) },
        )
    }
}

@Composable
private fun CompactHikeHeader(
    title: String,
    subtitle: String? = null,
    issue: GadgetIssue? = null,
    lamp: Color,
    starting: Boolean,
    enabled: Boolean,
    onAction: (() -> Unit)?,
    lampLit: Boolean = true,
    flickering: Boolean = false,
    onOpenGadget: (() -> Unit)? = null,
    paused: Boolean = false,
    onPause: (() -> Unit)? = null,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 308.dp
        val available = maxWidth / LocalDensity.current.fontScale
        val showIssue = issue != null && onOpenGadget != null
        val stacked = available < 280.dp || (title.length > 16 && (available < 320.dp || onPause == null || showIssue)) ||
            (subtitle != null && narrow) || (showIssue && available < if (paused) 360.dp else 300.dp)
        val actionSize = if (stacked) Modifier.fillMaxWidth() else Modifier.widthIn(max = maxWidth * .54f)

        @Composable
        fun Status(modifier: Modifier) {
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val focused by interaction.collectIsFocusedAsState()
            val details = if (issue != null && onOpenGadget != null) {
                Modifier.heightIn(min = 48.dp).testTag("home-device-issue")
                    .semantics { stateDescription = issue.title }
                    .clickable(interaction, null, role = Role.Button,
                        onClickLabel = "Открыть предупреждения устройства", onClick = onOpenGadget)
            } else Modifier
            Row(modifier.then(details), horizontalArrangement = Arrangement.spacedBy(if (showIssue) 4.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SignalLamp(lamp, lit = lampLit, flickering = flickering)
                Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
                    }
                }
                if (showIssue) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp).drawBehind {
                        if (pressed || focused) drawCircle(lamp.copy(alpha = .24f), radius = 12.dp.toPx())
                    }, tint = if (focused || pressed) Palette.Text else lamp)
                }
            }
        }

        @Composable
        fun Actions() {
            if (onPause != null && onAction != null) {
                RecordingControls(paused, enabled, onPause, onAction, stacked)
            } else if (starting && onAction != null) {
                val tint = if (enabled) Palette.Geo else Palette.TextDim
                Row(
                    actionSize.heightIn(min = 48.dp)
                        .controlSurface(enabled, onAction, start = true)
                        .padding(horizontal = if (narrow) 8.dp else 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp), tint = tint)
                    Text("Начать поход", style = MaterialTheme.typography.labelLarge, color = tint)
                }
            } else if (onAction != null) {
                CompactHikeButton(
                    text = "Завершить",
                    icon = Icons.Filled.Stop,
                    color = Palette.Bad,
                    enabled = enabled,
                    narrow = narrow,
                    modifier = actionSize,
                    onClick = onAction,
                )
            }
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Status(Modifier.fillMaxWidth())
                Actions()
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Status(Modifier.weight(1f))
                Actions()
            }
        }
    }
}

@Composable
private fun Modifier.controlSurface(enabled: Boolean, onClick: () -> Unit, start: Boolean = false): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(7.dp)
    // Keep the 48 dp touch target while confining feedback to the smaller key.
    val input = clickable(interaction, null, enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(vertical = 5.dp)
    val surface = if (start) {
        if (enabled) input.readingPanelSurface()
        else input.background(Palette.Bg, shape).border(1.dp, Palette.Outline, shape)
    } else {
        input.background(Brush.verticalGradient(listOf(Color(0xFF142336), Color(0xFF0C1624))), shape)
            .border(1.dp, if (enabled) Color(0xFF3D5973) else Palette.Outline, shape)
    }
    return when {
        enabled && pressed -> surface.background(Palette.Geo.copy(alpha = .12f), shape).border(1.dp, Palette.Geo, shape)
        enabled && focused -> surface.border(1.5.dp, Palette.Geo, shape)
        else -> surface
    }
}

private val RecordingStopTint = Color(0xFFFF998B)

@Composable
private fun RecordingControls(paused: Boolean, enabled: Boolean, onPause: () -> Unit, onFinish: () -> Unit, wide: Boolean) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RecordingAction(
            text = if (paused) "Продолжить" else "Пауза",
            icon = if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
            color = Palette.Geo,
            enabled = enabled,
            modifier = if (wide) Modifier.weight(1f) else Modifier.widthIn(min = 88.dp),
            onClick = onPause,
        )
        Box(
            Modifier.size(48.dp).controlSurface(enabled, onFinish),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Stop, "Завершить поход", Modifier.size(22.dp),
                tint = if (enabled) RecordingStopTint else Palette.TextDim)
        }
    }
}

@Composable
private fun RecordingAction(
    text: String,
    icon: ImageVector,
    color: Color,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val tint = if (enabled) color else Palette.TextDim
    Row(
        modifier.heightIn(min = 48.dp)
            .controlSurface(enabled, onClick)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = tint)
        Text(text, color = tint, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun CompactHikeButton(
    text: String,
    icon: ImageVector,
    color: Color,
    enabled: Boolean,
    narrow: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(2.dp),
        border = BorderStroke(1.dp, if (enabled) color.copy(alpha = 0.6f) else Palette.Outline),
        color = if (enabled) lerp(Palette.Surface, color, 0.06f) else Palette.Surface,
        contentColor = if (enabled) color else Palette.TextDim,
    ) {
        Row(
            Modifier.heightIn(min = 34.dp).padding(horizontal = if (narrow) 8.dp else 16.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 6.dp else 8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, modifier = Modifier.size(if (narrow) 16.dp else 18.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HikeConfirmationSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 460.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        containerColor = lerp(Palette.Surface, Palette.SurfaceHigh, 0.6f),
        contentColor = Palette.Text,
        scrimColor = Color.Black.copy(alpha = 0.54f),
        dragHandle = { BottomSheetDefaults.DragHandle(width = 34.dp, height = 3.dp, color = Palette.TextDim) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun FinishHikeSheet(
    distanceKm: Double?,
    elapsedMs: Long?,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val columnGap = 16.dp
    HikeConfirmationSheet(onDismiss) {
        Text(
            "Завершить поход?",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        if (distanceKm != null || elapsedMs != null) {
            FinishHikeSummary(distanceKm, elapsedMs, columnGap)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stack = maxWidth / LocalDensity.current.fontScale < 275.dp
            @Composable
            fun Buttons(modifier: Modifier) {
                RecordingAction(
                    text = "Вернуться", icon = Icons.Filled.Close, color = Palette.Geo,
                    enabled = true, modifier = modifier, onClick = onDismiss,
                )
                RecordingAction(
                    text = "Завершить", icon = Icons.Filled.Stop, color = RecordingStopTint,
                    enabled = enabled, modifier = modifier.testTag("finish-hike-confirm"),
                    onClick = onConfirm,
                )
            }
            if (stack) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Buttons(Modifier.fillMaxWidth())
            } else Row(horizontalArrangement = Arrangement.spacedBy(columnGap)) {
                Buttons(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FinishHikeSummary(distanceKm: Double?, elapsedMs: Long?, columnGap: Dp) {
    if (LocalDensity.current.fontScale > 1.15f) {
        Text("Пройдено · " + (distanceKm?.let { "${Fmt.num(it)} км" } ?: "—"))
        val time = elapsedMs?.let { Fmt.duration(it).replace(' ', ' ') } ?: "—"
        Text("Длительность · $time")
        return
    }
    Row(
        Modifier.fillMaxWidth().drawBehind {
            drawLine(Palette.Outline, Offset(center.x, 0f), Offset(center.x, size.height), 1.dp.toPx())
        },
        horizontalArrangement = Arrangement.spacedBy(columnGap),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Пройдено", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            val distance = distanceKm?.let { Fmt.num(it) } ?: "—"
            val size = when {
                distance.length > 6 -> 30.sp
                distance.length == 6 -> 36.sp
                else -> 44.sp
            }
            BigValue(distance, if (distanceKm != null) "км" else "", Palette.Geo, size)
        }
        Column(Modifier.weight(1f)) {
            Text("Длительность", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val parts = elapsedMs?.let { Fmt.duration(it).split(' ').chunked(2) }
                if (parts == null) {
                    BigValue("—", "", Palette.Geo, 44.sp)
                } else {
                    parts.forEach { (value, unit) -> BigValue(value, unit, Palette.Geo, 44.sp) }
                }
            }
        }
    }
}

@Composable
internal fun HikeActionButton(
    text: String,
    icon: ImageVector,
    color: Color,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = RoundedCornerShape(2.dp),
        border = BorderStroke(1.dp, if (enabled) color.copy(alpha = 0.55f) else Palette.Outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = lerp(Palette.Surface, color, 0.12f),
            contentColor = lerp(color, Palette.Text, 0.18f),
            disabledContainerColor = Palette.Surface,
            disabledContentColor = Palette.TextDim.copy(alpha = 0.65f),
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text)
    }
}
