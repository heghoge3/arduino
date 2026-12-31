package com.vabugeode.app.ui

import android.app.Application
import com.vabugeode.app.BuildConfig
import com.vabugeode.app.ui.lab.LabHike
import com.vabugeode.app.ui.lab.labHikes
import com.vabugeode.app.store.HikeStateRow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vabugeode.app.astro.SunSchedule
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.vabugeode.app.data.VisibleWindows
import com.vabugeode.app.data.LinkManager
import com.vabugeode.app.data.BlacklistSettings
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.data.navigationFix
import com.vabugeode.app.data.HikeGoalKey
import com.vabugeode.app.data.HikeGoals
import com.vabugeode.app.data.followTargets
import com.vabugeode.app.log.AppLog
import com.vabugeode.app.log.LogText
import androidx.room.invalidationTrackerFlow
import androidx.room.withTransaction
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.delay
import com.vabugeode.app.data.PhoneLocation
import com.vabugeode.app.data.WeatherUpdates
import com.vabugeode.app.data.Source
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.store.GadgetRow
import com.vabugeode.app.store.StoreDb
import com.vabugeode.app.data.rememberBeacon
import com.vabugeode.app.watch.WatchPrefs
import com.vabugeode.app.watch.WatchService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import com.vabugeode.app.data.ProtocolDeviceRepository
import com.vabugeode.app.data.SharedLinkPrefs
import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.demo.EmulatorRestMode
import com.vabugeode.app.demo.EmulatorStorage
import com.vabugeode.app.model.BlacklistPoint
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.transport.BleScanner
import com.vabugeode.app.transport.BleTransport
import com.vabugeode.app.transport.GadgetScanner
import com.vabugeode.app.transport.VirtualScanner
import com.vabugeode.app.transport.VirtualTransport
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.data.loadMarks
import com.vabugeode.app.data.loadTrack
import com.vabugeode.app.data.HikeSummaryCache
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.store.HikeRow
import com.vabugeode.app.store.HikeNumbers
import com.vabugeode.app.store.MarkRow
import com.vabugeode.app.store.PointRow
import com.vabugeode.app.transport.VIRTUAL_ID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

class AppViewModel(app: Application) : AndroidViewModel(app) {

    /**
     * Источник данных — эмулятор или настоящий гаджет по BLE. Путь данных один:
     * устройство → байты протокола → транспорт → репозиторий → экраны.
     */
    private val emulatorPrefs=app.getSharedPreferences("emulator-v2",0)
    private val labFirstStart = BuildConfig.INTERFACE_LAB && !emulatorPrefs.contains("checkpoint")
    val demo = DemoDevice(
        viewModelScope,
        storage = object : EmulatorStorage {
            override fun load(): ByteArray? {
                // A missing file starts an empty simulator, an unreadable one
                // must enter recovery and keep the original checkpoint.
                val raw = emulatorPrefs.all["checkpoint"] ?: return null
                if (raw !is String) return ByteArray(0)
                return try {
                    android.util.Base64.decode(raw, android.util.Base64.NO_WRAP)
                } catch (_: IllegalArgumentException) {
                    ByteArray(0)
                }
            }
            override fun save(bytes: ByteArray) = emulatorPrefs.edit().putString(
                "checkpoint", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
            ).commit()
        },
        uptimeMs = android.os.SystemClock::uptimeMillis,
        initialWalkingSpeedKmh = (emulatorPrefs.all["walking-kmh"] as? Float)?.toDouble()
            ?: DemoDevice.DEFAULT_WALKING_KMH,
        initialRestMode = emulatorPrefs.all["rest-mode"].let { saved ->
            EmulatorRestMode.entries.firstOrNull { it.name == saved } ?: EmulatorRestMode.SCENARIO
        },
    )

    init {
        if (labFirstStart) {
            demo.restart(historyMin = 101)
            demo.checkpoint()
        }
        if (BuildConfig.INTERFACE_LAB) demo.speed.value = 5
    }

    fun saveEmulatorMovementSettings() {
        emulatorPrefs.edit()
            .putFloat("walking-kmh", demo.walkingSpeedKmh.value.toFloat())
            .putString("rest-mode", demo.restMode.value.name)
            .apply()
    }

    private val virtualTransport = VirtualTransport(viewModelScope, demo)

    private val database = StoreDb.get(app)
    private val dao = database.dao().also { AppLog.start(it) }
    private val blacklistSettings = BlacklistSettings(app.getSharedPreferences("blacklist", 0))

    val repo = ProtocolDeviceRepository(
        viewModelScope, virtualTransport,
        blacklistSettings.load(listOf(
            BlacklistPoint(60.0346, 30.5693, 5000, "Лес у ручья Генерального"),
            BlacklistPoint(60.1161, 31.3864, 5000, "Ладога, о. Кареджи"),
        )),
        store = dao,
        elapsedMs = android.os.SystemClock::elapsedRealtime,
        trackContext = Dispatchers.Default,
    )

    internal val hikeGoals = HikeGoals(app.getSharedPreferences("hike-goals", 0))

    init {
        viewModelScope.launch {
            hikeGoals.followTargets(repo)
        }
        viewModelScope.launch {
            val session = combine(repo.lifecycle, repo.lifecycleFresh, repo.lifecyclePending) { state, fresh, pending ->
                Triple(state, fresh, pending)
            }
            var pendingSample: com.vabugeode.app.model.DeviceStatus? = null
            combine(repo.hikeStartMs, session, repo.status, repo.statusFresh, repo.link) { start, sessionState, sample, fresh, link ->
                val (state, stateFresh, pending) = sessionState
                val hike = start?.div(1000)?.takeIf { id ->
                    id > 0 && (state?.let { it.hike == id && it.phase == HikeStateMsg.ACTIVE } ?: (sample?.recording == true))
                }
                val key = hike?.let { HikeGoalKey(repo.currentTransport.key, it) }
                val sessionConfirmed = if (repo.supportsLifecycle()) stateFresh && state != null else true
                // A pending FINISH may already have succeeded. Neither advance the route
                // nor reuse the withheld sample when the next snapshot clears the interlock.
                val blocked = pending || repo.lifecyclePending.value
                if (blocked) pendingSample = sample
                val held = pendingSample
                val repeated = held != null && held.timeUtcMs == sample?.timeUtcMs &&
                    held.statusSequence == sample.statusSequence
                if (!blocked && !repeated) pendingSample = null
                // The device keeps its original hike ID even after correcting a bad RTC.
                val fix = if (!blocked && !repeated && key != null && fresh && sessionConfirmed &&
                    link == LinkState.CONNECTED && sample?.recording == true
                ) sample.navigationFix() else null
                key to fix
            }.collect { (key, fix) ->
                hikeGoals.select(key)
                hikeGoals.accept(fix)
            }
        }
    }

    fun setBlacklistRadius(index: Int, radiusM: Int) {
        repo.setBlacklistRadius(index, radiusM)
        blacklistSettings.save(repo.blacklist.value)
    }

    init {
        val context=app
        repo.ota.bundle=runCatching {
            val manifest=context.assets.open("firmware/manifest.bin").use{it.readBytes()}
            val image=context.assets.open("firmware/app.bin").use{it.readBytes()}
            val publicKey=context.assets.open("firmware/public.der").use{it.readBytes()}
            com.vabugeode.app.protocol.OtaBundle(manifest,image,publicKey)
        }.onFailure{
            if(context.assets.list("firmware")?.contains("manifest.bin")==true)
                repo.ota.bundleError="Образ прошивки в APK не прошёл проверку"
        }.getOrNull()
        val journal=context.getSharedPreferences("ota-operation",0)
        repo.ota.journal=object:com.vabugeode.app.ota.OtaJournal {
            override fun read(device:String)=journal.getString(device,null)
            override fun write(device:String,value:String?){check(journal.edit().putString(device,value).commit()){"Не удалось сохранить состояние обновления на телефоне"}}
        }
    }

    private val pdrPrefs = app.getSharedPreferences("pdr", 0)
    val pdrSettings = repo.pdrSettings
    init {
        // A missing stride is not an edit. Older versions wrote all three keys
        // together. A partial set must never manufacture compass mounting settings.
        val stored = pdrPrefs.all
        val cm = stored["stride"] as? Int
        if (cm != null && cm in 30..150) {
            val heading = stored["heading"] as? Int
            val inverted = stored["inverted"] as? Boolean
            val legacy = if ((!stored.containsKey("strideOnly") || stored["strideOnly"] == false) &&
                heading != null && heading in -1800..1800 && inverted != null
            ) Cmd.PdrSettings(cm, heading, inverted) else null
            repo.restoreStrideChoice(cm, legacy)
        }
    }
    fun setPdrSettings(strideCm: Int, heading10: Int, inverted: Boolean) {
        if (repo.strideOnlyAvailable.value) {
            changeStride(strideCm)
            return
        }
        if (repo.firmwareConfirmed.value) repo.setPdrSettings(strideCm, heading10, inverted)
        // The next connection could be to an updated instrument.
        repo.restoreStrideChoice(strideCm, Cmd.PdrSettings(strideCm, heading10, inverted))
        pdrPrefs.edit().putInt("stride", strideCm).putInt("heading", heading10)
            .putBoolean("inverted", inverted).putBoolean("strideOnly", false).apply()
    }
    fun changeStride(cm: Int) {
        val session = repo.targetSession
        viewModelScope.launch {
            if (repo.changeStride(cm, session))
                pdrPrefs.edit().putInt("stride", cm).putBoolean("strideOnly", true).apply()
        }
    }

    private var bleScanner: GadgetScanner? = null

    val link = LinkManager(
        scope = viewModelScope,
        repo = repo,
        prefs = SharedLinkPrefs(app),
        virtualScanner = VirtualScanner(viewModelScope, demo) { repo.currentTransport === virtualTransport && repo.link.value != LinkState.DISCONNECTED },
        virtualTransport = virtualTransport,
        bleScanner = { bleScanner ?: BleScanner(app, viewModelScope).also { bleScanner = it } },
        bleTransport = { id, name -> BleTransport(app, viewModelScope, id, name) },
        selectionChanged = { WatchService.sync(app, it) },
    )

    init {
        viewModelScope.launch {
            link.source.collect { demo.setSelected(it == Source.EMULATOR) }
        }
    }

    private val achievementStride = pdrSettings.map {it.strideCm/100.0}
        .stateIn(viewModelScope, SharingStarted.Eagerly, pdrSettings.value.strideCm/100.0)
    val achievements = com.vabugeode.app.achievements.AchievementTracker(dao,viewModelScope,repo.blacklist,achievementStride)
    val achievementHikes = dao.achievementSelections().stateIn(viewModelScope,SharingStarted.Eagerly,emptyList())
    val achievementNotices = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity=8)
    private val statisticsLock=kotlinx.coroutines.sync.Mutex()
    fun includesStatistics(h:HikeSummary) = achievementHikes.value.any {it.device==h.device&&it.hike==h.hike}
    fun includeStatistics(h:HikeSummary) {
        if(h.demo||repo.hikeBusy.value)return
        viewModelScope.launch(Dispatchers.IO) {
            statisticsLock.withLock {
                if (!repo.hikeBusy.value && dao.deletion(h.device, h.hike)?.deleted != false) {
                    dao.includeAchievementHike(h.device, h.hike)
                    repo.scheduleBackup()
                }
            }
        }
    }
    fun seeAchievement(id:String){viewModelScope.launch(Dispatchers.IO){achievements.see(id)}}

    /** Последний маячок выбранного гаджета и где был телефон («где гаджет») — из базы */
    @OptIn(ExperimentalCoroutinesApi::class)
    val where: StateFlow<GadgetRow?> = link.selectedId
        .flatMapLatest { id -> id?.let { dao.gadgetFlow(it) } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    internal val watchState = WatchService.state

    init {
        viewModelScope.launch {
            watchState.map { it.runningId }.distinctUntilChanged().collect { link.setWatchedDevice(it) }
        }
    }

    /** The real device keeps the original key. Exploring the simulator is local to it. */
    private val diagnosticPreferences = app.getSharedPreferences("diag", 0)
    private fun debugKey(source: Source) = if (source == Source.EMULATOR) "debug_emulator" else "debug"
    private fun readDebug(source: Source) = diagnosticPreferences.all[debugKey(source)] as? Boolean
    val debugLog = MutableStateFlow(readDebug(link.source.value) ?: true)

    fun setDebugLog(on: Boolean) {
        val source = link.source.value
        diagnosticPreferences.edit().putBoolean(debugKey(source), on).apply()
        debugLog.value = on
        AppLog.debug = on
        if (source == Source.EMULATOR) repo.demoDebugLog = on else repo.debugLog = on
        AppLog.i("APP", if (on) "подробный журнал включён" else "подробный журнал выключен")
    }

    /** Считаем по всей сохранённой истории, даже когда экранная лента уже короче суток. */
    private val minuteTicks = flow {
        while (true) {
            delay(60_000)
            emit(Unit)
        }
    }
    val logProblems = combine(link.selectedId, merge(
        database.invalidationTrackerFlow("gadget_log", "app_log").map { Unit }, minuteTicks,
    ).conflate()) { id, _ -> dao.logProblems(id, System.currentTimeMillis()) }
        .distinctUntilChanged()

    fun logLines(device: String?, source: Int, problems: Boolean) = combine(
        if (source == 2) flowOf(emptyList()) else dao.gadgetLogFlow(device, problems, 3000),
        if (source == 1) flowOf(emptyList()) else dao.appLogFlow(3000, problems),
    ) { g, a -> LogText.merge(g, a) }.flowOn(Dispatchers.Default)

    suspend fun exportLogs(visible: List<LogText.Line>?) = withContext(Dispatchers.IO) {
        LogText.writeFile(getApplication<Application>().cacheDir, database, visible)
    }

    /** Прогноз погоды для места телефона: последний скачанный (в походе интернета может не быть) */
    internal val weatherUpdates = WeatherUpdates(app)
    val weather = weatherUpdates.forecast
    internal val climate = MutableStateFlow<com.vabugeode.app.ui.screens.Climate?>(null)
    internal var lastClimate = com.vabugeode.app.ui.screens.Climate()

    init {
        viewModelScope.launch {
            var lastChime=0L
            achievements.notices.collect {event ->
                com.vabugeode.app.achievements.AchievementNotifications.post(app,event)
                achievementNotices.tryEmit(event.text)
                val current=repo.currentTransport.key to (repo.hikeStartMs.value?.div(1000)?:0L)
                val now=System.currentTimeMillis()
                if(current in event.liveHikes && now-lastChime>=60_000 && repo.link.value==LinkState.CONNECTED && repo.status.value?.recording==true){
                    repo.achievementChime();lastChime=now
                }
            }
        }
        AppLog.debug = debugLog.value
        repo.debugLog = readDebug(Source.GADGET)
        repo.demoDebugLog = readDebug(Source.EMULATOR)
        viewModelScope.launch {
            link.source.collect { source ->
                val selected = readDebug(source) ?: true
                debugLog.value = selected
                AppLog.debug = selected
            }
        }
        AppLog.i("APP", "запуск приложения ${com.vabugeode.app.BuildConfig.VERSION_NAME}")
        // Позиция телефона — гаджету для проверки подмены (сверка с телефоном)
        repo.phonePositionAllowed = { it.stillPermitted(app) }
        repo.phonePosition = { PhoneLocation.last(app, repo.blacklist.value, maxAgeMs = 30_000, maxAccuracyM = 1000f) }
        // Маячки, услышанные с открытым приложением, тоже запоминаем для «где гаджет»
        viewModelScope.launch {
            link.lastBeacon.collect { g ->
                if (g != null) launch(Dispatchers.IO) { dao.rememberBeacon(app, g) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = app.getSharedPreferences("demo", 0)
            if (link.source.value == Source.EMULATOR && shouldSeedDemo(prefs.all["seeded"])) {
                seedDemoHikes()
                prefs.edit().putBoolean("seeded", true).apply()
            }
        }
    }

    // ---- Походы ----

    private val summaryCache = HikeSummaryCache(dao)
    private val hikeNumbers = HikeNumbers(app.getSharedPreferences("hike-numbers", 0))

    /** Замена точки или метки меняет ревизию, даже если число записей прежнее. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val hikes: StateFlow<List<HikeSummary>?> = combine(dao.hikeKeys().distinctUntilChanged(), dao.hikeNames()) { keys, names -> keys to names }
        .combine(repo.blacklist) { pair, zones -> Triple(pair.first,pair.second,zones) }
        .combine(pdrSettings) { inputs, settings -> inputs to settings.strideCm }
        .mapLatest { (inputs, strideCm) ->
            val (keys,names,zones)=inputs
            val named = names.associate { (it.device to it.hike) to it.name }
            val numbers = hikeNumbers.assign(keys)
            summaryCache.summaries(keys, zones, strideCm).mapIndexed { index, sum ->
                val id = sum.device to sum.hike
                sum.copy(name = named[id], number = numbers.getValue(id), remoteDeleted = keys[index].remoteDeleted)
            }
        }
        .combine(dao.hikeStates()) { summaries, rows ->
            val states=rows.associate { row -> (row.device to row.hike) to
                (runCatching { Codec.decodeMsg(row.data) as com.vabugeode.app.protocol.HikeStateMsg }.getOrNull()) }
            summaries.map { h -> states[h.device to h.hike]?.let {
                h.copy(phase=it.phase,completedAtMs=it.endedAt.takeIf { t -> t>0 }?.times(1000))
            } ?: h }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Recheck this one archive after returning from the system file picker. */
    internal suspend fun hikeRevisionMatches(h: HikeSummary): Boolean {
        val revision = dao.exportRevision(h.device, h.hike)
        return if (revision != null) revision == h.contentRevision
        else h.contentRevision == 0L && dao.hasHikeState(h.device, h.hike)
    }

    internal fun pastMarkSources(current: HikeGoalKey) =
        dao.pastPinSources(current.device, current.hike)
            .combine(hikeGoals.markEdits) { rows, _ ->
                com.vabugeode.app.data.previousHikes(rows, current, hikeGoals::hasSavedMarks, hikeNumbers::existing)
            }
            .distinctUntilChanged().flowOn(Dispatchers.IO)

    // This picker only needs the selected hike's pins, never its entire track.
    internal suspend fun pastMarks(key: HikeGoalKey): List<Mark> = withContext(Dispatchers.IO) {
        val hidden = hikeGoals.hidden(key)
        val recorded = com.vabugeode.app.data.excludeBlacklistedMarks(
            dao.loadMarks(key.device, key.hike), repo.blacklist.value)
        com.vabugeode.app.data.reusableMarks(recorded, hikeGoals.savedMarks(key), hidden)
    }

    suspend fun loadHike(device: String, hike: Long): Pair<List<TrackPoint>, List<Mark>> = withContext(Dispatchers.IO) {
        com.vabugeode.app.data.excludeBlacklisted(dao.loadTrack(device, hike),repo.blacklist.value) to com.vabugeode.app.data.excludeBlacklistedMarks(dao.loadMarks(device, hike),repo.blacklist.value)
    }

    /** Поход, который сейчас пишет подключённый гаджет — его не удаляем, он тут же скачается снова */
    fun isCurrent(h: HikeSummary) = repo.currentTransport.key == h.device && repo.hikeStartMs.value == h.hike * 1000

    /** Load only the chosen previous track, while its comparison is open. */
    internal suspend fun comparePaths(before: HikeSummary, now: HikeSummary, track: List<TrackPoint>) =
        withContext(Dispatchers.IO) {
            fun HikeSummary.range() = startMs..(completedAtMs ?: endMs)
            if (before.demo != now.demo || !hikeRevisionMatches(before) || !hikeRevisionMatches(now)) {
                return@withContext null
            }
            val older = com.vabugeode.app.data.excludeBlacklisted(
                dao.loadTrack(before.device, before.hike), repo.blacklist.value)
            val pair = withContext(Dispatchers.Default) {
                com.vabugeode.app.data.trackPair(older, before.range(), track, now.range())
            }
            pair?.takeIf { hikeRevisionMatches(before) && hikeRevisionMatches(now) }
        }

    suspend fun renameHike(h: HikeSummary, name: String): Boolean = withContext(Dispatchers.IO) {
        val title = name.trim().ifBlank { null }
        if (title != null && title.length > com.vabugeode.app.backup.MAX_HIKE_TITLE) return@withContext false
        val saved = try {
            database.withTransaction {
                // A stale editor must not recreate a removed title or overwrite another edit.
                if (!dao.hasHikeState(h.device, h.hike) && h.hike !in dao.hikes(h.device)) return@withTransaction false
                val current = dao.hikeNames().first().firstOrNull { it.device == h.device && it.hike == h.hike }?.name
                if (current == title) return@withTransaction true // Idempotent retry after rotation.
                if (current != h.name) return@withTransaction false
                if (title == null) dao.deleteHikeName(h.device, h.hike)
                else dao.putHike(HikeRow(h.device, h.hike, title))
                true
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (saved && !h.demo) repo.scheduleBackup()
        saved
    }

    fun newHike() {
        if (repo.hikeBusy.value) return
        if (repo.currentTransport.key == VIRTUAL_ID) {
            viewModelScope.launch { repo.changeHike(com.vabugeode.app.protocol.HikeStateMsg.START) }
            return
        }
        val hike = repo.hikeStartMs.value?.div(1000) ?: return
        viewModelScope.launch { repo.manageHike(hike, delete = false) }
    }

    val pendingDeletions = dao.pendingDeletions().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        repo.scheduleBackup = { com.vabugeode.app.backup.HikeBackups.schedule(app) }
        repo.hasLocalJournal = { device, hike ->
            com.vabugeode.app.ui.screens.HikeNote(app, device, hike).read().isNotEmpty() ||
                com.vabugeode.app.ui.screens.JournalPhoto(app, device, hike).read() != null
        }
        repo.onArchiveDeleted = { device, hike ->
            hikeNumbers.forget(device, hike)
            hikeGoals.forget(HikeGoalKey(device, hike))
            com.vabugeode.app.ui.screens.HikeNote(app, device, hike).remove()
            com.vabugeode.app.ui.screens.JournalPhoto(app, device, hike).replace(null)
        }
    }

    fun deleteHike(h: HikeSummary, onDeleted: () -> Unit) {
        if (isCurrent(h)) return
        viewModelScope.launch {
            statisticsLock.withLock {
                if (dao.isAchievementHike(h.device,h.hike) || isCurrent(h)) return@withLock
                if (h.localOnly) {
                    if (!dao.confirmDeletion(h.device, h.hike, localOnly = true)) return@withLock
                    repo.onArchiveDeleted(h.device, h.hike)
                    repo.scheduleBackup()
                } else {
                    dao.queueDeletion(com.vabugeode.app.store.DeletionRow(h.device, h.hike, sending=false, deleted=false))
                    if (repo.currentTransport.key == h.device) repo.syncArchive()
                }
                onDeleted()
            }
        }
    }

    fun cancelDeletion(h: HikeSummary) {
        viewModelScope.launch { dao.cancelDeletion(h.device, h.hike) }
    }

    /** Эмулятор: пара прошлых походов в базе, чтобы список не был пустым */
    private suspend fun seedDemoHikes() {
        val today = LocalDate.now(ZoneId.of("Europe/Moscow"))
        val have = dao.hikeKeys().first().filter { it.device == VIRTUAL_ID }.map { it.hike }
        val seeds = if (BuildConfig.INTERFACE_LAB) labHikes
            else listOf(LabHike(3, 300, ""), LabHike(8, 180, ""))
        seeds.forEach { (daysAgo, minutes, title) ->
            // Уже есть поход эмулятора в этот день — не дублируем
            val dayStart = today.minusDays(daysAgo).atStartOfDay(ZoneId.of("Europe/Moscow")).toEpochSecond()
            if (have.any { it in dayStart until dayStart + 86_400 }) return@forEach
            val d = DemoDevice(viewModelScope, autoStart = false,
                initialWalkingSpeedKmh = if (BuildConfig.INTERFACE_LAB) 3.2 + daysAgo % 8 * .35 else DemoDevice.DEFAULT_WALKING_KMH)
            d.restart(historyMin = minutes, day = today.minusDays(daysAgo), live = false)
            val hike = d.hikeStartUtcSec
            val (pts, mks) = d.recorded()
            dao.putPoints(pts.map { PointRow(VIRTUAL_ID, hike, it.timeUtc, Codec.encode(it)) })
            dao.putMarks(mks.map { MarkRow(VIRTUAL_ID, hike, it.id, Codec.encode(it)) })
            if (BuildConfig.INTERFACE_LAB) {
                val end = pts.lastOrNull()?.timeUtc ?: hike
                val state = HikeStateMsg(HikeStateMsg.ENDED, HikeStateMsg.ARCHIVE, 1, hike, end, 0)
                dao.putHike(HikeRow(VIRTUAL_ID, hike, title))
                dao.putHikeState(HikeStateRow(VIRTUAL_ID, hike, state.revision, Codec.encode(state)))
            }
        }
    }

    fun refreshWatch() = WatchService.sync(getApplication<Application>(), link.scanner.value)

    private val windows = VisibleWindows { visible ->
        link.setForeground(visible)
        if (!visible) WatchService.background()
    }

    internal val windowObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = windows.show(owner)
        override fun onResume(owner: LifecycleOwner) {
            windows.show(owner)
            refreshWatch()
            repo.refreshLive()
        }
        override fun onStop(owner: LifecycleOwner) = windows.hide(owner)
        override fun onDestroy(owner: LifecycleOwner) = windows.hide(owner)
    }

    override fun onCleared() {
        bleScanner?.stop()
        (repo.currentTransport as? BleTransport)?.close()
        super.onCleared()
    }

    fun setWatch(on: Boolean) {
        WatchPrefs(getApplication<Application>()).enabled = on
        refreshWatch()
    }

    fun setPhoneAlerts(on: Boolean) {
        WatchPrefs(getApplication<Application>()).phoneAlerts = on
        refreshWatch()
    }

    /** Восходы и закаты на весь поход и ближайшие сутки по известной позиции. */
    val sun: StateFlow<SunSchedule?> = combine(repo.hikeStartMs, repo.status) { start, st ->
        solarWindow(start, st)
    }
        .distinctUntilChanged { a, b -> a === b || (a != null && b != null && a.covers(b)) }
        .map { it?.calculate() }
        .flowOn(Dispatchers.Default)
        // Общее расписание нужно только видимым экранам. Оставляем его при переходе
        // между вкладками, но после остановки не повторяем вчерашний расчёт при возврате.
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), null)
}

// Unknown legacy values must not silently recreate demo hikes removed by the user.
internal fun shouldSeedDemo(saved: Any?): Boolean = saved == null || saved == false
