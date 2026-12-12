package com.vabugeode.app

import android.os.Bundle
import androidx.compose.ui.platform.LocalConfiguration
import com.vabugeode.app.ui.screens.PocketLogo
import com.vabugeode.app.ui.screens.FinishStage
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.GadgetIssue
import com.vabugeode.app.ui.rememberGadgetIssues
import com.vabugeode.app.ui.components.ConnectionIndicator
import com.vabugeode.app.ui.components.LocalAppPermissions
import com.vabugeode.app.ui.components.ConsoleKey
import com.vabugeode.app.ui.components.Logo
import com.vabugeode.app.ui.components.rememberAppPermissions
import com.vabugeode.app.ui.screens.ChartsScreen
import com.vabugeode.app.ui.screens.DeviceScreen
import com.vabugeode.app.ui.screens.FirstConnectionScreen
import com.vabugeode.app.ui.screens.HomeScreen
import com.vabugeode.app.ui.screens.MapScreen
import com.vabugeode.app.ui.screens.HikesScreen
import com.vabugeode.app.ui.screens.SettingsScreen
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
        if(intent.getBooleanExtra("achievements",false))achievementRequest++
        setContent { VabuTheme { App(openAchievements = achievementRequest) } }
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
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var openHikeId by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var achievements by rememberSaveable {mutableStateOf(openAchievements>0)}
    LaunchedEffect(openAchievements){if(openAchievements>0)achievements=true}
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val link by vm.repo.link.collectAsStateWithLifecycle()
    val fresh by vm.repo.statusFresh.collectAsStateWithLifecycle()
    val source by vm.link.source.collectAsStateWithLifecycle()
    val selectedId by vm.link.selectedId.collectAsStateWithLifecycle()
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
    val permissions = rememberAppPermissions(vm.link::restartScan)

    fun toast(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }

    // Ответы устройства, которые надо показать (отказ команды, нет связи)
    LaunchedEffect(Unit) { vm.repo.notices.collect { toast(it) } }
    LaunchedEffect(Unit) { vm.achievementNotices.collect {toast(it)} }

    // Приложение на экране — слушаем маячки и подключаемся; свернули — перестаём искать
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> vm.link.setForeground(true)
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> vm.link.setForeground(false)
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                vm.link.setForeground(false)
            }
        }
    }

    if ((intro || (source == Source.GADGET && selectedId == null)) &&
        !settings && !achievements && tab == Tab.HOME) {
        FirstConnectionScreen(vm, permissions) { intro = false }
        return
    }

    ExpeditionCues(vm)
    BackHandler(enabled = settings) { settings = false }
    BackHandler(enabled = !settings && !achievements && tab != Tab.HOME) { tab = Tab.HOME }
    BackHandler(enabled = !settings && achievements) {achievements=false;tab=Tab.HIKES}

    var celebration by remember { mutableStateOf<String?>(null) }
    var stage by remember { mutableStateOf(FinishStage.DONE) }
    val motion = finishMotion()
    val eyes = companionVisible()
    val finish: (String, Long) -> Unit = { device, hike ->
        scope.launch {
            val id = "$device|$hike"
            val saved = kotlinx.coroutines.withTimeoutOrNull(10000L) {
                vm.hikes.first { list -> list?.any {
                    it.device == device && it.hike == hike && it.phase == HikeStateMsg.ENDED
                } == true }
            }
            if (saved != null && vm.repo.currentTransport.key == device &&
                vm.repo.lifecycle.value?.phase == HikeStateMsg.ENDED && vm.repo.lifecycle.value?.hike == hike &&
                !settings && !achievements && (tab == Tab.HOME || tab == Tab.HIKES && openHikeId == id)) {
                snackbar.currentSnackbarData?.takeIf {
                    it.visuals.message == "Поход завершён и сохранён на устройстве"
                }?.dismiss()
                openHikeId = id
                tab = Tab.HIKES
                if (motion) {
                    stage = if (eyes) FinishStage.JOY else FinishStage.TOTALS
                    celebration = id
                }
            }
        }
    }
    LaunchedEffect(celebration, tab, openHikeId, settings, achievements) {
        if (celebration == null) return@LaunchedEffect
        if (tab == Tab.HIKES && celebration == openHikeId && !settings && !achievements) {
            if (stage == FinishStage.JOY) {
                kotlinx.coroutines.delay(1120)
                stage = FinishStage.BLINK
                kotlinx.coroutines.delay(160)
            }
            stage = FinishStage.TOTALS
            kotlinx.coroutines.delay(460)
            stage = FinishStage.ROUTE
            kotlinx.coroutines.delay(2050)
        }
        stage = FinishStage.DONE
        celebration = null
    }
    Scaffold(
        containerColor = Palette.Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Palette.Bg)
                    .statusBarsPadding()
                    .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (settings || achievements) {
                    IconButton(onClick = { if(settings)settings=false else {achievements=false;tab=Tab.HIKES} }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Palette.Text)
                    }
                    Text(if(settings)"Настройки" else "Достижения", style = MaterialTheme.typography.titleLarge, color = Palette.Text)
                } else {
                    if (tab == Tab.HIKES && openHikeId != null) {
                        IconButton(onClick = { openHikeId = null }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад к походам", Modifier.size(20.dp), tint = Palette.TextDim)
                        }
                        if (stage == FinishStage.JOY || stage == FinishStage.BLINK) Logo(size = 17.sp)
                        else CompositionLocalProvider(LocalFinishStage provides stage) { PocketLogo(vm, 17.sp) }
                    } else {
                        Spacer(Modifier.width(8.dp))
                        val narrow = LocalConfiguration.current.screenWidthDp < 350
                        PocketLogo(vm, if (narrow) 17.sp else 20.sp)
                    }
                }
                ConnectionIndicator(
                    if (link == LinkState.CONNECTED) source.title else LinkState.DISCONNECTED.title,
                    gadgetColor,
                    Modifier.weight(1f),
                )
                if (!settings) {
                    IconButton(onClick = { settings = true }) {
                        Icon(Icons.Filled.Settings, "Настройки", tint = Palette.TextDim)
                    }
                } else Spacer(Modifier.width(12.dp))
            }
        },
        bottomBar = {
            if (!settings) {
                TermNavBar(if(achievements)Tab.HIKES else tab, gadgetColor, gadgetIssue) { achievements=false;tab = it }
            }
        },
        modifier = Modifier.fillMaxSize().scanlines(),
    ) { padding ->
        CompositionLocalProvider(LocalAppPermissions provides permissions, LocalFinished provides finish, LocalFinishScope provides scope, LocalFinishStage provides stage) {
            if (settings) {
                SettingsScreen(vm, padding)
            } else if (achievements) {
                AchievementsScreen(vm, padding)
            } else if (tab == Tab.MAP) {
                // A native map surface must leave the composition before the next tab draws over it.
                MapScreen(vm, padding, onAdded = ::toast)
            } else androidx.compose.animation.Crossfade(tab, animationSpec = androidx.compose.animation.core.tween(200), label = "tab") { currentTab ->
                when (currentTab) {
                    Tab.HOME -> {
                        HomeScreen(vm, padding, issues, onOpenGadget = {
                            gadgetRequest++
                            tab = Tab.DEVICE
                        })
                    }
                    Tab.MAP -> Unit
                    Tab.CHARTS -> ChartsScreen(vm, padding,
                        onHome = { tab = Tab.HOME },
                        onHikes = { openHikeId = null; tab = Tab.HIKES },
                        onDevice = { gadgetRequest++; tab = Tab.DEVICE },
                    )
                    Tab.HIKES -> HikesScreen(vm, padding, openHikeId, { openHikeId = it }) { achievements = true }
                    Tab.DEVICE -> key(gadgetRequest) { DeviceScreen(vm, padding, issues) }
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
    Column(
        Modifier
            .background(Palette.Surface)
            .navigationBarsPadding(),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Outline))
        Row(
            Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Tab.entries.forEach { t ->
                val on = t == selected
                val tint = if (on) Palette.Geo else Palette.TextDim
                ConsoleKey(tint, onClick = { onSelect(t) }, Modifier.weight(if (t == Tab.DEVICE) 1.25f else 1f), selected = on) {
                    Column(Modifier.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            t.icon,
                            contentDescription = if (t == Tab.DEVICE && gadgetIssue != null) {
                                if (gadgetIssue.critical) "Критическая проблема устройства" else "Предупреждение устройства"
                            } else null,
                            tint = if (t == Tab.DEVICE) gadgetColor ?: Palette.TextDim else tint,
                            modifier = Modifier.size(22.dp),
                        )
                        BoxWithConstraints {
                            val style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
                            val measurer = rememberTextMeasurer()
                            val width = measurer.measure(t.title, style, maxLines = 1, softWrap = false).size.width
                            val available = with(LocalDensity.current) { maxWidth.toPx() }
                            val scale = ((available - 1f) / width).coerceIn(0.1f, 1f)
                            Text(t.title, maxLines = 1, softWrap = false, style = style.copy(fontSize = style.fontSize * scale), color = tint)
                        }
                    }
                }
            }
        }
    }
}
