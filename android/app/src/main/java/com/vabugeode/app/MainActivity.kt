package com.vabugeode.app

import android.os.Bundle
import com.vabugeode.app.ui.lab.*
import androidx.compose.material.icons.filled.Science
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import com.vabugeode.app.ui.screens.LocalImprintProgress
import com.vabugeode.app.ui.screens.LocalSkipFinish
import com.vabugeode.app.ui.components.quietClick
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.currentStateAsState
import com.vabugeode.app.ui.screens.autoReview
import androidx.compose.ui.graphics.graphicsLayer
import com.vabugeode.app.ui.components.pocketLogoSize
import com.vabugeode.app.ui.screens.PocketLogo
import com.vabugeode.app.ui.screens.FinishStage
import com.vabugeode.app.ui.screens.FirmwareUpdates
import com.vabugeode.app.ui.screens.LocalFinishStage
import com.vabugeode.app.ui.screens.LocalFinishScope
import com.vabugeode.app.ui.screens.LocalFinished
import com.vabugeode.app.ui.screens.companionVisible
import com.vabugeode.app.ui.screens.finishMotion
import com.vabugeode.app.protocol.HikeStateMsg
import kotlinx.coroutines.flow.first
import com.vabugeode.app.ui.screens.ExpeditionCues
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import com.vabugeode.app.ui.components.DeviceNotices
import com.vabugeode.app.ui.components.DeviceMessageQueue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import com.vabugeode.app.data.switchValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vabugeode.app.data.Source
import com.vabugeode.app.data.TransferStage
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.GadgetIssue
import com.vabugeode.app.ui.rememberGadgetIssues
import com.vabugeode.app.ui.components.ConnectionIndicator
import com.vabugeode.app.ui.components.HeaderLabel
import com.vabugeode.app.ui.components.fittedLabel
import com.vabugeode.app.ui.components.LocalAppPermissions
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.Logo
import com.vabugeode.app.ui.components.rememberAppPermissions
import com.vabugeode.app.ui.screens.ChartsScreen
import com.vabugeode.app.ui.screens.DeviceScreen
import com.vabugeode.app.ui.screens.FirstConnectionScreen
import com.vabugeode.app.ui.screens.HomeScreen
import com.vabugeode.app.ui.screens.Metric
import com.vabugeode.app.ui.screens.MapScreen
import com.vabugeode.app.ui.screens.HikesScreen
import com.vabugeode.app.ui.screens.SettingsScreen
import com.vabugeode.app.ui.screens.SettingsPage
import com.vabugeode.app.ui.screens.MapTool
import com.vabugeode.app.ui.screens.AchievementsScreen
import com.vabugeode.app.ui.theme.Palette
import com.vabugeode.app.ui.theme.VabuTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var achievementRequest by mutableStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Palette.Bg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(Palette.Bg.toArgb()),
        )
        // A recreated activity restores the screen chosen after the notification was opened.
        if (savedInstanceState == null && intent.getBooleanExtra("achievements", false)) achievementRequest++
        if (BuildConfig.INTERFACE_LAB) prepareLab(application)
        setContent {
            VabuTheme {
                if (BuildConfig.INTERFACE_LAB) LabHost { App(openAchievements = achievementRequest) }
                else App(openAchievements = achievementRequest)
            }
        }
    }
    override fun onNewIntent(intent:android.content.Intent){
        super.onNewIntent(intent)
        if(intent.getBooleanExtra("achievements",false))achievementRequest++
    }
}

private enum class Tab(val title: String, val icon: ImageVector) {
    HOME("Главная", Icons.Filled.Home),
    MAP("Карта", Icons.Filled.Map),
    CHARTS("Графики", Icons.AutoMirrored.Filled.ShowChart),
    HIKES("Походы", Icons.Filled.Hiking),
    DEVICE("Устройство", Icons.Filled.Memory),
}

@Composable
internal fun App(vm: AppViewModel = viewModel(), openAchievements:Int=0) {
    val lab = LocalLab.current
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var openHikeId by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var settingsPage by rememberSaveable(settings) { mutableStateOf<SettingsPage?>(null) }
    val settingsSearch = rememberSaveable(settings) { mutableStateOf("") }
    var fromDeparture by rememberSaveable(settings) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val messages = remember(scope) { DeviceMessageQueue(scope) }
    val snackbar = messages.host
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val source by vm.link.source.collectAsStateWithLifecycle()
    val selectedId by vm.link.selectedId.collectAsStateWithLifecycle()
    val hikeStart by vm.repo.hikeStartMs.collectAsStateWithLifecycle()
    // A map opened from search is a child of that search. Closing it keeps
    // the original tab and query, without automatically starting a hike.
    val mapToolSaver = remember(source, selectedId, hikeStart) {
        val owner = listOf(source.name, selectedId.orEmpty(), hikeStart.toString())
        listSaver<MapTool?, String>(
            save = { tool -> if (tool == null) emptyList() else owner + tool.name },
            restore = { fields ->
                if (fields.dropLast(1) != owner) null else MapTool.entries.firstOrNull { it.name == fields.last() }
            },
        )
    }
    var mapTool by rememberSaveable(settings, source, selectedId, hikeStart, stateSaver = mapToolSaver) {
        mutableStateOf<MapTool?>(null)
    }
    fun backFromSettings() {
        if (mapTool != null) {
            mapTool = null
            return
        }
        when {
            settingsPage == SettingsPage.GUIDE -> settingsPage = SettingsPage.WATCH
            fromDeparture -> {
                fromDeparture = false
                settingsPage = SettingsPage.DEPARTURE
            }
            settingsPage != null -> settingsPage = null
            settingsSearch.value.isNotEmpty() -> settingsSearch.value = ""
            else -> settings = false
        }
    }
    var achievements by rememberSaveable {mutableStateOf(openAchievements>0)}
    LaunchedEffect(openAchievements){if(openAchievements>0)achievements=true}
    var metric by rememberSaveable(source, selectedId, hikeStart) { mutableStateOf(Metric.TEMP) }
    val tabs = rememberSaveableStateHolder()
    val history = rememberLazyListState()
    var chartRequest by rememberSaveable { mutableIntStateOf(0) }
    val firstConnectionPending by vm.link.firstConnectionPending.collectAsStateWithLifecycle()
    val firstConnection = source == Source.GADGET && (selectedId == null || firstConnectionPending)
    // Keep the scene mounted while the selected transport changes and live data arrives.
    var intro by rememberSaveable { mutableStateOf(firstConnection) }
    LaunchedEffect(source, selectedId) {
        if (source == Source.GADGET && selectedId == null) intro = true
    }
    val issues = rememberGadgetIssues(vm.repo)
    val gadgetIssue = issues.firstOrNull()
    val gadgetColor = if (link == LinkState.CONNECTED && fresh) gadgetIssue?.color ?: Palette.Good else null
    var gadgetRequest by rememberSaveable { mutableIntStateOf(0) }
    val localArchive = tab == Tab.HIKES && source == Source.GADGET && selectedId == null
    androidx.compose.runtime.SideEffect { vm.link.setLocalArchive(localArchive) }
    // Keep the first view of the switch clear of the system permission dialog.
    var pairingStarted by rememberSaveable { mutableStateOf(false) }
    val permissions = rememberAppPermissions(requestInitial = lab == null && (selectedId != null || source != Source.GADGET || pairingStarted)) {
        vm.link.restartScan()
        vm.refreshWatch()
    }

    fun toast(text: String) = messages.show(text)
    LaunchedEffect(vm) { vm.repo.notices.collect { toast(it) } }
    LaunchedEffect(vm) { vm.achievementNotices.collect { messages.show(it, badge = true) } }

    // One observer per ViewModel, registered once per Android lifecycle. LifecycleRegistry
    // removes it at DESTROY. Replacing a composition must never stop a visible window.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) { lifecycle.addObserver(vm.windowObserver) }

    // Первая загрузка может завершиться ещё на экране подключения.
    // Нет ключа — событие не приходило, false — ждём открытия, true — уже показали.
    val context = LocalContext.current.applicationContext
    val reviews = remember(context) { context.getSharedPreferences("finish-reviews", 0) }
    // Only an explicit pending flag may launch the first-open animation.
    // Unknown/corrupt values never prevent opening the hike itself.
    fun pending(id: String) = !reviews.switchValue(id, true)
    var arrivals by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(vm.repo) {
        vm.repo.archiveArrivals.collect { batch ->
            val ids = batch.map { (device, hike) -> "$device|$hike" }.distinct()
                .filterNot { reviews.contains(it) }
            if (ids.isNotEmpty()) {
                reviews.edit().apply { ids.forEach { putBoolean(it, false) } }.apply()
                arrivals = arrivals + ids
            }
        }
    }

    var justPaired by remember { mutableStateOf(false) }
    if (source == Source.GADGET && (intro || selectedId == null) &&
        !settings && !achievements && tab == Tab.HOME) {
        FirstConnectionScreen(vm, permissions, onStartPairing = { pairingStarted = true }, onArchive = {
            openHikeId = null
            tab = Tab.HIKES
        }) {
            justPaired = true
            intro = false
        }
        return
    }

    // Transport-keyed navigation state must not recreate the connection scene
    // when the first selection changes from no source to a device.
    val chartState = key(source, selectedId, hikeStart) { rememberSaveableStateHolder() }
    val deviceState = key(source, selectedId) { rememberSaveableStateHolder() }
    val motion = finishMotion()
    val readings = remember { Animatable(if (justPaired && motion) 0f else 1f) }
    LaunchedEffect(justPaired) {
        if (justPaired) {
            readings.animateTo(1f, tween(360))
            justPaired = false
        }
    }
    ExpeditionCues(vm)
    BackHandler(enabled = settings) { backFromSettings() }
    BackHandler(enabled = !settings && !achievements && tab != Tab.HOME) { tab = Tab.HOME }
    BackHandler(enabled = !settings && achievements) {achievements=false;tab=Tab.HIKES}

    var celebration by remember { mutableStateOf<String?>(null) }
    var stage by remember { mutableStateOf(FinishStage.DONE) }
    val imprintProgress = remember(celebration) { Animatable(0f) }
    val eyes = companionVisible()
    var batch by remember { mutableStateOf(emptySet<String>()) }
    fun hasImprint(id: String?) = id != null && vm.hikes.value?.any {
        "${it.device}|${it.hike}" == id && it.imprint != null
    } == true

    fun present(ids: Set<String>) {
        // The batch summary does not consume each individual first opening.
        ids.singleOrNull()?.let { reviews.edit().putBoolean(it, true).apply() }
        snackbar.currentSnackbarData?.takeIf {
            it.visuals.message == "Поход завершён и сохранён на устройстве"
        }?.dismiss()
        openHikeId = ids.singleOrNull()
        batch = if (ids.size > 1) ids else emptySet()
        tab = Tab.HIKES
        if (motion) {
            stage = when {
                eyes -> FinishStage.JOY
                hasImprint(openHikeId) -> FinishStage.IMPRINT
                else -> FinishStage.TOTALS
            }
            celebration = openHikeId ?: "batch"
        }
    }

    val foreground by lifecycle.currentStateAsState()
    if (source == Source.GADGET && selectedId != null) key(selectedId) {
        FirmwareUpdates(vm, canPrompt = foreground == androidx.lifecycle.Lifecycle.State.RESUMED &&
            !settings && !achievements && !firstConnection && celebration == null &&
            (tab == Tab.HOME || tab == Tab.DEVICE))
    }
    val finish: (String, Long) -> Unit = { device, hike ->
        scope.launch {
            val id = "$device|$hike"
            if (!reviews.contains(id)) reviews.edit().putBoolean(id, false).apply()
            val saved = kotlinx.coroutines.withTimeoutOrNull(10000L) {
                vm.hikes.first { list -> list?.any {
                    it.device == device && it.hike == hike && it.phase == HikeStateMsg.ENDED
                } == true }
            }
            if (saved != null && foreground == androidx.lifecycle.Lifecycle.State.RESUMED &&
                pending(id) && vm.repo.currentTransport.key == device &&
                vm.repo.lifecycle.value?.phase == HikeStateMsg.ENDED && vm.repo.lifecycle.value?.hike == hike &&
                !settings && !achievements && (tab == Tab.HOME || tab == Tab.HIKES && openHikeId == id)) {
                present(setOf(id))
            }
        }
    }

    LaunchedEffect(arrivals, foreground, tab, settings, achievements, openHikeId, celebration) {
        if (arrivals.isEmpty() || foreground != androidx.lifecycle.Lifecycle.State.RESUMED ||
            settings || achievements || celebration != null) return@LaunchedEffect
        val queued = arrivals
        val ids = queued.filterTo(mutableSetOf(), ::pending)
        if (ids.isEmpty()) {
            arrivals = emptyList()
            return@LaunchedEffect
        }
        if (tab != Tab.HOME && (tab != Tab.HIKES || openHikeId != null && openHikeId !in ids)) return@LaunchedEffect
        val saved = kotlinx.coroutines.withTimeoutOrNull(15000L) {
            vm.hikes.first { list ->
                list?.count { it.phase == HikeStateMsg.ENDED && "${it.device}|${it.hike}" in ids } == ids.size
            }
        }
        // The flow can append a second batch in the same frame as the Room
        // result, before Compose cancels this effect. Leave it for the next run.
        if (arrivals != queued) return@LaunchedEffect
        arrivals = emptyList()
        val device = vm.repo.currentTransport.key
        val rows = saved?.filter { "${it.device}|${it.hike}" in ids } ?: return@LaunchedEffect
        if (rows.size != ids.size || ids.any { !pending(it) }) return@LaunchedEffect
        if (autoReview(rows, device, vm.repo.lifecycle.value?.phase, System.currentTimeMillis())) {
            if (tab == Tab.HIKES && openHikeId == null && history.canScrollBackward) {
                batch = batch + ids
            } else present(ids)
        }
    }
    LaunchedEffect(tab, openHikeId) {
        if (tab != Tab.HIKES || openHikeId != null) batch = emptySet()
    }
    LaunchedEffect(celebration, tab, openHikeId, settings, achievements, motion, foreground) {
        if (celebration == null) return@LaunchedEffect
        val visible = if (batch.isNotEmpty()) openHikeId == null else celebration == openHikeId
        if (motion && tab == Tab.HIKES && visible && !settings && !achievements &&
            foreground == androidx.lifecycle.Lifecycle.State.RESUMED) {
            val hasPrint = hasImprint(openHikeId)
            if (stage == FinishStage.JOY) {
                kotlinx.coroutines.delay(if (hasPrint) 880 else 1120)
                stage = FinishStage.BLINK
                kotlinx.coroutines.delay(160)
            }
            if (hasPrint) {
                stage = FinishStage.IMPRINT
                imprintProgress.animateTo(1f, tween(3890, easing = LinearEasing))
            }
            stage = FinishStage.TOTALS
            kotlinx.coroutines.delay(460)
            stage = FinishStage.ROUTE
            kotlinx.coroutines.delay(2050)
        }
        stage = FinishStage.DONE
        celebration = null
    }
    val request = LocalLabRequest.current
    LaunchedEffect(request) {
        val feature = request?.feature ?: return@LaunchedEffect
        settings = false
        achievements = false
        mapTool = null
        openHikeId = null
        celebration = null
        stage = FinishStage.DONE
        batch = emptySet()
        tab = when (feature.area) {
            LabArea.CHARTS -> { chartRequest++; Tab.CHARTS }
            LabArea.DEVICE -> { gadgetRequest++; Tab.DEVICE }
            LabArea.MAP -> Tab.MAP
            LabArea.REVIEW, LabArea.HISTORY -> Tab.HIKES
            else -> Tab.HOME
        }
        if (feature.area == LabArea.HISTORY) history.scrollToItem(0)
        if (feature.area == LabArea.REVIEW) {
            val hikes = kotlinx.coroutines.withTimeoutOrNull(7000) {
                vm.hikes.first { list -> list?.any { it.phase == HikeStateMsg.ENDED } == true }
            }
            val h = hikes?.firstOrNull { it.phase == HikeStateMsg.ENDED }
            if (h != null && tab == Tab.HIKES) openHikeId = "${h.device}|${h.hike}"
            else if (h == null) toast("Для просмотра нужен завершённый поход")
        }
    }
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Palette.Bg,
        snackbarHost = { DeviceNotices(snackbar) },
        topBar = {
            Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Palette.Bg)
                    .statusBarsPadding()
                    .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (settings || achievements) {
                    IconButton(onClick = { if(settings) backFromSettings() else {achievements=false;tab=Tab.HIKES} }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Palette.Text)
                    }
                    val titleStyle = if (LocalDensity.current.fontScale > 1.3f) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge
                    val label = when {
                        !settings -> "Достижения"
                        mapTool != null -> "Карта"
                        else -> settingsPage?.title ?: "Настройки"
                    }
                    HeaderLabel(label, titleStyle, Palette.Text, Modifier.weight(1f))
                } else {
                    val inDetail = tab == Tab.HIKES && openHikeId != null
                    if (inDetail) {
                        IconButton(onClick = { openHikeId = null }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад к походам", Modifier.size(20.dp), tint = Palette.TextDim)
                        }
                    } else if (localArchive) {
                        IconButton(onClick = { tab = Tab.HOME }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "К подключению", tint = Palette.TextDim)
                        }
                    } else Spacer(Modifier.width(8.dp))
                    val size = pocketLogoSize(inDetail)
                    if (stage == FinishStage.JOY || stage == FinishStage.BLINK) Logo(size = size)
                    else CompositionLocalProvider(LocalFinishStage provides stage) { PocketLogo(vm, size) }
                }
                val sourceLabel = when {
                    localArchive -> "Архив"
                    source == Source.EMULATOR -> "Демо"
                    else -> "Устройство"
                }
                val progress by vm.repo.archiveProgress.collectAsStateWithLifecycle()
                val transfer by vm.repo.transfer.collectAsStateWithLifecycle()
                val series = transfer
                val phase = when {
                    localArchive || link != LinkState.CONNECTED -> null
                    series?.stage == TransferStage.TRACK -> "Трек · ${series.received}"
                    series?.stage == TransferStage.MARKS -> "Метки · ${series.received}"
                    progress.active && progress.total > 0 -> "Архив ${progress.completed}/${progress.total}"
                    progress.active -> "Архив"
                    series?.stage == TransferStage.LOG -> "Журнал · ${series.received}"
                    else -> null
                }
                val display = com.vabugeode.app.ui.linkDisplay(link, fresh, phase != null)
                val lamp = if (localArchive) null else gadgetIssue?.color ?: display.lamp
                val connection = when {
                    localArchive || selectedId == null -> null
                    link == LinkState.CONNECTED && fresh -> null
                    // The home panel already describes the connection and the next step.
                    tab == Tab.HOME && !settings && !achievements -> null
                    tab == Tab.DEVICE && !settings && !achievements && link != LinkState.CONNECTED -> null
                    else -> display.title
                }
                val indicator = if (phase == null) Modifier else Modifier.heightIn(min = 48.dp).quietClick("Ход обмена с устройством") {
                    settings = false
                    achievements = false
                    gadgetRequest++
                    tab = Tab.DEVICE
                }
                ConnectionIndicator(
                    sourceLabel, lamp, Modifier.weight(1f).then(indicator),
                    status = phase ?: connection, transferring = phase != null,
                )
                if (!settings && lab != null) {
                    IconButton(onClick = { lab.closePreview(); lab.catalog = true }, Modifier.testTag("lab-enter")) {
                        Icon(Icons.Filled.Science, "Лаборатория", tint = Palette.Temp)
                    }
                } else if (!settings) {
                    IconButton(onClick = { settings = true }) {
                        Icon(Icons.Filled.Settings, "Настройки", tint = Palette.TextDim)
                    }
                } else Spacer(Modifier.width(12.dp))
            }
            if (labOn(LabFeature.SKY) && tab == Tab.HOME && !settings && !achievements) SkySelector(vm)
            }
        },
        bottomBar = {
            if (!settings) Column {
                val guide = lab != null && lab.showGuide
                val nav = !guide || request?.feature in setOf(LabFeature.PIXELS, LabFeature.TACTILE)
                if (lab != null && guide) GuideBar(lab, nav)
                if (nav) TermNavBar(if(achievements)Tab.HIKES else tab, gadgetColor, gadgetIssue) {
                    achievements = false
                    tab = it
                }
            }
        },
        modifier = Modifier.fillMaxSize().scanlines()
            .then(if (lab?.catalog == true || lab?.overlay != null) Modifier.clearAndSetSemantics { } else Modifier),
    ) { padding ->
        CompositionLocalProvider(
            LocalAppPermissions provides permissions, LocalFinished provides finish,
            LocalFinishScope provides scope, LocalFinishStage provides stage,
            LocalImprintProgress provides { imprintProgress.value },
            LocalSkipFinish provides { stage = FinishStage.DONE; celebration = null },
        ) {
            if (settings && mapTool != null) {
                MapScreen(vm, padding, initialTool = mapTool, onAdded = ::toast)
            } else if (settings) {
                SettingsScreen(vm, padding, settingsPage, settingsSearch, onMapTool = { mapTool = it }) { next ->
                    fromDeparture = settingsPage == SettingsPage.DEPARTURE && next != null
                    settingsPage = next
                }
            } else if (achievements) {
                AchievementsScreen(vm, padding)
            } else if (tab == Tab.MAP) {
                // A native map surface must leave the composition before the next tab draws over it.
                MapScreen(vm, padding, onAdded = ::toast)
            } else androidx.compose.animation.Crossfade(tab, animationSpec = androidx.compose.animation.core.tween(200), label = "tab") { currentTab ->
                when (currentTab) {
                    Tab.HOME -> tabs.SaveableStateProvider("home") {
                        key(source, selectedId, hikeStart) {
                            Box(Modifier.graphicsLayer {
                                alpha = readings.value
                                translationY = 10.dp.toPx() * (1f - readings.value)
                            }) {
                                HomeScreen(vm, padding, issues, onOpenChart = {
                                    metric = it
                                    chartRequest++
                                    tab = Tab.CHARTS
                                }, onOpenGadget = {
                                    gadgetRequest++
                                    tab = Tab.DEVICE
                                })
                            }
                        }
                    }
                    Tab.MAP -> Unit
                    Tab.CHARTS -> chartState.SaveableStateProvider("charts") {
                        ChartsScreen(vm, padding, metric, { metric = it },
                            onHome = { tab = Tab.HOME },
                            onDevice = { gadgetRequest++; tab = Tab.DEVICE },
                            openAtTop = chartRequest,
                        )
                    }
                    Tab.HIKES -> tabs.SaveableStateProvider("history") {
                        HikesScreen(vm, padding, openHikeId, { id ->
                            if (id != null && pending(id)) present(setOf(id))
                            else openHikeId = id
                        }, batch, history, localArchive)
                    }
                    Tab.DEVICE -> deviceState.SaveableStateProvider("device") {
                        key(gadgetRequest) {
                            DeviceScreen(vm, padding, issues) { openHikeId = null; tab = Tab.HIKES }
                        }
                    }
                }
            }
        }
    }
    if (lab != null) {
        BackHandler(enabled = lab.showGuide) { lab.closePreview(); lab.catalog = true }
        if (lab.overlay == LabFeature.CAMP_CLOCK) CampClock(vm) { lab.overlay = null }
        if (lab.catalog) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
                LabCatalog(lab) {
                    lab.dismissCatalog()
                    lab.closePreview()
                    settings = true
                }
            }
        }
    }
    }
}

/** Сканлайны поверх всего экрана: тонкие полосы через 3 dp, едва заметные. */
private fun Modifier.scanlines() = drawWithContent {
    drawContent()
    val step = 3.dp.toPx()
    var y = 0f
    while (y < size.height) {
        drawLine(Palette.Scan, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f)
        y += step
    }
}

@Composable
private fun TermNavBar(selected: Tab, gadgetColor: Color?, gadgetIssue: GadgetIssue?, onSelect: (Tab) -> Unit) {
    val tactile = labOn(LabFeature.TACTILE)
    val pixels = labOn(LabFeature.PIXELS)
    val feedback = LocalHapticFeedback.current
    Column(
        Modifier
            .background(Palette.Surface)
            .navigationBarsPadding(),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Outline))
        BoxWithConstraints(Modifier.fillMaxWidth().padding(6.dp)) {
            val gap = 4.dp
            val deviceWeight = 1.25f
            val otherTabs = Tab.entries.size - 1
            val deviceWidth = (maxWidth - gap * otherTabs) * (deviceWeight / (otherTabs + deviceWeight))
            val labelStyle = fittedLabel(Tab.DEVICE.title, MaterialTheme.typography.labelSmall,
                with(LocalDensity.current) { (deviceWidth - 3.dp).roundToPx() })
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Tab.entries.forEach { t ->
                    val on = t == selected
                    val tint = if (on) Palette.Geo else Palette.TextDim
                    ConsoleKey(tint, onClick = {
                        if (tactile && t != selected) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelect(t)
                    }, Modifier.weight(if (t == Tab.DEVICE) deviceWeight else 1f), selected = on) {
                        Column(Modifier.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (pixels && (t != Tab.DEVICE || gadgetIssue == null)) PixelTab(t.ordinal, tint, on)
                            else Icon(
                                t.icon,
                                contentDescription = if (t == Tab.DEVICE && gadgetIssue != null) {
                                    if (gadgetIssue.critical) "Критическая проблема устройства" else "Предупреждение устройства"
                                } else null,
                                tint = if (t == Tab.DEVICE && gadgetIssue != null) gadgetColor ?: tint else tint,
                                modifier = Modifier.size(22.dp),
                            )
                            Text(t.title, maxLines = 1, softWrap = false, style = labelStyle, color = tint)
                        }
                    }
                }
            }
        }
    }
}
