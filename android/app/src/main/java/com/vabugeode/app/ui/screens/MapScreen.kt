package com.vabugeode.app.ui.screens

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.material3.TextButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import com.vabugeode.app.data.HikeGoal
import com.vabugeode.app.data.GoalDirection
import com.vabugeode.app.data.directionTo
import com.vabugeode.app.data.goalName
import com.vabugeode.app.data.navigationFix
import android.os.Build
import android.graphics.Bitmap
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Route
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.isActive
import androidx.compose.material.icons.filled.Satellite
import com.vabugeode.app.data.OfflineMap
import com.vabugeode.app.data.SatTiles
import com.vabugeode.app.data.HikeReplay
import com.vabugeode.app.data.hikeReplay
import com.vabugeode.app.data.stoppedDurationMs
import com.vabugeode.app.data.GoalIcon
import com.vabugeode.app.data.HikeGoalKey
import com.vabugeode.app.data.startMark
import com.vabugeode.app.data.canNavigate
import com.vabugeode.app.data.START_MARK
import com.vabugeode.app.data.recordKey
import com.vabugeode.app.data.HikeGoalPlan
import com.vabugeode.app.data.ReplayPoint
import com.vabugeode.app.data.ReplayLine
import com.vabugeode.app.data.isRoutePoint
import com.vabugeode.app.data.lastGpsPoint
import com.vabugeode.app.data.routeSegments
import com.vabugeode.app.data.correctedRoute
import androidx.compose.ui.platform.LocalDensity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.protocol.Proto
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.components.SectionLabel
import com.vabugeode.app.ui.components.fittedLabel
import com.vabugeode.app.ui.components.SignalLamp
import com.vabugeode.app.ui.components.recessedDisplay
import com.vabugeode.app.ui.components.readingPanelSurface
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.protocol.HikeStateMsg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.AttributionDialogManager
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Онлайн-стиль — только если офлайн-файл региона не загружен (см. OfflineMap).
 * Массово качать тайлы OSM нельзя (ТЗ, раздел 12).
 */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/dark"

// A style that needs no downloaded sources. MapLibre can still draw the route and pins.
internal const val TRACK_ONLY_STYLE = """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#101b21"}}]}"""

/** Both the live map and archived hikes must be able to draw without a remote style. */
@Composable
internal fun mapNeedsTrackOnly(context: Context, mode: BaseMap, hasScheme: Boolean): Boolean =
    mode == BaseMap.SCHEME && !hasScheme && !hasInternet(context)

@Composable
internal fun hasInternet(context: Context): Boolean {
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) } ?: return false
    var online by remember(manager) { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleStartEffect(manager) {
        var listening = true
        var current: Network? = null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (listening) current = network
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (listening && network == current) {
                    online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                }
            }
            override fun onLost(network: Network) {
                if (listening && network == current) {
                    current = null
                    online = false
                }
            }
        }
        // Keep start, stop and callbacks on the main thread. A queued callback can outlive unregister.
        val registered = try {
            manager.registerDefaultNetworkCallback(callback, android.os.Handler(android.os.Looper.getMainLooper()))
            true
        } catch (_: RuntimeException) {
            // Access can be restricted or Android's per-app callback limit reached.
            false
        }
        online = try {
            current = manager.activeNetwork
            manager.getNetworkCapabilities(current)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        } catch (_: SecurityException) { false }
        onStopOrDispose {
            listening = false
            if (registered) runCatching { manager.unregisterNetworkCallback(callback) }
        }
    }
    return online
}

private data class GoalDraft(
    val local: HikeGoalKey,
    val lat: String, val lon: String, val name: String = "",
    val picking: Boolean = false,
)

// rememberSaveable inputs reset a live composition, but do not validate a restored Bundle.
private fun draftSaver(device: String, start: Long?) = listSaver<GoalDraft?, Any>(
    save = { draft ->
        if (draft == null) emptyList() else listOf(draft.local.device, draft.local.hike,
            draft.lat, draft.lon, draft.name, draft.picking)
    },
    restore = { fields ->
        if (fields[0] != device || fields[1] != start?.div(1000)) null
        else GoalDraft(HikeGoalKey(device, fields[1] as Long), fields[2] as String, fields[3] as String,
            fields[4] as String, fields[5] as Boolean)
    },
)

// A removed phone mark can be replaced with the same ID. Restore only identical entries,
// in tap order. Keep the saved instance small even for an exceptionally long selection.
private fun selectionSaver(key: HikeGoalKey?, marks: List<Mark>) = listSaver<List<Mark>, String>(
    save = { selected ->
        if (key == null || selected.isEmpty() || selected.size > 256) emptyList()
        else (listOf(key.preferenceKey) + selected.map { it.selectionKey() })
            .takeIf { rows -> rows.sumOf { it.length.toLong() } <= 24_000L }.orEmpty()
    },
    restore = { rows ->
        if (rows.firstOrNull() != key?.preferenceKey) null else {
            val current = marks.associateBy { it.selectionKey() }
            rows.drop(1).mapNotNull(current::get)
        }
    },
)

private fun Mark.selectionKey() = "$recordKey/${type.name}/$lat/$lon/$text"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MapScreen(
    vm: AppViewModel, contentPadding: PaddingValues, initialTool: MapTool? = null, onAdded: (String) -> Unit,
) {
    if (initialTool != null) {
        StandardMapScreen(vm, contentPadding, initialTool, onAdded)
    } else {
        TerrainMap(vm, contentPadding) { padding -> StandardMapScreen(vm, padding, null, onAdded) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun StandardMapScreen(
    vm: AppViewModel, contentPadding: PaddingValues, initialTool: MapTool?, onAdded: (String) -> Unit,
) {
    val track by vm.repo.track.collectAsStateWithLifecycle()
    val recordedMarks by vm.repo.marks.collectAsStateWithLifecycle()
    val status by vm.repo.status.collectAsStateWithLifecycle()
    val start by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val stride by vm.pdrSettings.collectAsStateWithLifecycle()
    val targetState by vm.hikeGoals.targetState.collectAsStateWithLifecycle()
    val lifecycle by vm.repo.lifecycle.collectAsStateWithLifecycle()
    val lifecycleFresh by vm.repo.lifecycleFresh.collectAsStateWithLifecycle()
    val selectedDevice = vm.repo.currentTransport
    val goalPlan by vm.hikeGoals.plan.collectAsStateWithLifecycle()
    val goals = goalPlan.takeIf { it.key?.device == selectedDevice.key && it.key?.hike == start?.div(1000) } ?: HikeGoalPlan()
    val markEdits by vm.hikeGoals.markEdits.collectAsStateWithLifecycle()
    val hidden = remember(goals.key, markEdits) { goals.key?.let(vm.hikeGoals::hidden).orEmpty() }
    val demoStart = recordedMarks.firstOrNull()?.takeIf { selectedDevice.key == com.vabugeode.app.transport.VIRTUAL_ID }
    val startPin = remember(goals.key, track, hidden, demoStart) {
        goals.key?.let { startMark(it.hike * 1000, track, demoStart = demoStart) }?.takeUnless { it.recordKey in hidden }
    }
    val marks = remember(recordedMarks, goals.savedMarks, startPin, hidden) {
        listOfNotNull(startPin) + recordedMarks.filterNot { it.recordKey in hidden } + goals.savedMarks
    }
    var showMarks by rememberSaveable(selectedDevice.key, start) { mutableStateOf(false) }
    var showGoals by rememberSaveable(selectedDevice.key, start) { mutableStateOf(initialTool != null && goals.key != null) }
    var addedGoal by remember(goals.key) { mutableStateOf<Int?>(null) }
    var browse by rememberSaveable(selectedDevice.key, start) { mutableStateOf(initialTool == MapTool.MARKS || goals.goals.isEmpty()) }
    val sourceSaver = remember(goals.key) {
        val owner = goals.key?.preferenceKey
        listSaver<String?, String>(
            save = { name -> if (name == null || owner == null) emptyList() else listOf(owner, name) },
            restore = { rows -> rows.getOrNull(1)?.takeIf { rows.firstOrNull() == owner } },
        )
    }
    var creationName by rememberSaveable(goals.key, stateSaver = sourceSaver) { mutableStateOf<String?>(null) }
    val creating = creationName != null
    val choices = remember(goals.key, marks) { selectionSaver(goals.key, marks) }
    var selected by rememberSaveable(goals.key, stateSaver = choices) { mutableStateOf(emptyList<Mark>()) }
    val chosen = remember(selected, marks) { selected.filter { it in marks } }
    fun openRoute() {
        selected = emptyList()
        browse = goals.goals.isEmpty()
        showGoals = true
    }
    val saver = remember(selectedDevice.key, start) { draftSaver(selectedDevice.key, start) }
    var draft by rememberSaveable(selectedDevice, start, stateSaver = saver) { mutableStateOf<GoalDraft?>(null) }
    val picking = draft?.picking == true
    var focusGoal by remember(goals.key) { mutableStateOf<HikeGoal?>(null) }
    val baseMap = rememberSaveable { mutableStateOf(BaseMap.SCHEME) }
    val pending by vm.repo.lifecyclePending.collectAsStateWithLifecycle()
    fun submitMarks(points: List<Mark>, first: Boolean) {
        val key = goals.key ?: return
        if (vm.repo.currentTransport !== selectedDevice || points.any { it !in marks }) return
        val before = vm.hikeGoals.plan.value
        if (vm.hikeGoals.useMarks(key, points, first, GoalIcon.CIRCLE)) {
            addedGoal = points.singleOrNull()?.let { pin ->
                vm.hikeGoals.plan.value.goals.singleOrNull { it.markId == pin.id &&
                    before.goals.none { old -> old.id == it.id } }?.id
            }
            showMarks = false
            selected = emptyList()
            browse = false
            showGoals = true
        }
    }
    fun returnToStart() {
        val pin = startPin?.takeIf { it.canNavigate } ?: return
        submitMarks(listOf(pin), true)
    }
    fun createMark(suggestion: String = "") {
        creationName = goalName(suggestion)
        showGoals = false
    }
    fun localDraft(lat: Double? = null, lon: Double? = null, name: String = "", pick: Boolean = false) {
        val key = goals.key ?: return
        addedGoal = null
        val suggestedName = creationName.orEmpty()
        creationName = null
        showGoals = false
        draft = GoalDraft(key, lat?.goalText().orEmpty(), lon?.goalText().orEmpty(),
            goalName(if (showMarks) suggestedName.ifBlank { name } else name), picking = pick)
    }
    val live = link == LinkState.CONNECTED && fresh
    val current = status
    val camping = live && current?.recording == true && when (current.mode) {
        PowerMode.CAMP -> true
        PowerMode.ECONOMY, PowerMode.CRITICAL -> {
            val stoppedMs = remember(track, current.steps, current.timeUtcMs) {
                stoppedDurationMs(track, current.steps, current.timeUtcMs)
            }
            stoppedMs != null && stoppedMs >= 300_000L
        }
        PowerMode.MOVING -> false
    }
    val unreliable = current?.let { it.gps.spoof || it.gps.recovering || it.alerts and Proto.AL_SPOOF != 0 } == true
    val report = current?.navigationFix()
    // A paused or still synchronising session can report a cached GPS fix.
    // Keep the map context, but do not use it as a live navigation reference.
    val currentSession = !vm.repo.supportsLifecycle() || (lifecycleFresh &&
        lifecycle?.phase == HikeStateMsg.ACTIVE && lifecycle?.hike == goals.key?.hike)
    val fix = report?.takeIf { live && current?.recording == true && currentSession && !pending }
    val markFix = fix?.takeUnless { current?.gps?.uncertain == true }
    val editor = draft
    if (editor != null && !picking) {
        // The modal owns a separate composition. Keep its edited coordinates with this draft.
        val fields = rememberSaveableStateHolder()
        val editorScope = rememberCoroutineScope()
        val available = editor.local == goals.key
        fun close() {
            if (!editorScope.isActive || draft == null) return
            draft = null
            showGoals = !showMarks && available
        }
        HikeConfirmationSheet(onDismiss = ::close) {
            fields.SaveableStateProvider(editor.local.preferenceKey) {
                HikeTargetForm(
                    editor.lat, editor.lon, available,
                    origin = markFix,
                    onConfirm = { lat, lon ->
                        if (editorScope.isActive && draft === editor && editor.local == vm.hikeGoals.plan.value.key &&
                            vm.repo.currentTransport === selectedDevice) {
                            val pin = vm.hikeGoals.saveMark(editor.local, lat, lon, editor.name)
                            if (pin != null) {
                                selected = chosen + pin
                                showMarks = false
                                browse = true
                                close()
                            }
                        }
                    },
                    onClearTarget = {}, localName = editor.name,
                    onNameChange = { if (editorScope.isActive) draft = draft?.copy(name = it) },
                )
            }
        }
    }

    val reportedPoint = report?.let { ReplayPoint(it.timeMs, it.lat, it.lon) }
    val lastPoint = remember(track) {
        track.lastGpsPoint()
            ?.let { ReplayPoint(it.tsUtcMs, it.lat, it.lon) }
    }
    val currentPoint = reportedPoint.takeIf { live }
    val position = currentPoint ?: listOfNotNull(reportedPoint, lastPoint).maxByOrNull { it.tsMs }
    val marker = position?.let {
        val pin = when {
            currentPoint == null -> ReviewPin.LAST_KNOWN
            camping -> ReviewPin.STOP
            else -> ReviewPin.LATEST
        }
        MapPositionPin(it, pin)
    }
    val route by key(selectedDevice, start) {
        val replay = remember { mutableStateOf(HikeReplay(emptyList(), emptyList())) }
        LaunchedEffect(track, stride.strideCm) {
            replay.value = withContext(Dispatchers.Default) { hikeReplay(track, emptyList(), stride.strideCm / 100.0) }
        }
        replay
    }
    val speedKmh = when {
        !live -> null
        camping -> 0.0
        currentPoint != null -> current?.gps?.speedKmh?.takeIf { it.isFinite() && it >= 0.0 }
        else -> null
    }
    val cursor = remember(route) { HikeMapCursor(route, Long.MAX_VALUE, completed = false, liveMap = true) }
    var readoutHeight by remember { mutableIntStateOf(0) }

    fun cancelPick() {
        creationName = if (goals.key != null) draft?.name.orEmpty() else null
        draft = null
    }
    val ruler = key(selectedDevice.key, start) { rememberRuler() }
    // A tap is owned by at most one tool, including during a sheet transition.
    val availableRuler = ruler.takeUnless { showMarks || showGoals || creating || editor != null }
    LaunchedEffect(availableRuler, ruler) { if (availableRuler == null) ruler.close() }
    BackHandler(enabled = availableRuler?.active == true, onBack = ruler::close)
    BackHandler(enabled = picking, onBack = ::cancelPick)
    BoxWithConstraints(Modifier.fillMaxSize().padding(contentPadding)) {
        // MapLibre actions occupy 48 dp each, with 10 dp gaps and 12 dp outer padding.
        val actionSpace = if (currentPoint != null) 188.dp else 130.dp
        val panelLimit = (maxHeight - actionSpace).coerceIn(maxHeight * 0.45f, maxHeight * 0.68f)
        TrackMap(
            emptyList(), marks,
            Modifier.matchParentSize().testTag("map-viewport").semantics {
                when (marker?.kind) {
                    ReviewPin.STOP -> contentDescription = "Стоянка на карте"
                    ReviewPin.LAST_KNOWN -> contentDescription = "Последняя известная позиция"
                    ReviewPin.LATEST -> contentDescription = "Текущая позиция GPS"
                    else -> Unit
                }
            },
            me = currentPoint?.let { it.lat to it.lon }, cameraSession = selectedDevice.key to start,
            cursor = cursor, sharedBaseMap = baseMap, liveMarker = marker, bottomOverlayPx = readoutHeight,
            goalPlan = goals, focusGoal = focusGoal, onFocused = { focusGoal = null },
            ruler = availableRuler,
            onPickPoint = if (picking && editor != null) { lat, lon ->
                if (draft === editor && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    draft = editor.copy(lat = lat.goalText(), lon = lon.goalText(), picking = false)
                }
            } else null,
            reviewOverlay = {
                if (picking) {
                    Text("Коснитесь карты для выбора точки",
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp).fillMaxWidth(0.7f)
                            .background(Palette.Bg.copy(alpha = 0.9f)).padding(8.dp),
                        style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
                } else {
                    val top = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 10.dp, end = 74.dp)
                    if (availableRuler?.active == true) RulerBar(ruler, top.readingPanelSurface())
                    else Row(top, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (route.lines.isNotEmpty()) ReviewSpeedScale(Modifier.weight(1f, fill = false))
                        if (availableRuler != null) RulerButton(ruler::start, Modifier.readingPanelSurface())
                    }
                }
            },
        )
        // On small screens the readings scroll. Keep field actions outside that scroll area.
        val compactActions = panelLimit < 160.dp + 110.dp * LocalDensity.current.fontScale
        val targetLabel = if (picking) "Отменить выбор" else null
        LiveMapReadings(
            status = current,
            speedKmh = speedKmh,
            // Reserve enough height for the readouts, status and up to five lines of legend.
            compact = panelLimit < 110.dp + 110.dp * LocalDensity.current.fontScale,
            modifier = Modifier.align(Alignment.BottomCenter).heightIn(max = panelLimit)
                .onSizeChanged { readoutHeight = it.height },
            live = live,
            marker = marker,
            unreliable = unreliable,
            camping = camping,
            link = link,
            activeGoalNumber = remember(goals.goals, goals.recovered) {
                goals.activeGoal?.let { goals.goals.indexOf(it) + 1 }
            },
            returning = goals.activeGoal?.markId == START_MARK,
            direction = if (picking) null else goals.activeGoal?.let { fix?.directionTo(it) },
            onGoals = if (!compactActions && goals.key != null && !picking) (::openRoute) else null,
            targetLabel = targetLabel.takeUnless { compactActions },
            onTarget = ::cancelPick,
        )
        if (compactActions && availableRuler?.active != true && (goals.key != null || targetLabel != null)) {
            val bottom = with(LocalDensity.current) { readoutHeight.toDp() }
            Row(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = bottom + 6.dp)
                .readingPanelSurface().testTag("compact-field-actions")) {
                if (goals.key != null && !picking) {
                    IconButton(onClick = ::openRoute) {
                        Icon(Icons.Filled.Place, "Метки и цели", tint = if (goals.activeId == null) Palette.Geo else Palette.Good)
                    }
                }
                if (targetLabel != null) {
                    IconButton(onClick = ::cancelPick) {
                        Icon(if (picking) Icons.Filled.Close else Icons.Filled.Flag, targetLabel,
                            tint = if (picking) Palette.Warn else Palette.Geo)
                    }
                }
            }
        }
    }

    val creatingFor = goals.key
    if (creating && creatingFor != null) {
        NewRouteMark(marks, goals.goals, markFix, track,
            cancel = { creationName = null; showGoals = !showMarks },
            here = if (showMarks) null else ({ creationName = null; showMarks = true }),
            map = { localDraft(pick = true) },
            coordinates = { localDraft() },
            history = { selected, choose, search ->
                val key = creatingFor
                PastMarkHistory(vm, key, selected, choose, search, markFix) { mark ->
                    if (vm.hikeGoals.plan.value.key == key && vm.repo.currentTransport.key == key.device &&
                        vm.repo.hikeStartMs.value?.div(1000L) == key.hike) {
                        localDraft(mark.lat, mark.lon, mark.text.ifBlank { mark.type.title })
                    }
                }
            },
            preview = { lat, lon, name ->
                // The system picker may have been open while the active hike changed.
                if (creationName != null && vm.hikeGoals.plan.value.key == creatingFor &&
                    vm.repo.currentTransport.key == creatingFor.device &&
                    vm.repo.hikeStartMs.value?.div(1000L) == creatingFor.hike) {
                    localDraft(lat, lon, name)
                }
            })
    }

    if (showMarks && !creating && draft == null && goals.key != null) {
        fun closeQuick() {
            showMarks = false
            browse = true
            showGoals = true
        }
        ModalBottomSheet(
            onDismissRequest = ::closeQuick,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            sheetMaxWidth = 460.dp,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            containerColor = lerp(Palette.Surface, Palette.SurfaceHigh, 0.6f),
            scrimColor = Color.Black.copy(alpha = 0.54f), contentColor = Palette.Text,
            dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(
                width = 34.dp, height = 3.dp, color = Palette.TextDim) },
        ) {
            MarksPanel(vm, emptyList(), start, onAdded, onClose = ::closeQuick,
                modifier = Modifier.fillMaxWidth(), editorOnly = true,
                onCreate = ::createMark)
        }
    }

    if (showGoals && goals.key != null) {
        val choicesScope = rememberCoroutineScope()
        HikeGoalsSheet(
            goals,
            browse = browse,
            onBrowse = { browse = it; addedGoal = null },
            picker = MarkSelection(marks, chosen,
                toggle = { pin ->
                    // Two actions can arrive before the list has recomposed.
                    if (showGoals && browse) selected = if (pin in selected) selected - pin else selected + pin
                },
                submit = { first ->
                    // Only submit the order that was actually shown on this button.
                    if (choicesScope.isActive && showGoals && browse && chosen == selected.filter { it in marks }) {
                        submitMarks(chosen, first)
                    }
                },
                delete = { pin ->
                    selected = selected - pin
                    vm.hikeGoals.deleteMark(goals.key, pin)
                },
                restore = if (hidden.isEmpty()) null else ({ vm.hikeGoals.restoreMarks(goals.key) }),
                create = { createMark() }),
            onMove = { id, offset -> vm.hikeGoals.move(goals.key, id, offset) },
            onChangeIcon = { id, icon -> vm.hikeGoals.changeIcon(goals.key, id, icon) },
            onRemove = { id -> vm.hikeGoals.remove(goals.key, id) },
            addedGoal = addedGoal,
            onUndo = { id ->
                vm.hikeGoals.remove(goals.key, id)
                addedGoal = null
            },
            onClose = { addedGoal = null; selected = emptyList(); showGoals = false },
            fix = fix,
            actions = GoalActions(
                toStart = if (startPin?.canNavigate == true &&
                    goals.activeGoal?.markId != START_MARK) ::returnToStart else null,
                returnOption = startPin?.let { pin ->
                    ReturnOption(pin) {
                        if (choicesScope.isActive && showGoals && !browse &&
                            vm.repo.currentTransport === selectedDevice && vm.hikeGoals.returnVia(goals, pin)) {
                            selected = emptyList()
                            addedGoal = null
                        }
                    }
                },
                rename = { id, name -> vm.hikeGoals.rename(goals.key, id, name) },
                navigate = { id -> vm.hikeGoals.navigateTo(goals.key, id) },
                locate = { focusGoal = it; showGoals = false },
                sync = targetState,
                project = { lat, lon -> localDraft(lat, lon) },
            ),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveMapReadings(
    status: DeviceStatus?,
    speedKmh: Double?,
    compact: Boolean,
    modifier: Modifier,
    live: Boolean,
    marker: MapPositionPin?,
    unreliable: Boolean,
    camping: Boolean,
    link: LinkState,
    activeGoalNumber: Int?,
    returning: Boolean,
    direction: GoalDirection?,
    onGoals: (() -> Unit)?,
    targetLabel: String?,
    onTarget: () -> Unit,
) {
    val distance = status?.distanceKm?.takeIf { it.isFinite() && it >= 0 }
    val fixTime = marker?.point?.tsMs
    val located = marker != null && marker.kind != ReviewPin.LAST_KNOWN
    val reason = when {
        link == LinkState.DISCONNECTED -> "Нет связи"
        !live -> if (status == null) "Ожидаем данные" else "Данные устарели"
        unreliable -> "GPS ненадёжен"
        camping -> "Стоянка"
        located -> "GPS"
        status?.gps?.fix == GpsFix.OFF -> "GPS выключен"
        else -> "Поиск GPS"
    }
    val statusText = when {
        fixTime == null -> "$reason · позиции нет"
        located -> "$reason · ${Fmt.time(fixTime)}"
        !live || status == null || Fmt.dayMonth(fixTime) != Fmt.dayMonth(status.timeUtcMs) ->
            "$reason · точка ${Fmt.dateTime(fixTime)}"
        else -> "$reason · точка в ${Fmt.time(fixTime)}"
    }
    val scroll = rememberScrollState()
    Column(
        modifier.fillMaxWidth().padding(6.dp)
            .testTag("live-map-readings")
            .recessedDisplay(),
    ) {
        // Measure the legend first. Only the readings above it can scroll.
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false)
                .verticalScroll(scroll).padding(start = 12.dp, end = 12.dp, top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().drawBehind {
                    val x = size.width / 2
                    drawLine(Palette.Geo.copy(alpha = 0.22f), Offset(x, 6.dp.toPx()), Offset(x, size.height - 4.dp.toPx()))
                },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f).testTag("map-distance")) {
                    SectionLabel("Пройдено")
                    HikeDisplayValue(distance?.let { Fmt.num(it) } ?: "—", "00,0", animate = false, compact = true, stale = !live, unit = if (distance != null) "км" else "")
                }
                Column(Modifier.weight(1f).testTag("map-current-speed")) {
                    SectionLabel("Скорость")
                    val speed = speedKmh?.let { if (it == 0.0) "0" else Fmt.num(it) } ?: "—"
                    HikeDisplayValue(speed, "00,0", animate = false, compact = true, unit = if (speedKmh != null) "км/ч" else "")
                }
            }
            HorizontalDivider(color = Palette.Outline)
            Row(
                Modifier.fillMaxWidth().testTag("map-gps-status").padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SignalLamp(if (located) Palette.Good else Palette.Warn, lit = true, pulsing = link == LinkState.CONNECTING)
                Text(statusText, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Palette.Text)
            }
            if (onGoals != null || targetLabel != null) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (onGoals != null) {
                        CompactHikeButton("Метки и цели", Icons.Filled.Place, Palette.Geo, true, true,
                            Modifier.weight(1f).heightIn(min = 48.dp), onGoals)
                    }
                    if (targetLabel != null) {
                        CompactHikeButton(targetLabel, Icons.Filled.Flag, Palette.Geo, true, true,
                            Modifier.weight(1f).heightIn(min = 48.dp), onTarget)
                    }
                }
            }
            if (activeGoalNumber != null && targetLabel == null) {
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (returning) "Цель · Старт" else "Цель · точка $activeGoalNumber",
                        style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
                    direction?.let { Text(it.description(), style = MaterialTheme.typography.labelLarge, color = Palette.Text) }
                }
            }
        }
        BoxWithConstraints(
            Modifier.fillMaxWidth().testTag("live-map-legend")
                .scrollable(scroll, Orientation.Vertical, reverseDirection = true)
                .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
        ) {
            val label = MaterialTheme.typography.labelSmall
            // Reserve room for the first two labels on one line (16 dp pin, 4 dp gap, 8 dp between keys).
            val style = if (compact) fittedLabel("Старт ┅ Участок без GPS", label,
                constraints.maxWidth - with(LocalDensity.current) { 28.dp.roundToPx() }) else label
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                RoutePinLegend(ReviewPin.START, "Старт", style)
                Text("┅ Участок без GPS", style = style, color = Palette.TextDim)
                RoutePinLegend(ReviewPin.LATEST, "Точка трека", style)
                RoutePinLegend(ReviewPin.STOP, "Стоянка", style)
                RoutePinLegend(ReviewPin.LAST_KNOWN, "Последняя позиция", style)
            }
        }
    }
}

/** Подложка карты */
internal enum class BaseMap(val title: String) { SCHEME("Схема"), SATELLITE("Спутник"), HYBRID("Гибрид") }

/** На JVM-тестах (Robolectric) нативной карты нет — рисуем заглушку */
private val mapAvailable = Build.FINGERPRINT != "robolectric"

// Do not inherit manual tracking or the initial fit from a different recorder
// or recording. A new point, map style or return from the background keeps both.
internal class MapFrameState {
    val following = mutableStateOf(false)
    var fitted = false
    var fittedRoute = false
}

@Composable
internal fun rememberMapFrame(owner: View, session: Pair<String, Long?>?) = remember(owner, session) { MapFrameState() }

internal data class MapPositionPin(val point: ReplayPoint, val kind: ReviewPin)

internal data class HikeMapCursor(val route: HikeReplay, val timeMs: Long, val completed: Boolean = true, val liveMap: Boolean = false) {
    val endPin get() = if (completed) ReviewPin.FINISH else ReviewPin.LATEST
}

// The most recent visible visit is drawn on top when a loop returns to camp.
// A closer pin always wins. Skip unlocated and future stops before projecting.
internal inline fun HikeMapCursor.stopAt(radius: Float, distance: (TrackPoint) -> Float): Long? {
    var best = radius
    var selected: Long? = null
    for (stop in route.stops) {
        val pin = stop.position ?: continue
        if (stop.startMs > timeMs) continue
        val d = distance(pin)
        if (d < best || d == best && (selected == null || stop.startMs > selected)) {
            best = d
            selected = stop.startMs
        }
    }
    return selected
}

internal val reviewMapInset = 24.dp

internal data class ReviewInsets(val top: Int, val bottom: Int)

/** Keep the route between the legend and the controls. On a tiny map
 * leave at least a fifth of the height for geometry before zooming. */
internal fun reviewInsets(height: Int, inset: Int, top: Int, bottom: Int): ReviewInsets {
    val room = (height - 2 * inset - maxOf(1, height / 5)).coerceAtLeast(0)
    val total = top + bottom
    if (total <= room) return ReviewInsets(top, bottom)
    val upper = (room.toLong() * top / total).toInt()
    return ReviewInsets(upper, room - upper)
}

internal val reviewMapGround = Color(0xFF101A20)
internal fun reviewRouteWidth(source: PositionSource) = if (source == PositionSource.GPS) 2.5.dp else 1.7.dp

@Composable
internal fun ReviewMapHeader(
    onExpand: () -> Unit,
    expanded: Boolean,
    onFit: () -> Unit,
    baseMapLabel: String? = null,
    onBaseMapChange: () -> Unit = {},
    ruler: MapRuler? = null,
) {
    if (expanded && ruler?.active == true) {
        RulerBar(ruler)
        HorizontalDivider(color = Palette.Outline)
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val room = maxWidth - if (expanded && ruler != null) 48.dp else 0.dp
            val labelled = room >= 54.dp + 148.dp * LocalDensity.current.fontScale
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val scale = LocalDensity.current.fontScale
                val short = expanded && ruler != null && room < 48.dp + 92.dp * scale
                if (short && room < 48.dp + 46.dp * scale) Spacer(Modifier.weight(1f))
                else Text(if (short) "Трек" else "Маршрут", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                if (expanded) {
                    if (ruler != null) RulerButton(ruler::start)
                    TextButton(
                        onClick = onFit,
                        modifier = if (labelled) Modifier else Modifier.size(48.dp),
                        contentPadding = PaddingValues(horizontal = if (labelled) 10.dp else 0.dp),
                    ) {
                        Icon(Icons.Filled.Route, if (labelled) null else "Весь трек", Modifier.size(21.dp), tint = Palette.Geo)
                        if (labelled) Text("Весь трек", Modifier.padding(start = 6.dp),
                            style = MaterialTheme.typography.labelLarge, color = Palette.Geo)
                    }
                }
            }
        }
        if (baseMapLabel != null) {
            IconButton(onClick = onBaseMapChange) {
                Icon(Icons.Filled.Layers, baseMapLabel, Modifier.size(21.dp), tint = Palette.Text)
            }
        }
        IconButton(onClick = onExpand) {
            val label = if (expanded) "Закрыть карту" else "Развернуть карту"
            Icon(if (expanded) Icons.Filled.Close else Icons.Filled.ZoomOutMap, label, Modifier.size(21.dp), tint = Palette.Text)
        }
    }
    HorizontalDivider(color = Palette.Outline)
}

/**
 * Карта трека: GPS сплошной, по шагам пунктир, пользовательские метки.
 * me — текущая позиция для кнопки «следовать» (null — кнопки нет, например у прошлого похода).
 * topInset — сколько dp сверху занято панелью поверх карты.
 */
@Composable
internal fun TrackMap(
    track: List<TrackPoint>,
    marks: List<Mark>,
    modifier: Modifier = Modifier,
    me: Pair<Double, Double>? = null,
    topInset: Int = 40,
    onPickPoint: ((Double,Double)->Unit)? = null,
    cursor: HikeMapCursor? = null,
    insideScrollablePage: Boolean = false,
    cameraSession: Pair<String, Long?>? = null,
    onReviewExpand: (() -> Unit)? = null,
    expandedReview: Boolean = false,
    onStopTap: ((Long) -> Unit)? = null,
    sharedBaseMap: MutableState<BaseMap>? = null,
    liveMarker: MapPositionPin? = null,
    goalPlan: HikeGoalPlan = HikeGoalPlan(),
    focusGoal: HikeGoal? = null,
    onFocused: () -> Unit = {},
    bottomOverlayPx: Int = 0,
    reviewOverlay: @Composable BoxScope.() -> Unit = {},
    reviewReadings: @Composable (() -> Unit)? = null,
    ruler: MapRuler? = null,
) {
    val archive = cursor != null && !cursor.liveMap
    var legendHeight by remember { mutableIntStateOf(0) }
    var footerHeight by remember { mutableIntStateOf(0) }
    val reviewInsetPx = with(LocalDensity.current) { reviewMapInset.roundToPx() }
    if (!mapAvailable) {
        if (cursor != null) {
            Column(modifier) {
                // The JVM preview always draws the complete bounds and has no movable camera.
                onReviewExpand?.let { ReviewMapHeader(it, expandedReview, onFit = {}, ruler = ruler) }
                var height by remember { mutableIntStateOf(0) }
                Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { height = it.height }) {
                    val clear = if (archive) reviewInsets(height, reviewInsetPx, legendHeight, footerHeight)
                        else ReviewInsets(0, bottomOverlayPx)
                    ReplayMapPreview(cursor, Modifier.matchParentSize(), liveMarker, clear.bottom, goalPlan, marks, clear.top, ruler)
                    if (archive) {
                        Box(Modifier.fillMaxWidth().onSizeChanged { legendHeight = it.height }, content = reviewOverlay)
                    } else reviewOverlay()
                    if (archive) {
                        // Exercise the same controls as the native map in the offline JVM preview.
                        MapFooter(with(LocalDensity.current) { bottomOverlayPx.toDp() }, reviewReadings,
                            offline = true, unreadable = false, mode = BaseMap.SCHEME, archive = true, hasScheme = false,
                            onHeight = { footerHeight = it })
                    } else if (reviewReadings != null) {
                        Box(Modifier.align(Alignment.BottomCenter)) { reviewReadings() }
                    }
                }
            }
            return
        }
        Box(modifier.border(1.dp, Palette.Outline), contentAlignment = Alignment.Center) {
            Text("[ КАРТА | ${track.size} точек ]", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
        }
        return
    }
    val pickPoint by rememberUpdatedState(onPickPoint)
    val tool by rememberUpdatedState(ruler)
    val chooseStop by rememberUpdatedState(onStopTap)
    val latestCursor by rememberUpdatedState(cursor)
    val hitRadius = with(LocalDensity.current) { 24.dp.toPx() }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember(context, lifecycle, insideScrollablePage) {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    var map by remember(mapView) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(mapView) { mutableStateOf<Style?>(null) }
    val camera = rememberMapFrame(mapView, cameraSession)
    var follow by camera.following
    var mapSize by remember(mapView) { mutableStateOf(IntSize.Zero) }
    val topPx = with(LocalDensity.current) { topInset.dp.roundToPx() }
    val cameraBottomPx = bottomOverlayPx.coerceAtMost((mapSize.height - 2 * reviewInsetPx - 1).coerceAtLeast(0))
    val controlsBottom = with(LocalDensity.current) { bottomOverlayPx.toDp() }
    val frame = if (archive) reviewInsets(mapSize.height, reviewInsetPx, legendHeight, footerHeight)
        else ReviewInsets(0, cameraBottomPx)
    val reviewing = cursor != null
    val replayTime by rememberUpdatedState(cursor?.timeMs)
    val completed = cursor?.completed == true
    val liveMap = cursor?.liveMap == true
    val routeFitPoints = remember(cursor?.route, marks) {
        cursor?.route?.let { route ->
            route.bounds?.let { bounds ->
                listOf(LatLng(bounds.south, bounds.west), LatLng(bounds.north, bounds.east))
            } ?: run {
                route.stops.mapNotNull { it.position?.let { point -> LatLng(point.lat, point.lon) } } +
                    marks.filter { it.hasMapPosition() }.map { LatLng(it.lat!!, it.lon!!) }
            }
        }.orEmpty()
    }
    val reviewFitPoints = remember(routeFitPoints, liveMarker?.point?.lat, liveMarker?.point?.lon, goalPlan.goals) {
        routeFitPoints.ifEmpty {
            listOfNotNull(liveMarker?.point?.let { LatLng(it.lat, it.lon) })
                .ifEmpty { goalPlan.goals.map { LatLng(it.lat, it.lon) } }
        }
    }
    val gradientIndices = cursor?.route?.gradientIndices.orEmpty()

    DisposableEffect(mapView) {
        val binding = MapLifecycleBinding(lifecycle, mapView::onStart, mapView::onResume,
            mapView::onPause, mapView::onStop, mapView::onDestroy)
        if (!binding.closed) mapView.getMapAsync { m ->
            if (binding.closed) return@getMapAsync
            map = m
            m.addOnMapClickListener { point ->
                val measuring = tool
                if (measuring?.active == true) {
                    measuring.tap(point.latitude, point.longitude)
                    return@addOnMapClickListener true
                }
                val replay = latestCursor
                if (chooseStop != null && replay != null) {
                    val tap = m.projection.toScreenLocation(point)
                    val nearest = replay.stopAt(hitRadius) { pin ->
                        val xy = m.projection.toScreenLocation(LatLng(pin.lat, pin.lon))
                        kotlin.math.hypot(xy.x - tap.x, xy.y - tap.y)
                    }
                    if (nearest != null) {
                        chooseStop?.invoke(nearest)
                        return@addOnMapClickListener true
                    }
                }
                val pick=pickPoint
                if(pick!=null) { pick(point.latitude,point.longitude); true } else false
            }
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false
        }
        onDispose {
            mapView.visibility = View.INVISIBLE
            binding.close()
        }
    }

    // Подложка: спутник или схема (офлайн-файлы), без файлов — онлайн-схема
    LaunchedEffect(context) { withContext(Dispatchers.IO) { OfflineMap.refresh(context) } }
    val schemeState by OfflineMap.state(OfflineMap.Kind.SCHEME).collectAsStateWithLifecycle()
    val satelliteState by OfflineMap.state(OfflineMap.Kind.SATELLITE).collectAsStateWithLifecycle()
    val scheme = schemeState as? OfflineMap.State.Ready
    val satellite = satelliteState as? OfflineMap.State.Ready
    val hasSat = remember(satellite) { OfflineMap.available(context, OfflineMap.Kind.SATELLITE) }
    val hasScheme = remember(scheme) { OfflineMap.available(context, OfflineMap.Kind.SCHEME) }
    val localBaseMap = rememberSaveable { mutableStateOf(BaseMap.SCHEME) }
    var mode by (sharedBaseMap ?: localBaseMap)
    val tileClient = remember(mapView, mode != BaseMap.SCHEME) { SatTiles.Client() }
    DisposableEffect(tileClient) { onDispose { tileClient.close() } }
    if (!hasSat) mode = BaseMap.SCHEME
    else if (!hasScheme && mode == BaseMap.HYBRID) mode = BaseMap.SATELLITE
    val offline = mapNeedsTrackOnly(context, mode, hasScheme)
    val noScheme = !hasScheme || schemeState is OfflineMap.State.None
    var unreadable by remember(mode, scheme, satellite) { mutableStateOf(false) }
    LaunchedEffect(map, mode, reviewing, liveMap, scheme, satellite, offline, noScheme) {
        val m = map ?: return@LaunchedEffect
        style = null
        val json = withContext(Dispatchers.IO) {
            try {
                when (mode) {
                    BaseMap.SCHEME -> if (noScheme) null else OfflineMap.styleJson(context)
                    BaseMap.SATELLITE -> OfflineMap.satelliteStyleJson(context, tileUrl = tileClient::urlTemplate)
                    BaseMap.HYBRID -> OfflineMap.satelliteStyleJson(context, hybrid = true, tileUrl = tileClient::urlTemplate)
                }
            } catch (_: java.io.IOException) { null }
        }
        unreadable = json == null && (hasScheme || mode != BaseMap.SCHEME)
        val builder = when {
            json != null -> Style.Builder().fromJson(json)
            offline || unreadable -> Style.Builder().fromJson(TRACK_ONLY_STYLE)
            else -> Style.Builder().fromUri(STYLE_URL)
        }
        publishMapStyle({ callback -> m.setStyle(builder, callback) }) { s ->
            if (m.style !== s) return@publishMapStyle
            if (reviewing && mode == BaseMap.SCHEME) applyReviewBasemap(s)
            setupLayers(s, reviewing, liveMap)
            style = s
        }
    }

    val pins = ruler?.points.orEmpty()
    LaunchedEffect(style, pins) {
        val current = style ?: return@LaunchedEffect
        if (map?.style === current) updateRuler(current, pins)
    }

    // Обновляем слои при новых точках
    LaunchedEffect(style, track, marks, reviewing) {
        val s = style ?: return@LaunchedEffect
        updateLayers(s, track, marks, reviewing)
        if (!reviewing && !camera.fitted && track.any { it.isRoutePoint() }) {
            camera.fitted = true
            fitTrack(map, track, topPx)
        }
    }
    // Wait for the first layout. Scrubbing can change the number of
    // readings, but must not undo the user's manual pan or zoom.
    val ready = !archive || footerHeight > 0
    LaunchedEffect(map, mapSize, reviewFitPoints, reviewInsetPx, cameraBottomPx, ready, camera) {
        if (!ready) return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        if (liveMap && cameraBottomPx == 0) return@LaunchedEffect
        if (mapSize.width <= 2 * reviewInsetPx || mapSize.height <= 2 * reviewInsetPx || reviewFitPoints.isEmpty()) return@LaunchedEffect
        val fitFirstLiveRoute = liveMap && routeFitPoints.isNotEmpty() && !camera.fittedRoute
        if (!completed && camera.fitted && !fitFirstLiveRoute) return@LaunchedEffect
        fitReviewTrack(m, reviewFitPoints, reviewInsetPx, frame)
        camera.fitted = true
        if (routeFitPoints.isNotEmpty()) camera.fittedRoute = true
    }
    LaunchedEffect(style, cursor?.route) {
        val layerStyle = style ?: return@LaunchedEffect
        val source = layerStyle.getSourceAs<GeoJsonSource>("track") ?: return@LaunchedEffect
        val route = cursor?.route ?: return@LaunchedEffect
        val features = withContext(Dispatchers.Default) {
            route.lines.map { line ->
                if (line.estimated) line.asGapFeature()
                else lineFeature(line.points.map { Point.fromLngLat(it.lon, it.lat) },
                    if (line.source == PositionSource.GPS) "gps" else "pdr")
            }
        }
        if (style === layerStyle && layerStyle.isFullyLoaded) source.setGeoJson(FeatureCollection.fromFeatures(features))
    }
    val slots = remember(style) { ReplayGradientSlots() }
    LaunchedEffect(style, cursor?.route, marks, gradientIndices, completed, liveMap) {
        val s = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        if (cursor != null) s.syncReviewGradients(slots, gradientIndices.size)
        val route = cursor?.route ?: return@LaunchedEffect
        // The live screen draws a single frame per track snapshot.
        val timeline = if (liveMap) null else withContext(Dispatchers.Default) { ReplayLayerTimeline(route, marks) }
        var previousTime: Long? = null
        var previousCuts: List<Long>? = null
        // Finish the active frame while retaining the latest requested time for the next frame.
        snapshotFlow { replayTime }.filterNotNull().conflate().collect { timeMs ->
            val cuts = gradientIndices.map { index ->
                val points = route.lines[index].points
                timeMs.coerceIn(points.first().tsMs, points.last().tsMs)
            }
            val changes = timeline?.changes(previousTime, timeMs) ?: ReplayChanges.ALL
            if (cuts != previousCuts || changes != ReplayChanges.NONE) {
                updateReviewLayers(s, HikeMapCursor(route, timeMs, completed, liveMap), marks,
                    gradientIndices, cuts, previousCuts, changes)
            }
            previousTime = timeMs
            previousCuts = cuts
        }
    }
    LaunchedEffect(style, liveMarker) {
        val source = style?.getSourceAs<GeoJsonSource>("live-position") ?: return@LaunchedEffect
        val feature = liveMarker?.let { (point, kind) ->
            Feature.fromGeometry(Point.fromLngLat(point.lon, point.lat)).apply {
                addStringProperty("icon", kind.image)
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(feature)))
    }
    LaunchedEffect(style, goalPlan) {
        val source = style?.getSourceAs<GeoJsonSource>("hike-goals") ?: return@LaunchedEffect
        val activeId = goalPlan.activeId
        val features = goalPlan.goals.map { goal ->
            val active = goal.id == activeId
            Feature.fromGeometry(Point.fromLngLat(goal.lon, goal.lat)).apply {
                addStringProperty("icon", goalIconName(goal.icon, active))
                addBooleanProperty("active", active)
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }
    LaunchedEffect(map, focusGoal, cameraBottomPx, onPickPoint != null) {
        if (onPickPoint != null) follow = false
        val point = focusGoal ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        if (cameraBottomPx == 0) return@LaunchedEffect
        follow = false
        m.animateCamera(centerMapPosition(LatLng(point.lat, point.lon), 15.5, cameraBottomPx), 400)
        onFocused()
    }
    // Следование за позицией
    val measuring = ruler?.active == true
    LaunchedEffect(map, follow, me, cameraBottomPx, measuring) {
        if (!measuring && follow && me != null) {
            map?.animateCamera(centerMapPosition(LatLng(me.first, me.second), 15.5, cameraBottomPx), 400)
        }
    }

    val changeBaseMap: () -> Unit = {
        mode = when (mode) {
            BaseMap.SCHEME -> BaseMap.SATELLITE
            BaseMap.SATELLITE -> if (hasScheme) BaseMap.HYBRID else BaseMap.SCHEME
            BaseMap.HYBRID -> BaseMap.SCHEME
        }
    }
    val fit: () -> Unit = {
        follow = false
        if (reviewing) map?.let { fitReviewTrack(it, reviewFitPoints, reviewInsetPx, frame) }
        else fitTrack(map, track, topPx)
    }
    Column(modifier) {
        onReviewExpand?.let {
            ReviewMapHeader(it, expandedReview, fit, if (hasSat) "Подложка: ${mode.title}" else null, changeBaseMap, ruler)
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(reviewMapGround)) {
            key(mapView) {
                AndroidView(
                    factory = { viewContext ->
                        if (insideScrollablePage) TrackMapTouchContainer(viewContext, mapView) else mapView
                    },
                    modifier = Modifier.fillMaxSize().onSizeChanged { mapSize = it },
                )
            }
            if (archive) {
                Box(Modifier.fillMaxWidth().onSizeChanged { legendHeight = it.height }, content = reviewOverlay)
            } else reviewOverlay()
            Column(
                Modifier.align(Alignment.BottomEnd).padding(bottom = controlsBottom).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasSat && onReviewExpand == null) {
                    SmallFloatingActionButton(
                        onClick = changeBaseMap,
                        containerColor = if (mode != BaseMap.SCHEME) Palette.Geo else Palette.SurfaceHigh,
                        contentColor = if (mode != BaseMap.SCHEME) Palette.Bg else Palette.Text,
                    ) { Icon(if (mode == BaseMap.HYBRID) Icons.Filled.Layers else Icons.Filled.Satellite, "Подложка: ${mode.title}") }
                }
                if (onReviewExpand == null) {
                    SmallFloatingActionButton(onClick = fit, containerColor = Palette.SurfaceHigh, contentColor = Palette.Text) {
                        Icon(Icons.Filled.ZoomOutMap, "Весь трек")
                    }
                }
                if (me != null && !measuring) {
                    SmallFloatingActionButton(
                        onClick = { follow = !follow },
                        containerColor = if (follow) Palette.Geo else Palette.SurfaceHigh,
                        contentColor = if (follow) Palette.Bg else Palette.Text,
                    ) { Icon(Icons.Filled.MyLocation, "Следовать") }
                }
            }
            val attachedMap = map
            MapFooter(controlsBottom, reviewReadings, offline, unreadable, mode, archive, hasScheme,
                onHeight = { footerHeight = it },
                onSources = attachedMap?.let { current ->
                    { AttributionDialogManager(context, current).onClick(mapView) }
                },
            )
        }
    }
}

@Composable
private fun BoxScope.MapFooter(
    controlsBottom: androidx.compose.ui.unit.Dp,
    reviewReadings: @Composable (() -> Unit)?,
    offline: Boolean,
    unreadable: Boolean,
    mode: BaseMap,
    archive: Boolean,
    hasScheme: Boolean,
    onHeight: (Int) -> Unit,
    onSources: (() -> Unit)? = null,
) {
    var chooseFile by remember { mutableStateOf(false) }
    if (chooseFile) HikeConfirmationSheet({ chooseFile = false }) {
        OfflineMapsPanel()
        TextButton(onClick = { chooseFile = false }, modifier = Modifier.fillMaxWidth()) { Text("К карте") }
    }
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .onSizeChanged { onHeight(it.height) }.padding(bottom = controlsBottom),
    ) {
        if (reviewReadings != null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { reviewReadings() }
        }
        Row(
            Modifier.padding(start = 8.dp, end = 72.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (offline || unreadable) {
                CompactHikeButton(
                    if (unreadable) "Ошибка слоя" else "Файл карты",
                    Icons.Filled.Layers, if (unreadable) Palette.Warn else Palette.Geo,
                    enabled = true, narrow = true, modifier = Modifier.padding(bottom = 4.dp),
                ) { chooseFile = true }
            } else Text(
                when {
                    mode != BaseMap.SCHEME -> "${mode.title} · офлайн"
                    archive -> "© OpenStreetMap"
                    hasScheme -> "© OpenStreetMap · офлайн"
                    else -> "© OpenStreetMap · онлайн"
                },
                fontSize = 10.sp, color = Palette.TextDim,
            )
            if (onSources != null && !offline && !unreadable) {
                IconButton(onClick = onSources) {
                    Icon(Icons.Outlined.Info, "Источники карты", Modifier.size(18.dp), tint = Palette.TextDim)
                }
            }
        }
    }
}

internal class TrackMapTouchContainer(context: Context, content: View) : FrameLayout(context) {
    init {
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val startsOnMap = event.actionMasked == MotionEvent.ACTION_DOWN
        if (startsOnMap) {
            // AndroidView forwards this to Compose before the page receives the first move.
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.dispatchTouchEvent(event) || startsOnMap
    }
}

private fun hex(c: androidx.compose.ui.graphics.Color) = String.format("#%06X", 0xFFFFFF and c.toArgb())

private fun setupLayers(s: Style, reviewing: Boolean, liveMap: Boolean) {
    s.addSource(GeoJsonSource("track"))
    s.addSource(GeoJsonSource("marks"))
    s.addSource(GeoJsonSource("me"))
    s.addSource(GeoJsonSource("starts"))
    s.addLayer(CircleLayer("start-points","starts").withProperties(
        PropertyFactory.circleColor(hex(Palette.Pdr)),PropertyFactory.circleRadius(8f),
        PropertyFactory.circleStrokeColor("#FFFFFF"),PropertyFactory.circleStrokeWidth(2f)))

    s.addLayer(
        LineLayer("track-gps", "track").withProperties(
            PropertyFactory.lineColor(hex(if (reviewing) Palette.TextFaint else Palette.Geo)),
            PropertyFactory.lineOpacity(if (reviewing) 0.38f else 1f),
            PropertyFactory.lineWidth(if (reviewing) reviewRouteWidth(PositionSource.GPS).value else 4f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ).apply { setFilter(Expression.eq(Expression.get("src"), "gps")) }
    )
    if (reviewing) setupReviewLayers(s, liveMap)
    s.addLayer(
        LineLayer("track-pdr", "track").withProperties(
            PropertyFactory.lineColor(hex(if (reviewing) Palette.TextFaint else Palette.Pdr)),
            PropertyFactory.lineOpacity(if (reviewing) 0.38f else 1f),
            PropertyFactory.lineWidth(if (reviewing) reviewRouteWidth(PositionSource.PDR).value else 3f),
            PropertyFactory.lineDasharray(arrayOf(1.5f, 1.5f)),
        ).apply { setFilter(Expression.eq(Expression.get("src"), "pdr")) }
    )
    for (pin in MapMarkIcon.entries) s.addImage(pin.image, pin.bitmap())
    s.addLayer(SymbolLayer("marks-pts", "marks").withProperties(
        PropertyFactory.iconImage(Expression.get("icon")),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
    ))
    s.addLayer(
        SymbolLayer("marks-labels", "marks").withProperties(
            PropertyFactory.textField(Expression.get("label")),
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(11f),
            PropertyFactory.textColor("#E9EDF0"),
            PropertyFactory.textHaloColor("#0D1013"),
            PropertyFactory.textHaloWidth(1.5f),
            PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
        )
    )
    s.addLayer(
        CircleLayer("me-halo", "me").withProperties(
            PropertyFactory.circleColor(hex(Palette.Geo)),
            PropertyFactory.circleRadius(16f),
            PropertyFactory.circleOpacity(0.2f),
        )
    )
    s.addLayer(
        CircleLayer("me-dot", "me").withProperties(
            PropertyFactory.circleColor(hex(Palette.Geo)),
            PropertyFactory.circleRadius(7f),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(2.5f),
        )
    )
}

/** Режем трек на отрезки по источнику позиции: GPS — сплошной, по шагам — пунктир. */
private fun updateLayers(s: Style, track: List<TrackPoint>, marks: List<Mark>, reviewing: Boolean) {
    if (!reviewing) {
        val segments = routeSegments(track).map { segment ->
            lineFeature(segment.points.map { Point.fromLngLat(it.lon, it.lat) },
                if (segment.source == PositionSource.GPS) "gps" else "pdr")
        }
        s.getSourceAs<GeoJsonSource>("track")?.setGeoJson(FeatureCollection.fromFeatures(segments))
    }

    if (reviewing) return
    s.getSourceAs<GeoJsonSource>("marks")?.setGeoJson(FeatureCollection.fromFeatures(markFeatures(marks)))

    s.getSourceAs<GeoJsonSource>("starts")?.setGeoJson(FeatureCollection.fromFeatures(
        track.filter { it.src==PositionSource.START&&it.isRoutePoint() }.map { Feature.fromGeometry(Point.fromLngLat(it.lon,it.lat)) }))
    val me = correctedRoute(track).lastOrNull { it.isRoutePoint() }
    val positionColor=hex(if(me?.src==PositionSource.START) Palette.Pdr else Palette.Geo)
    s.getLayerAs<CircleLayer>("me-dot")?.setProperties(PropertyFactory.circleColor(positionColor))
    s.getLayerAs<CircleLayer>("me-halo")?.setProperties(PropertyFactory.circleColor(positionColor))
    s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(FeatureCollection.fromFeatures(
        me?.let { listOf(Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat))) } ?: emptyList()))
}

internal fun Mark.hasMapPosition() = canNavigate

private fun markFeatures(marks: List<Mark>) = marks.mapNotNull { m ->
    if (m.lat == null || m.lon == null || !m.hasMapPosition()) return@mapNotNull null
    Feature.fromGeometry(Point.fromLngLat(m.lon, m.lat)).apply {
        addStringProperty("icon", m.pinIcon().image)
        addStringProperty("label", if (m.text.isNotBlank()) m.text else m.type.title)
    }
}

// Keep the request inside LaunchedEffect. MapLibre can still call the old listener
// while the replacement JSON is read on a worker or when this view is leaving.
internal suspend fun publishMapStyle(load: (Style.OnStyleLoaded) -> Unit, publish: (Style) -> Unit) {
    val result = kotlinx.coroutines.suspendCancellableCoroutine<Style> { continuation ->
        load { loaded ->
            if (continuation.isActive) continuation.resumeWith(Result.success(loaded))
        }
    }
    if (result.isFullyLoaded) publish(result)
}

private fun applyReviewBasemap(style: Style) {
    style.getLayerAs<BackgroundLayer>("background")?.setProperties(PropertyFactory.backgroundColor(hex(reviewMapGround)))
    for (id in listOf("earth", "landuse_residential")) {
        style.getLayerAs<FillLayer>(id)?.setProperties(PropertyFactory.fillColor(hex(reviewMapGround)))
    }
    style.getLayerAs<FillLayer>("landcover_wood")?.setProperties(
        PropertyFactory.fillColor("#192D28"), PropertyFactory.fillPattern(""), PropertyFactory.fillOpacity(0.9f),
    )
    for (id in listOf("landuse_park", "landuse_urban_green")) {
        style.getLayerAs<FillLayer>(id)?.setProperties(PropertyFactory.fillColor("#192D28"))
    }
    style.getLayerAs<FillLayer>("water")?.setProperties(PropertyFactory.fillColor("#112B43"))
    for (id in listOf("waterway", "water_stream", "water_river")) {
        style.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineColor("#18384D"))
    }
    for (id in listOf("highway_path", "highway_minor", "highway_major_subtle", "roads_other", "roads_minor", "roads_minor_service")) {
        style.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineColor("#33434B"))
    }
    for (id in listOf("highway_major_casing", "highway_motorway_casing", "roads_major", "roads_highway")) {
        style.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineColor("#46565D"))
    }
}

internal fun reviewSpeedColor(speedKmh: Double): Color {
    val slow = Color(0xFF3D83F5)
    val moderate = Color(0xFF3CE8D5)
    val fast = Color(0xFF8BF46D)
    return if (speedKmh <= 4) lerp(slow, moderate, ((speedKmh - 2) / 2).toFloat().coerceIn(0f, 1f))
    else lerp(moderate, fast, ((speedKmh - 4) / 2).toFloat().coerceIn(0f, 1f))
}

internal enum class ReviewPin(
    val image: String,
    val sizeDp: Int = 20,
    val anchorX: Float = 0.5f,
    val anchorY: Float = 0.5f,
) {
    START("review-start"),
    LATEST("review-latest"),
    LAST_KNOWN("review-last-known", 24),
    FINISH("review-finish", 28, anchorX = 0.175f, anchorY = 0.9f),
    STOP("review-stop", 22),
}

internal fun reviewPinBitmap(pin: ReviewPin): Bitmap {
    val scale = 4
    val pixels = pin.sizeDp * scale
    // MapLibre uses bitmap density to keep the logical symbol size.
    val icon = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888).apply { density = 160 * scale }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    android.graphics.Canvas(icon).apply {
        val drawingScale = pixels / 20f
        scale(drawingScale, drawingScale)
        when (pin) {
            ReviewPin.START -> {
                paint.color = reviewMapGround.toArgb()
                drawCircle(10f, 10f, 5f, paint)
                paint.color = Palette.Geo.toArgb()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.5f
                drawCircle(10f, 10f, 5f, paint)
            }
            ReviewPin.LATEST -> {
                paint.color = reviewMapGround.toArgb()
                drawCircle(10f, 10f, 6f, paint)
                paint.color = Palette.Geo.toArgb()
                drawCircle(10f, 10f, 4f, paint)
            }
            ReviewPin.LAST_KNOWN -> {
                paint.color = reviewMapGround.toArgb()
                drawCircle(10f, 10f, 8f, paint)
                paint.color = Palette.Warn.toArgb()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                drawCircle(10f, 10f, 6f, paint)
            }
            ReviewPin.FINISH -> {
                val flag = android.graphics.Path().apply {
                    moveTo(4.6f, 3.5f)
                    lineTo(17.5f, 3.5f)
                    lineTo(13.5f, 7.7f)
                    lineTo(17.5f, 11.9f)
                    lineTo(4.6f, 11.9f)
                    close()
                }
                val poleX = ReviewPin.FINISH.anchorX * 20f
                val poleBottom = ReviewPin.FINISH.anchorY * 20f
                paint.color = reviewMapGround.toArgb()
                paint.style = Paint.Style.STROKE
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = 2.5f
                drawPath(flag, paint)
                drawLine(poleX, 2.7f, poleX, poleBottom, paint)
                paint.color = Color(0xFFD8F1FF).toArgb()
                paint.style = Paint.Style.FILL
                drawPath(flag, paint)
                paint.strokeWidth = 1.3f
                drawLine(poleX, 2.7f, poleX, poleBottom, paint)
            }
            ReviewPin.STOP -> {
                val tent = android.graphics.Path().apply {
                    moveTo(6.6f, 4.5f); lineTo(13.4f, 4.5f)
                    lineTo(18f, 15.4f); lineTo(2f, 15.4f); close()
                }
                paint.color = reviewMapGround.toArgb()
                paint.style = Paint.Style.STROKE
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeWidth = 2.5f
                drawPath(tent, paint)
                paint.style = Paint.Style.FILL
                paint.color = Color(0xFFFFAD18).toArgb()
                drawPath(tent, paint)
                paint.color = reviewMapGround.toArgb()
                drawPath(android.graphics.Path().apply {
                    moveTo(10f, 8f); lineTo(13f, 14.4f); lineTo(7f, 14.4f); close()
                }, paint)
            }
        }
    }
    return icon
}

private fun setupReviewLayers(s: Style, liveMap: Boolean) {
    s.addSource(GeoJsonSource("review-route"))
    s.addSource(GeoJsonSource("review-stops"))
    val color = Expression.toColor(Expression.get("color"))
    val gap = Expression.eq(Expression.get("src"), "gap")
    val mutedGap = reviewGapLayer("track-gap", "track").withProperties(
        PropertyFactory.lineColor(hex(Palette.TextFaint)), PropertyFactory.lineOpacity(0.38f),
    ).apply { setFilter(gap) }
    val visibleGap = reviewGapLayer("review-gap", "review-route").withProperties(
        PropertyFactory.lineColor(color),
    ).apply { setFilter(gap) }
    s.addLayer(mutedGap)
    s.addLayer(visibleGap)
    s.addLayer(LineLayer("review-gps", "review-route").withProperties(
        PropertyFactory.lineColor(color), PropertyFactory.lineWidth(reviewRouteWidth(PositionSource.GPS).value),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ).apply { setFilter(Expression.eq(Expression.get("src"), "gps")) })
    s.addLayer(LineLayer("review-pdr", "review-route").withProperties(
        PropertyFactory.lineColor(color), PropertyFactory.lineWidth(reviewRouteWidth(PositionSource.PDR).value),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ).apply { setFilter(Expression.eq(Expression.get("src"), "pdr")) })

    for (pin in ReviewPin.entries) s.addImage(pin.image, reviewPinBitmap(pin))
    val finish = ReviewPin.FINISH
    val isFinish = Expression.eq(Expression.get("icon"), finish.image)
    s.addLayer(SymbolLayer("review-stop-pins", "review-stops").withProperties(
        PropertyFactory.iconImage(Expression.get("icon")), PropertyFactory.iconAllowOverlap(true),
    ).apply { setFilter(Expression.neq(Expression.get("icon"), finish.image)) })
    s.addLayer(SymbolLayer("review-finish-pin", "review-stops").withProperties(
        PropertyFactory.iconImage(finish.image), PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconOffset(arrayOf((0.5f - finish.anchorX) * finish.sizeDp, (0.5f - finish.anchorY) * finish.sizeDp)),
    ).apply { setFilter(isFinish) })
    if (liveMap) {
        s.addSource(GeoJsonSource("hike-goals"))
        for (active in listOf(false, true)) {
            for (icon in GoalIcon.entries) s.addImage(goalIconName(icon, active), goalIconBitmap(icon, active))
            s.addLayer(SymbolLayer("hike-goals-$active", "hike-goals").withProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ).apply { setFilter(Expression.eq(Expression.get("active"), active)) })
        }
        s.addSource(GeoJsonSource("live-position"))
        s.addLayer(SymbolLayer("live-position-pin", "live-position").withProperties(
            PropertyFactory.iconImage(Expression.get("icon")), PropertyFactory.iconAllowOverlap(true),
        ))
    }
}

// Keep the basemap intact when the track gains a segment after GPS recovery.
// New layers belong to this Style only. Empty the obsolete slots after a shorter
// snapshot and reuse them if the next track grows again (at most 64 layers).
internal class ReplayGradientSlots {
    private var installed = 0
    private var visible = 0

    fun sync(count: Int, install: (Int) -> Unit, hide: (Int) -> Unit) {
        for (i in installed until count) install(i)
        for (i in count until visible) hide(i)
        installed = maxOf(installed, count)
        visible = count
    }
}

private fun Style.syncReviewGradients(slots: ReplayGradientSlots, count: Int) {
    slots.sync(count, install = { i ->
        val id = "review-gradient-$i"
        addSource(GeoJsonSource(id, GeoJsonOptions().withLineMetrics(true)))
        addLayerBelow(LineLayer(id, id).withProperties(
            PropertyFactory.lineWidth(reviewRouteWidth(PositionSource.GPS).value),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ), "review-stop-pins")
    }, hide = { i ->
        getSourceAs<GeoJsonSource>("review-gradient-$i")?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
    })
}

private fun reviewGapLayer(id: String, source: String) = LineLayer(id, source).withProperties(
    PropertyFactory.lineWidth(reviewRouteWidth(PositionSource.NONE).value),
    PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
)

private fun ReplayLine.asGapFeature(): Feature = lineFeature(
    points.map { Point.fromLngLat(it.lon, it.lat) }, "gap",
).apply { addStringProperty("color", hex(reviewSpeedColor(points.first().speedKmh))) }

private data class ReviewGradient(val feature: Feature, val color: Expression, val width: Float)

private data class ReviewLayers(
    val gradients: Map<Int, ReviewGradient?>,
    // null keeps the previous source, an empty list clears it.
    val overflow: List<Feature>?,
    val pins: List<Feature>?,
    val marks: List<Feature>?,
)

private suspend fun updateReviewLayers(
    s: Style, cursor: HikeMapCursor, marks: List<Mark>, gradientIndices: List<Int>,
    cuts: List<Long>, previousCuts: List<Long>?, changes: ReplayChanges,
) {
    val layers = withContext(Dispatchers.Default) {
        fun pin(point: ReplayPoint, kind: ReviewPin) = Feature.fromGeometry(Point.fromLngLat(point.lon, point.lat)).apply {
            addStringProperty("icon", kind.image)
        }
        val gradients = buildMap {
            gradientIndices.forEachIndexed { slot, index ->
                if (previousCuts?.get(slot) == cuts[slot]) return@forEachIndexed
                val line = cursor.route.lines[index].until(cuts[slot])
                put(slot, line?.let {
                    val stops = it.gradientStops().map { (progress, speed) -> Expression.stop(progress, hex(reviewSpeedColor(speed))) }
                    val ramp = Expression.interpolate(Expression.linear(), Expression.lineProgress(), *stops.toTypedArray())
                    val feature = Feature.fromGeometry(LineString.fromLngLats(it.points.map { point -> Point.fromLngLat(point.lon, point.lat) }))
                    ReviewGradient(feature, ramp, reviewRouteWidth(it.source).value)
                })
            }
        }
        // A bounded layer count keeps highly fragmented tracks usable. Extra fragments sample the same color scale.
        val overflow = if (!changes.overflow) null else buildList<Feature> {
            val selected = gradientIndices.toHashSet()
            for ((index, original) in cursor.route.lines.withIndex()) {
                if (index in selected) continue
                val visible = original.until(cursor.timeMs) ?: continue
                if (visible.estimated) {
                    add(visible.asGapFeature())
                    continue
                }
                val line = visible
                val source = if (line.source == PositionSource.GPS) "gps" else "pdr"
                for (i in 1 until line.points.size) {
                    val from = line.points[i - 1]
                    val to = line.points[i]
                    val parts = ceil(abs(to.speedKmh - from.speedKmh) * 6).toInt().coerceIn(1, 24)
                    var a = from
                    for (step in 1..parts) {
                        val b = if (step == parts) to else from.interpolate(to, step.toDouble() / parts)
                        add(lineFeature(listOf(Point.fromLngLat(a.lon, a.lat), Point.fromLngLat(b.lon, b.lat)), source).apply {
                            addStringProperty("color", hex(reviewSpeedColor((a.speedKmh + b.speedKmh) / 2)))
                        })
                        a = b
                    }
                }
            }
        }
        val pins = if (!changes.pins) null else buildList<Feature> {
            cursor.route.stops.filter { it.startMs <= cursor.timeMs }.forEach { stop ->
                stop.position?.let { add(pin(ReplayPoint(stop.startMs, it.lat, it.lon), ReviewPin.STOP)) }
            }
            cursor.route.startPoint?.takeIf { it.tsMs <= cursor.timeMs }?.let { add(pin(it, ReviewPin.START)) }
            if (!cursor.liveMap) cursor.route.endPoint?.takeIf { it.tsMs <= cursor.timeMs }?.let { add(pin(it, cursor.endPin)) }
        }
        val visibleMarks = if (changes.marks) markFeatures(marks.filter { it.tsUtcMs <= cursor.timeMs }) else null
        ReviewLayers(gradients, overflow, pins, visibleMarks)
    }
    // setStyle clears the previous Style even while its final frame is in flight.
    if (!s.isFullyLoaded) return
    for ((i, gradient) in layers.gradients) {
        val id = "review-gradient-$i"
        if (gradient != null) s.getLayerAs<LineLayer>(id)?.setProperties(
            PropertyFactory.lineGradient(gradient.color), PropertyFactory.lineWidth(gradient.width),
        )
        s.getSourceAs<GeoJsonSource>(id)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(gradient?.feature)))
    }
    layers.overflow?.let { s.getSourceAs<GeoJsonSource>("review-route")?.setGeoJson(FeatureCollection.fromFeatures(it)) }
    layers.pins?.let { s.getSourceAs<GeoJsonSource>("review-stops")?.setGeoJson(FeatureCollection.fromFeatures(it)) }
    layers.marks?.let { s.getSourceAs<GeoJsonSource>("marks")?.setGeoJson(FeatureCollection.fromFeatures(it)) }
}

private fun lineFeature(pts: List<Point>, src: String) =
    Feature.fromGeometry(LineString.fromLngLats(pts)).apply { addStringProperty("src", src) }

private fun fitTrack(map: MapLibreMap?, track: List<TrackPoint>, top: Int) {
    val pts = correctedRoute(track).filter { it.isRoutePoint() }.map { LatLng(it.lat, it.lon) }
    fitPoints(map, pts, top)
}

private fun centerMapPosition(point: LatLng, zoom: Double, bottom: Int, top: Int = 0) =
    CameraUpdateFactory.newCameraPosition(
        CameraPosition.Builder().target(point).zoom(zoom).padding(0.0, top.toDouble(), 0.0, bottom.toDouble()).build(),
    )

private fun fitReviewTrack(map: MapLibreMap, points: List<LatLng>, inset: Int, clear: ReviewInsets) {
    reviewFrameUpdate(points, inset, clear.bottom, clear.top)?.let { map.moveCamera(it) }
}

internal fun reviewFrameUpdate(points: List<LatLng>, inset: Int, bottom: Int, top: Int = 0): CameraUpdate? {
    val first = points.firstOrNull() ?: return null
    if (points.all { it == first }) return centerMapPosition(first, 14.0, bottom, top)
    val bounds = LatLngBounds.Builder().includes(points).build()
    return CameraUpdateFactory.newLatLngBounds(bounds, inset, inset + top, inset, inset + bottom)
}

private fun fitPoints(map: MapLibreMap?, pts: List<LatLng>, top: Int) {
    map ?: return
    if (pts.isEmpty()) return
    if (pts.size == 1 || pts.all { it == pts.first() }) {
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(pts.first(), 14.0), 500)
        return
    }
    val bounds = LatLngBounds.Builder().includes(pts).build()
    // Сверху место под панель сводки
    map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 60, top + 60, 120, 60), 500)
}

fun markColor(t: MarkType) = when (t) {
    MarkType.MARK -> Palette.Geo
    MarkType.ENTER -> Palette.Cold
    MarkType.FOUND -> Palette.Good
    MarkType.GUARD -> Palette.Bad
    MarkType.INTERESTING -> Palette.Warn
    MarkType.SYNC -> Palette.Sunset
    MarkType.TEXT -> Palette.Text
}
