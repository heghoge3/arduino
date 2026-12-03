package com.vabugeode.app.ui.screens

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.GadgetIssue
import com.vabugeode.app.ui.components.BigValue
import com.vabugeode.app.ui.components.Panel
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.theme.Palette
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val SWIPE_SEGMENTS = 8
private const val SWIPE_CONFIRM_AT = 0.96f

private fun completedSegments(progress: Float): Int =
    ((progress / SWIPE_CONFIRM_AT).coerceIn(0f, 1f) * SWIPE_SEGMENTS).toInt()

@Composable
internal fun HikeControls(
    repo: ProtocolDeviceRepository,
    compactOnHome: Boolean = false,
    issues: List<GadgetIssue> = emptyList(),
    onOpenGadget: (() -> Unit)? = null,
) {
    val state by repo.lifecycle.collectAsStateWithLifecycle()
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
    var action by remember(repo.currentTransport.key, state?.hike, state?.revision) { mutableStateOf<Int?>(null) }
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
    fun sendAction(command: Int) {
        if (!enabled) return
        val expected = state
        action = null
        scope.launch { repo.changeHike(command, expected) }
    }
    if (phase == null && !legacyRecording && !busy && !pending && !unsupported) return
    if (compactOnHome && phase == HikeStateMsg.ENDED && confirmed && !busy && !pending) {
        CompactHikeHeader(
            title = "Поход завершён",
            subtitle = state?.endedAt?.takeIf { it > 0 }?.let { Fmt.dateTime(it * 1000) },
            lamp = Palette.Geo,
            starting = true,
            enabled = enabled,
            onAction = { sendAction(HikeStateMsg.START) },
        )
    } else if (compactOnHome && (phase == HikeStateMsg.ACTIVE || legacyRecording)) {
        val online = fresh && link == LinkState.CONNECTED && (confirmed || legacyRecording)
        val issue = issues.firstOrNull().takeIf { online }
        val recordingUncertain = issues.any { it.recordingUncertain }
        val recording = online && status?.recording == true && !recordingUncertain
        Column {
            CompactHikeHeader(
                title = when {
                    link == LinkState.DISCONNECTED -> "Нет связи"
                    !online -> "Ждём показания"
                    recordingUncertain -> "Запись не подтверждена"
                    paused -> "На паузе"
                    recording -> "Идёт запись"
                    else -> "Запись не подтверждена"
                },
                subtitle = null,
                lamp = issue?.color ?: if (recording) Palette.Good else Palette.TextDim,
                lampLit = issue != null || recording,
                flickering = recording && issue == null,
                onOpenGadget = onOpenGadget?.takeIf { issue != null },
                starting = false,
                enabled = enabled,
                paused = paused,
                onAction = if (legacyRecording) null else ({ action = HikeStateMsg.FINISH }),
                onPause = if (fullPause && !legacyRecording) ({ repo.setRecording(paused) }) else null,
            )
            val note = when {
                commandMessage != null -> commandMessage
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
            phase==HikeStateMsg.RECOVERY -> "Запись прерывалась. Продолжите тот же поход или завершите его."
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
            if (phase==HikeStateMsg.IDLE || phase==HikeStateMsg.ENDED)
                HikeActionButton("Начать поход", Icons.Filled.PlayArrow, Palette.Good, enabled,
                    Modifier.fillMaxWidth().padding(top = 10.dp)) { sendAction(HikeStateMsg.START) }
            if (phase==HikeStateMsg.RECOVERY)
                HikeActionButton("Продолжить поход", Icons.Filled.PlayArrow, Palette.Good, enabled,
                    Modifier.fillMaxWidth().padding(top = 10.dp)) { action = HikeStateMsg.RESUME }
            if (phase == HikeStateMsg.ACTIVE || phase == HikeStateMsg.RECOVERY)
                HikeActionButton(
                    "Завершить поход", Icons.Filled.Stop, Palette.Bad, enabled,
                    Modifier.fillMaxWidth().padding(top = if (phase == HikeStateMsg.ACTIVE) 10.dp else 0.dp),
                ) { action = HikeStateMsg.FINISH }
        }
        if (pending && link==LinkState.CONNECTED && !busy)
            TextButton(onClick={repo.refreshInfo()}) { Text("Проверить результат") }
    }
    when (action) {
        HikeStateMsg.FINISH -> FinishHikeSheet(
            distanceKm = status?.distanceKm?.takeIf { phase == HikeStateMsg.ACTIVE && fresh && it.isFinite() && it >= 0 },
            elapsedMs = status?.timeUtcMs?.let { now -> startMs?.takeIf { phase == HikeStateMsg.ACTIVE && fresh && it <= now }?.let { now - it } },
            recording = status?.recording == true && phase == HikeStateMsg.ACTIVE,
            enabled = enabled,
            onDismiss = { action = null },
            onConfirm = { sendAction(HikeStateMsg.FINISH) },
        )
        HikeStateMsg.RESUME -> ResumeHikeDialog(
            enabled = enabled,
            onDismiss = { action = null },
            onSwipe = { sendAction(HikeStateMsg.RESUME) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactHikeHeader(
    title: String,
    subtitle: String?,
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
        val tight = narrow && onPause != null
        val buttonMaxWidth = maxWidth * 0.54f
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val details = if (onOpenGadget != null) {
                Modifier.heightIn(min = 48.dp).clickable(
                    role = Role.Button, onClickLabel = "Открыть предупреждения гаджета", onClick = onOpenGadget,
                )
            } else Modifier
            Row(Modifier.weight(1f).then(details), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
                    SignalLamp(lamp, lit = lampLit, flickering = flickering)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val titleStyle = MaterialTheme.typography.titleMedium
                    val compactTitle = if (title.length > 14) 13.sp else 14.sp
                    Text(title, style = if (tight) titleStyle.copy(fontSize = compactTitle) else titleStyle, color = Palette.Text)
                    val subtitleStyle = if (narrow || onPause != null) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (subtitle != null) Text(subtitle, style = subtitleStyle, color = Palette.TextDim)
                        if (onOpenGadget != null) {
                            Text("Гаджет →", style = MaterialTheme.typography.labelMedium, color = lamp)
                        }
                    }
                }
            }
            if (onAction != null) {
                CompactHikeButton(
                    text = if (starting) "Начать поход" else "Завершить",
                    icon = if (starting) Icons.Filled.PlayArrow else Icons.Filled.Stop,
                    color = if (starting) Palette.Good else Palette.Bad,
                    enabled = enabled,
                    narrow = narrow,
                    modifier = Modifier.widthIn(max = buttonMaxWidth),
                    onClick = onAction,
                )
            }
            if (onPause != null) {
                CompactHikeButton(
                    text = if (paused) "Возобновить измерения" else "Пауза измерений",
                    icon = if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    color = if (paused) Palette.Good else Palette.Bad,
                    enabled = enabled,
                    narrow = narrow,
                    iconOnly = true,
                    onClick = onPause,
                )
            }
        }
    }
}

@Composable
private fun CompactHikeButton(
    text: String,
    icon: ImageVector,
    color: Color,
    enabled: Boolean,
    narrow: Boolean,
    modifier: Modifier = Modifier,
    iconOnly: Boolean = false,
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
        if (iconOnly) {
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                Icon(icon, text, modifier = Modifier.size(18.dp))
            }
        } else {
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FinishHikeSheet(
    distanceKm: Double?,
    elapsedMs: Long?,
    recording: Boolean,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val narrow = LocalConfiguration.current.screenWidthDp < 348
    val columnGap = 16.dp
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
            Text(
                "Завершить поход?",
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            if (distanceKm != null || elapsedMs != null) {
                FinishHikeSummary(distanceKm, elapsedMs, columnGap)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(columnGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactHikeButton(
                    text = if (recording) "Продолжить" else "Отмена",
                    icon = if (recording) Icons.Filled.PlayArrow else Icons.Filled.Close,
                    color = if (recording) Palette.Good else Palette.Geo,
                    enabled = true,
                    narrow = narrow,
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
                CompactHikeButton(
                    text = "Завершить",
                    icon = Icons.Filled.Stop,
                    color = Palette.Bad,
                    enabled = enabled,
                    narrow = narrow,
                    modifier = Modifier.weight(1f).testTag("finish-hike-confirm"),
                    onClick = onConfirm,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FinishHikeSummary(distanceKm: Double?, elapsedMs: Long?, columnGap: Dp) {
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
private fun ResumeHikeDialog(
    enabled: Boolean,
    onDismiss: () -> Unit,
    onSwipe: () -> Unit,
) {
    val label = "Продолжить поход"
    val color = if (enabled) Palette.Good else Palette.TextFaint
    val commit by rememberUpdatedState(onSwipe)
    val shape = RoundedCornerShape(3.dp)
    val thumbSize = 48.dp
    val segmentGap = 4.dp
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val view = LocalView.current
        val tick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        Column(
            Modifier.widthIn(max = 428.dp).fillMaxWidth().padding(horizontal = 16.dp)
                .background(Palette.Surface, shape)
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$label?",
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Text,
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, "Закрыть", modifier = Modifier.size(22.dp), tint = Palette.TextDim)
                }
            }
            Spacer(Modifier.height(8.dp))
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(thumbSize).testTag("hike-swipe-track"),
            ) {
                val travel = (maxWidth - thumbSize).coerceAtLeast(0.dp)
                val travelPx = with(LocalDensity.current) { travel.toPx() }
                var progress by remember { mutableFloatStateOf(0f) }
                var dragging by remember { mutableStateOf(false) }
                val position by animateFloatAsState(
                    targetValue = progress, animationSpec = if (dragging) snap() else spring(), label = "swipe",
                )
                val litSegments = completedSegments(progress)
                val segmentShape = RoundedCornerShape(2.dp)
                val litSegment = Brush.verticalGradient(listOf(color.copy(alpha = 0.72f), color.copy(alpha = 0.18f)))
                Row(
                    Modifier.fillMaxSize().padding(start = thumbSize + segmentGap),
                    horizontalArrangement = Arrangement.spacedBy(segmentGap),
                ) {
                    repeat(SWIPE_SEGMENTS) { index ->
                        val lit = index < litSegments
                        val segment = Modifier.weight(1f).fillMaxHeight()
                        Box(
                            (if (lit) segment.background(litSegment, segmentShape)
                            else segment.background(Palette.Surface, segmentShape))
                                .border(1.dp, if (lit) color.copy(alpha = 0.65f) else Palette.Outline, segmentShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (index == SWIPE_SEGMENTS - 1) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = color.copy(alpha = 0.75f),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
                Box(
                    Modifier.align(Alignment.CenterStart).offset(x = travel * position).size(thumbSize)
                        .background(Brush.verticalGradient(listOf(lerp(Palette.Surface, color, 0.30f), Palette.Surface)), shape)
                        .border(1.dp, color, shape)
                        .testTag("hike-swipe")
                        .semantics {
                            contentDescription = "$label. Сдвиньте вправо"
                            progressBarRangeInfo = ProgressBarRangeInfo(litSegments.toFloat(), 0f..SWIPE_SEGMENTS.toFloat(), SWIPE_SEGMENTS - 1)
                            if (enabled) customActions = listOf(CustomAccessibilityAction(label) { commit(); true })
                        }
                        .pointerInput(enabled, travelPx, view, tick) {
                            if (!enabled || travelPx <= 0f) return@pointerInput
                            detectHorizontalDragGestures(
                                onDragStart = { dragging = true; progress = 0f },
                                onDragCancel = { dragging = false; progress = 0f },
                                onDragEnd = {
                                    val complete = progress >= SWIPE_CONFIRM_AT
                                    dragging = false
                                    progress = 0f
                                    if (complete) commit()
                                },
                            ) { change, delta ->
                                change.consume()
                                val previousSegments = completedSegments(progress)
                                progress = (progress + delta / travelPx).coerceIn(0f, 1f)
                                repeat(abs(completedSegments(progress) - previousSegments)) {
                                    view.performHapticFeedback(tick)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, null, tint = color, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun HikeActionButton(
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
