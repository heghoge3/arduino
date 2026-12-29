package com.vabugeode.app.data

import com.vabugeode.app.model.BlacklistPoint
import com.vabugeode.app.model.CheckLevel
import com.vabugeode.app.model.DeviceInfo
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.EnvState
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.GpsState
import com.vabugeode.app.model.GpsEvidence
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.model.PowerState
import com.vabugeode.app.model.Satellite
import com.vabugeode.app.model.SelfCheck
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.protocol.AckMsg
import com.vabugeode.app.protocol.AlertMsg
import com.vabugeode.app.protocol.CheckMsg
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.InfoMsg
import com.vabugeode.app.protocol.DeviceOptions
import com.vabugeode.app.protocol.MarkMsg
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.protocol.ProtocolException
import com.vabugeode.app.protocol.SatsMsg
import com.vabugeode.app.protocol.StatusMsg
import com.vabugeode.app.protocol.SyncDoneMsg
import com.vabugeode.app.protocol.toHex
import com.vabugeode.app.store.MarkRow
import com.vabugeode.app.store.GadgetLogRow
import com.vabugeode.app.log.AppLog
import com.vabugeode.app.protocol.LogMsg
import com.vabugeode.app.store.PointRow
import com.vabugeode.app.store.StoreDao
import com.vabugeode.app.store.TrackSyncRow
import com.vabugeode.app.store.saveState
import com.vabugeode.app.transport.BleTransport
import com.vabugeode.app.transport.Packet
import com.vabugeode.app.transport.NoTransport
import com.vabugeode.app.transport.Transport
import com.vabugeode.app.transport.VIRTUAL_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import com.vabugeode.app.protocol.HikeResultMsg
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.store.HikeStateRow
import com.vabugeode.app.store.HikePendingRow
import com.vabugeode.app.store.LogSyncRow
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.ConcurrentSkipListMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.withContext

/** Запись журнала обмена с устройством. */
data class LogEntry(
    val timeMs: Long,
    val outgoing: Boolean,
    val name: String,
    val size: Int,
    val hex: String,
    val error: Boolean = false,
)

/** Packet totals include live readings. Only the current transfer belongs in the progress UI. */
enum class TransferStage { TRACK, MARKS, LOG }
data class TransferProgress(val stage: TransferStage, val received: Long = 0)

/** Счётчики обмена. */
data class LinkStats(
    val packetsIn: Long = 0,
    val bytesIn: Long = 0,
    val packetsOut: Long = 0,
    val errors: Long = 0,
    val lastSeq: Int? = null,
    val lostStatus: Long = 0,
    val syncing: Boolean = false,
)

/**
 * Состояние устройства, собранное из пакетов протокола.
 * Не знает, откуда идут байты: виртуальное устройство или настоящий BLE.
 * Источник можно сменить на ходу ([use]) — экраны подписаны на этот же объект.
 */
class ProtocolDeviceRepository(
    private val scope: CoroutineScope,
    initialTransport: Transport,
    private val initialBlacklist: List<BlacklistPoint>,
    private val store: StoreDao? = null,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val trackContext: CoroutineContext = EmptyCoroutineContext,
) : DeviceRepository {

    private var transport: Transport = initialTransport
    private var linkJob: Job? = null
    private var incomingJob: Job? = null

    override val link = MutableStateFlow(LinkState.DISCONNECTED)
    val lifecycle = MutableStateFlow<HikeStateMsg?>(null)
    val lifecycleFresh = MutableStateFlow(false)
    val lifecyclePending = MutableStateFlow(false)
    private var lifecycleReply: Pair<Long, CompletableDeferred<HikeStateMsg?>>? = null
    fun supportsLifecycle(): Boolean = lastInfo?.let {
        it.fwMajor>0 || it.fwMinor>1 || (it.fwMinor==1 && it.fwPatch>=21)
    } == true
    fun supportsFullPause(): Boolean = lastInfo?.let {
        it.fwMajor > 0 || it.fwMinor > 1 || (it.fwMinor == 1 && it.fwPatch >= 35)
    } == true


    /** Когда последний раз что-то приходило от гаджета (или сохранено в базе) */
    val lastSeenMs = MutableStateFlow<Long?>(null)

    // Only STATUS from this connection makes readings current. INFO/history/DB do not.
    // Monotonic time avoids extending freshness when phone time is corrected.
    private var statusReceivedAt: Long? = null
    private var connectionEpoch = 0L
    // lastInfo remains visible across reconnects. Never encode settings using a previous link.
    private var infoEpoch = -1L
    private var awaitingSettingsSince: Long? = null
    private var readSettingsAfterZones = false
    private val currentPeerKnown get() = infoEpoch == connectionEpoch
    internal val targetSession get() = connectionEpoch
    private val _statusFresh = MutableStateFlow(false)
    val statusFresh: StateFlow<Boolean> = _statusFresh
    private val _firmwareConfirmed = MutableStateFlow(false)
    val firmwareConfirmed: StateFlow<Boolean> = _firmwareConfirmed
    private fun hasFreshStatus(): Boolean = statusReceivedAt?.let {
        link.value == LinkState.CONNECTED && transport.state.value == LinkState.CONNECTED &&
            elapsedMs() - it in 0 until STATUS_FRESH_MS
    } == true

    /** Обновление прошивки разрешено только с открытым приложением. */
    private val _appVisible = MutableStateFlow(true)
    val appVisible: StateFlow<Boolean> = _appVisible
    private var visibilityEpoch = 0L
    var foreground: Boolean
        get() = _appVisible.value
        set(value) {
            if (_appVisible.value == value) return
            visibilityEpoch++
            _appVisible.value = value
            if (!value) ota.background()
        }
    val ota = com.vabugeode.app.ota.OtaClient(scope,
        send={ bytes -> val target=transport;val epoch=connectionEpoch
            check(target !is com.vabugeode.app.transport.BleTransport || target.negotiatedMtu>=247){"Для OTA нужен BLE MTU 247. Переподключите прибор"}
            sendLock.withLock {target===transport&&epoch==connectionEpoch&&target.send(bytes)} },
        connected={
            transport.key != VIRTUAL_ID && link.value == LinkState.CONNECTED &&
                transport.state.value == LinkState.CONNECTED
        },
        ready={foreground && _firmwareConfirmed.value && hasFreshStatus() && lifecycleFresh.value && !lifecyclePending.value &&
            lifecycle.value?.phase in listOf(HikeStateMsg.IDLE,HikeStateMsg.ENDED) &&
            !stats.value.syncing && archiveJob?.isActive != true && !hikeBusy.value && !settingBusy.value})

    /** Живой сеанс (STATUS раз в секунду) или тихий (только метки и тревоги) */
    private var liveWanted = true
    private var nextRecoveryAt = 0L
    private var restoreJob: Job? = null

    // Последние сырые пакеты — для сохранения в базу
    private var lastStatusBytes: ByteArray? = null
    private var lastSatsBytes: ByteArray? = null
    private var lastInfoBytes: ByteArray? = null
    private var lastSavedMs = 0L
    private var receivedForSelectedDevice = false
    // Только под persistLock. Не теряем владельца снимка при ошибке записи и смене прибора.
    private val pendingStates = linkedMapOf<String, StateToSave>()
    private var savedWithStatus = false
    private val pendingPoints = ArrayList<PointRow>()
    private val pendingMarks = ArrayList<MarkRow>()
    private val pendingLogs = ArrayList<GadgetLogRow>()
    private val persistLock = Mutex()
    /** Проверенная граница выдачи журнала. Принятые строки могут опережать её. */
    private var logSeq = 0L
    private var logTransfer: LogTransfer? = null
    private var pageJob: Job? = null
    private var logRows = 0L
    private var deferLegacyLog = false
    private val _transfer = MutableStateFlow<TransferProgress?>(null)
    val transfer: StateFlow<TransferProgress?> = _transfer

    private fun supportsLogPages() = lastInfo?.let {
        it.fwMajor > 0 || it.fwMinor > 1 || (it.fwMinor == 1 && it.fwPatch >= 51)
    } == true

    // A preference changed in the emulator must never configure the real device.
    // Null means that the user has not selected a logging mode for this source.
    var debugLog: Boolean? = null
        set(value) {
            field = value
            if (transport.key != VIRTUAL_ID) syncLoggingChoice()
        }
    var demoDebugLog: Boolean? = null
        set(value) {
            field = value
            if (transport.key == VIRTUAL_ID) syncLoggingChoice()
        }

    private fun loggingChoice() = if (transport.key == VIRTUAL_ID) demoDebugLog else debugLog

    private fun syncLoggingChoice() {
        val wanted = loggingChoice() ?: return
        if (!currentPeerKnown || link.value != LinkState.CONNECTED || !_firmwareConfirmed.value) return
        if (!supportsOptions()) {
            // Legacy firmware has no readable debug flag.
            send(Cmd.SetDebug(wanted))
            return
        }
        // On capable firmware wait for the full options report. This avoids
        // a write on every handshake and provides a known value after a refusal.
        val epoch = connectionEpoch
        val reported = deviceOptions.value ?: return
        if (reported.debug == wanted && !settingBusy.value) return
        scope.launch {
            val ok = changeSetting(Cmd.SetDebug(wanted)) {
                epoch == connectionEpoch && loggingChoice() == wanted &&
                    deviceOptions.value?.debug?.let { it != wanted } == true && supportsOptions()
            }
            if (ok && epoch == connectionEpoch) {
                _deviceOptions.value = deviceOptions.value?.copy(debug = wanted)
            }
        }
    }

    /** Позиция телефона для проверки подмены (lat, lon, точность м). null — нет разрешения или данных. */
    var phonePosition: (() -> PhoneLocation.Fix?)? = null
    internal var phonePositionAllowed: (PhoneLocation.Fix) -> Boolean = { true }
    private var deferredPositionEpoch: Long? = null
    override val status = MutableStateFlow<DeviceStatus?>(null)
    override val track = MutableStateFlow<List<TrackPoint>>(emptyList())
    override val marks = MutableStateFlow<List<Mark>>(emptyList())
    override val info = MutableStateFlow<DeviceInfo?>(null)
    override val blacklist = MutableStateFlow(initialBlacklist)
    override val hikeStartMs = MutableStateFlow<Long?>(null)

    val log = MutableStateFlow<List<LogEntry>>(emptyList())
    val stats = MutableStateFlow(LinkStats())

    /** Сообщения для пользователя (ошибки команд и т. п.). */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val notices: SharedFlow<String> = _notices

    // Only the current link can advertise the optional INFO extension. A
    // stored report or a previous device must never enable a new wire command.
    private val _deviceOptions = MutableStateFlow<DeviceOptions?>(null)
    val deviceOptions: StateFlow<DeviceOptions?> = _deviceOptions
    private fun supportsOptions(): Boolean {
        val peer = transport
        return currentPeerKnown && (lastInfo?.gnssMask ?: 0) and Proto.INFO_DEVICE_OPTIONS != 0 &&
            (peer !is BleTransport || peer.negotiatedMtu >= Proto.INFO_OPTIONS_MIN_MTU)
    }

    // Reading the stride and heading never creates a user override.
    private val defaultPdr = Cmd.PdrSettings(75, 0, false)
    private val _pdrSettings = MutableStateFlow(defaultPdr)
    val pdrSettings: StateFlow<Cmd.PdrSettings> = _pdrSettings
    private var pdrOverride: Cmd.PdrSettings? = null
    // Preferences from older phones include two hidden mounting defaults.
    // On modern firmware restore only the explicitly edited stride, and only
    // after comparing it with the value reported on this connection.
    private var savedStride: Int? = null
    private var checkSavedStride = false
    private val _strideOnlyAvailable = MutableStateFlow(false)
    val strideOnlyAvailable: StateFlow<Boolean> = _strideOnlyAvailable

    fun restoreStrideChoice(cm: Int, legacy: Cmd.PdrSettings?) {
        require(cm in 30..150 && (legacy == null ||
            (legacy.strideCm == cm && legacy.headingOffset10 in -1800..1800)))
        savedStride = cm
        pdrOverride = legacy
        _pdrSettings.value = legacy ?: defaultPdr.copy(strideCm = cm)
    }

    suspend fun changeStride(cm: Int, expectedSession: Long = connectionEpoch): Boolean {
        require(cm in 30..150)
        if (expectedSession != connectionEpoch || !supportsOptions() || !_firmwareConfirmed.value) return false
        checkSavedStride = false
        if (!changeSetting(Cmd.SetStride(cm)) { expectedSession == connectionEpoch && supportsOptions() }) return false
        savedStride = cm
        pdrOverride = null
        _pdrSettings.value = _pdrSettings.value.copy(strideCm = cm)
        _notices.tryEmit("Длина шага сохранена на приборе")
        return true
    }
    val navigationState = MutableStateFlow<Int?>(null)
    val compassState = MutableStateFlow<Int?>(null) // INFO: 0 готов, 3 не откалиброван, 13 идёт калибровка
    fun setPdrSettings(strideCm: Int, offset10: Int, inverted: Boolean) {
        require(strideCm in 30..150 && offset10 in -1800..1800)
        val selected = Cmd.PdrSettings(strideCm, offset10, inverted)
        savedStride = null
        checkSavedStride = false
        pdrOverride = selected
        _pdrSettings.value = selected
        if (link.value == LinkState.CONNECTED && currentPeerKnown && supportsPdr()) send(selected)
    }
    private fun supportsPdr(): Boolean = lastInfo?.let { it.fwMajor > 0 || it.fwMinor > 1 || (it.fwMinor == 1 && it.fwPatch >= 14) } == true
    fun anchorFromPhone(lat: Double, lon: Double, accuracyM: Int) {
        require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && accuracyM in 1..1000)
        send(Cmd.PhonePos(lat, lon, accuracyM))
    }
    fun calibrateCompass(start: Boolean) {
        if (link.value != LinkState.CONNECTED || !supportsPdr()) return
        send(Cmd.CalibCompass(start))
        if (!start) sendPhoneEvidence()
    }

    val temperatureOffset100 = MutableStateFlow<Int?>(null)
    val settingBusy = MutableStateFlow(false)
    private val settingMutex = Mutex()
    private var settingReply: Pair<Int, CompletableDeferred<Int?>>? = null
    fun supportsEconomy(): Boolean = lastInfo?.let { it.fwMajor>0 || it.fwMinor>1 || (it.fwMinor==1 && it.fwPatch>=16) } == true
    private fun blacklistCommand() = Cmd.Blacklist(blacklist.value.map { Cmd.Blacklist.Entry(it.lat,it.lon,it.radiusM) }, supportsEconomy())
    // ACK contains only a command code. After a lost reply, a second write with the
    // same code must wait for another connection or it may accept the first reply.
    private val unconfirmedSettings = mutableMapOf<Int, Long>()
    private suspend fun changeSetting(cmd: Cmd, stillAllowed: () -> Boolean = { true }): Boolean {
        val target = transport
        val epoch = connectionEpoch
        return settingMutex.withLock {
            if (epoch != connectionEpoch || target !== transport || !stillAllowed()) return@withLock false
            if (ota.busy || link.value != LinkState.CONNECTED || !_firmwareConfirmed.value || !supportsEconomy()) {
                _notices.tryEmit("Нужно подключить устройство с прошивкой 0.1.16 или новее")
                return@withLock false
            }
            val bytes = Codec.encode(cmd)
            val code = Codec.cmdCode(bytes)
            if (unconfirmedSettings[code] == epoch) {
                _notices.tryEmit(if (cmd == Cmd.Find) "Для нового сигнала переподключите прибор"
                    else "Сначала переподключитесь и проверьте результат предыдущего изменения")
                return@withLock false
            }
            val reply = CompletableDeferred<Int?>()
            settingBusy.value = true
            var attempted = false
            var confirmed = false
            try {
                val result = withTimeoutOrNull(10_000) {
                    val sent = sendLock.withLock send@{
                        if (target !== transport || epoch != connectionEpoch || ota.busy ||
                            target.state.value != LinkState.CONNECTED || !stillAllowed()
                        ) return@send false
                        settingReply = code to reply
                        // Retrying an accepted write can leave a second ACK in flight.
                        // A late duplicate would be indistinguishable from the next edit.
                        target.sendOnce(bytes, {
                            target === transport && epoch == connectionEpoch && !ota.busy &&
                                _firmwareConfirmed.value && target.state.value == LinkState.CONNECTED && stillAllowed()
                        }) { attempted = true }
                    }
                    // A device ACK still counts if Android accepted our write but the
                    // later GATT completion callback failed or was lost.
                    if (!sent && !attempted) return@withTimeoutOrNull null
                    val detail = logCommand(cmd, bytes)
                    addLog(LogEntry(System.currentTimeMillis(), true, cmdName(bytes), bytes.size, detail))
                    reply.await()
                }
                confirmed = result != null
                // Reordering can invalidate an automatic target in the GATT queue.
                // No write started, so there is no missing acknowledgement to warn about.
                if (cmd is Cmd.ActiveTarget && !attempted && !stillAllowed()) return@withLock false
                if (target !== transport || epoch != connectionEpoch || link.value != LinkState.CONNECTED ||
                    target.state.value != LinkState.CONNECTED || result != Proto.ACK_OK
                ) {
                    if (target === transport && epoch == connectionEpoch) {
                        val message = when {
                            !attempted -> "Команда не отправлена. Попробуйте ещё раз."
                            cmd == Cmd.Find -> when (result) {
                                Proto.ACK_BUSY -> "Прибор сейчас не может подать сигнал"
                                Proto.ACK_UNSUPPORTED -> "Эта прошивка не поддерживает поиск по звуку"
                                Proto.ACK_NOT_BONDED -> "Для звукового сигнала выполните сопряжение"
                                null -> "Прибор не подтвердил сигнал. Повторять автоматически не будем."
                                else -> "Прибор отклонил запрос звукового сигнала"
                            }
                            result == Proto.ACK_BUSY -> "Прибор занят или не смог сохранить настройку. Попробуйте ещё раз."
                            result == Proto.ACK_BAD_ARGS -> "Прибор отклонил значение. Проверьте настройку."
                            result == Proto.ACK_UNSUPPORTED -> "Эта прошивка не поддерживает настройку."
                            result == Proto.ACK_NOT_BONDED -> "Для изменения настройки выполните сопряжение с прибором."
                            else -> "Нет подтверждения изменения от устройства. Переподключитесь и проверьте настройку."
                        }
                        _notices.tryEmit(message)
                    }
                    false
                } else true
            } finally {
                if (attempted && !confirmed) unconfirmedSettings[code] = epoch
                settingReply = null
                settingBusy.value = false
            }
        }
    }
    suspend fun changeIntervals(
        movingSec: Int, campSec: Int, original: DeviceOptions, expectedSession: Long,
    ): Boolean {
        require(movingSec in 1..3600 && campSec in 1..3600)
        fun current(): Boolean {
            val actual = deviceOptions.value ?: return false
            return expectedSession == connectionEpoch && supportsOptions() &&
                original.movingSec == actual.movingSec && original.campSec == actual.campSec
        }
        if (!current()) {
            _notices.tryEmit("Проверьте интервалы заново. Данные прибора изменились.")
            return false
        }
        if (movingSec == original.movingSec && campSec == original.campSec) return true
        if (!changeSetting(Cmd.SetIntervals(movingSec, campSec), ::current)) return false
        if (current()) {
            _deviceOptions.value = deviceOptions.value?.copy(movingSec = movingSec, campSec = campSec)
        }
        _notices.tryEmit("Интервалы записи сохранены на приборе")
        return true
    }

    suspend fun setTemperatureOffset(value: Int): Boolean {
        require(value in -2000..2000)
        val ok=changeSetting(Cmd.TemperatureOffset(value))
        if (ok) { temperatureOffset100.value=value; _notices.tryEmit("Поправка температуры сохранена на устройстве") }
        return ok
    }
    suspend fun setStart(lat: Double,lon: Double): Boolean {
        require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0)
        val hike=hikeStartMs.value?.div(1000) ?: return false
        return changeSetting(Cmd.SetStart(hike,lat,lon)) { hikeStartMs.value?.div(1000) == hike }
    }

    fun supportsHikeTarget(): Boolean = lastInfo?.let {
        it.fwMajor > 0 || it.fwMinor > 1 || (it.fwMinor == 1 && it.fwPatch >= 39)
    } == true

    fun supportsActiveTarget(): Boolean = _firmwareConfirmed.value && lastInfo?.let {
        transport.key == VIRTUAL_ID || it.fwMajor > 0 || it.fwMinor > 1 || (it.fwMinor == 1 && it.fwPatch >= 62)
    } == true

    suspend fun setActiveTarget(expected: HikeStateMsg, position: Pair<Double, Double>?,
        stillSelected: () -> Boolean = { true }): Boolean {
        if (expected.hike <= 0 || expected.revision <= 0 || expected.phase != HikeStateMsg.ACTIVE ||
            position != null && (position.first !in -90.0..90.0 || position.second !in -180.0..180.0)
        ) return false
        val selected = transport
        fun matches(): Boolean {
            val state = lifecycle.value
            return stillSelected() && selected === transport && supportsActiveTarget() && lifecycleFresh.value &&
                link.value == LinkState.CONNECTED && hasFreshStatus() && !lifecyclePending.value &&
                state?.phase == HikeStateMsg.ACTIVE && state.hike == expected.hike &&
                state.revision == expected.revision
        }
        return changeSetting(Cmd.ActiveTarget(expected.hike, expected.revision, position), ::matches) && matches()
    }

    suspend fun setHikeTarget(expected: HikeStateMsg, position: Pair<Double, Double>?): Boolean {
        val selected = transport
        return changeSetting(Cmd.HikeTarget(expected.hike, expected.revision, position)) {
            val state = lifecycle.value
            selected === transport && supportsHikeTarget() && lifecycleFresh.value &&
                state?.hike == expected.hike && state.revision == expected.revision &&
                (state.phase == HikeStateMsg.IDLE || state.phase == HikeStateMsg.ENDED)
        }
    }

    val deviceName: String get() = transport.deviceName

    // Трек и метки копим во внутренних структурах и публикуем пачками:
    // при синхронизации приходят тысячи точек подряд
    // Во время построения снимка на рабочем потоке поступление новых пакетов продолжается.
    private var points = ConcurrentSkipListMap<Long, TrackPoint>()
    private var markMap = ConcurrentSkipListMap<Int, Mark>()
    private val previewRequests = Channel<Unit>(Channel.CONFLATED)
    private var dirtyPoints = false
    private var dirtyMarks = false

    private fun requestPreview(trackChanged: Boolean = false, marksChanged: Boolean = false) {
        if ((!trackChanged || dirtyPoints) && (!marksChanged || dirtyMarks)) return
        dirtyPoints = dirtyPoints || trackChanged
        dirtyMarks = dirtyMarks || marksChanged
        previewRequests.trySend(Unit)
    }

    private fun clearSamples() {
        points = ConcurrentSkipListMap()
        markMap = ConcurrentSkipListMap()
        dirtyPoints = false
        dirtyMarks = false
        track.value = emptyList()
        marks.value = emptyList()
    }
    private var lastSats: SatsMsg? = null
    private var satsReceivedAt: Long? = null
    private fun clearSatellites() {
        lastSats = null
        lastSatsBytes = null
        satsReceivedAt = null
    }
    private var lastInfo: InfoMsg? = null
    private val accelerometer = AccelerometerDiagnostics()
    private var hikeStartSec: Long? = null
    private var hikeCachePending = false
    private var syncAfterInfo = false
    private var altitudePackets = false
    private var powerPackets = false
    private val _archiveProgress = MutableStateFlow(ArchiveProgress())
    val archiveProgress: StateFlow<ArchiveProgress> = _archiveProgress
    private val _archiveArrivals = MutableSharedFlow<List<Pair<String, Long>>>(extraBufferCapacity=8)
    val archiveArrivals: SharedFlow<List<Pair<String, Long>>> = _archiveArrivals
    internal var hasLocalJournal: (String, Long) -> Boolean = { _, _ -> false }
    internal var onArchiveDeleted: (String, Long) -> Unit = { _, _ -> }
    internal var scheduleBackup: () -> Unit = {}
    private val knownCompletions = mutableSetOf<Pair<String, Long>>()
    private var archiveSession: ArchiveSession? = null
    private var archiveJob: Job? = null
    private var repeatArchive = false
    private fun supportsArchive() = lastInfo?.let {
        it.fwMajor > 0 || it.fwMinor > 1 || (it.fwMinor == 1 && it.fwPatch >= 40)
    } == true

    private fun stopArchive() {
        archiveJob?.cancel()
        archiveJob = null
        archiveSession = null
        repeatArchive = false
        _archiveProgress.value = ArchiveProgress()
    }

    internal fun syncArchive() {
        val dao = store ?: return requestLog()
        if (!_firmwareConfirmed.value || link.value != LinkState.CONNECTED || historySync != null) return
        if (archiveJob?.isActive == true) {
            repeatArchive = true
            return
        }
        val epoch = connectionEpoch
        val target = transport
        val key = target.key
        fun connected() = target === transport && epoch == connectionEpoch && target.state.value == LinkState.CONNECTED
        archiveJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val arrivals = mutableListOf<Pair<String, Long>>()
            suspend fun sendArchive(bytes: ByteArray, submitted: (() -> Unit)? = null): Boolean {
                while (connected() && (historySync != null || ota.busy || hikeBusy.value || settingBusy.value)) delay(200)
                return sendLock.withLock {
                    if (!connected()) false
                    else if (submitted == null) target.send(bytes) else target.sendDeletion(bytes, submitted)
                }
            }
            suspend fun remove(hike: Long) {
                if (dao.confirmDeletion(key, hike, hasJournal = hasLocalJournal(key, hike))) {
                    onArchiveDeleted(key, hike)
                } else {
                    _notices.tryEmit("Поход удалён с прибора. Запись сохранена на телефоне")
                }
                if (key != VIRTUAL_ID) scheduleBackup()
            }
            try {
                do {
                    repeatArchive = false
                    val known = if (supportsArchive()) {
                        val session = ArchiveSession(dao, key, send = { sendArchive(it) }, sendDeletion = ::sendArchive,
                        progress = { if (connected()) _archiveProgress.value = it },
                        deleted = { remove(it) }, imported = { hike ->
                            if (knownCompletions.add(key to hike)) arrivals += key to hike
                            if (key != VIRTUAL_ID) scheduleBackup()
                            if (connected() && hike == hikeStartSec) loadHike(key, hike)
                        })
                        archiveSession = session
                        session.run(hikeStartSec)
                    } else emptySet()
                    // Legacy physical firmware can only address one known file at a time.
                    // Artificial demo histories from older apps have no SD inventory.
                    if (!supportsArchive() || key == VIRTUAL_ID) {
                        for (row in dao.pendingDeletions().first()) {
                            if (row.device != key || row.hike == hikeStartSec || row.hike in known) continue
                            if (!connected()) break
                            dao.withDeletionClaim(key, row.hike) { attempt ->
                                val ok = connected() && manageHike(row.hike, true, attempt)
                                if (ok) remove(row.hike)
                                ok
                            }
                        }
                    }
                } while (connected() && repeatArchive)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("SYNC", "Архив не проверен: ${e.message}")
                if (connected()) _archiveProgress.value = _archiveProgress.value.copy(active = false, complete = false, message = "Архив недоступен")
            } finally {
                if (arrivals.isNotEmpty()) _archiveArrivals.tryEmit(arrivals.distinct())
                if (connected() && isActive) {
                    archiveSession = null
                    archiveJob = null
                    requestLog()
                }
            }
        }
        archiveJob?.start()
    }

    private data class PointReplay(val since: Long, val count: Long, val crc: Long)

    private class HistorySync(
        val device: String,
        val hike: Long,
        val since: Long,
        val startedAt: Long,
        val allowFollowUp: Boolean,
        private val replay: PointReplay?,
    ) {
        private val crc = java.util.zip.CRC32()
        private var previous: ByteArray? = null
        private var paired = false
        private var ambiguous = false
        var checkAgain: PointReplay? = null
            private set

        fun point(utc: Long, raw: ByteArray) {
            // Different samples in one second are normal (manual anchor, extra steps
            // at power-off). Equal bytes, three samples or time going backwards need
            // one check. Even a non-adjacent duplicate crosses one such boundary.
            previous?.let { last ->
                val sameSecond = utc == through
                if (utc < through || (sameSecond && (paired || last.contentEquals(raw)))) ambiguous = true
                paired = sameSecond
            }
            previous = raw
            through = utc // last in device order, including a confirmed clock correction
            pointsReceived++
            crc.update(raw.size)
            crc.update(raw)
            // While recording, a valid replay may have acquired a new tail.
            if (replay != null && pointsReceived == replay.count && crc.value == replay.crc) ambiguous = false
        }

        fun verifiedCount(sent: Long): Boolean {
            if (sent != pointsReceived) return false
            if (!ambiguous) return true
            // Local comparison only. SYNC_DONE carries no checksum from the device.
            checkAgain = PointReplay(since, pointsReceived, crc.value)
            return false
        }

        var activityAt = startedAt
        var lastPreviewAt: Long? = null
        var pointsReceived = 0L
        var through = since
        var trackDone = false
        var trackVerified = false
        var marksDone = false
        var marksVerified = false
        val markIds = mutableSetOf<Int>()
        var marksThrough = 0L
    }
    private var historySync: HistorySync? = null
    private var historyTimeout: Job? = null
    private var inMemoryTrackSync: TrackSyncRow? = null
    // Scoped to the loaded markMap. After a process restart replay from zero
    // because a live mark in Room does not prove receipt of older marks.
    private var verifiedMarkTime = 0L

    // A Main.immediate collector may run synchronously inside attach() if already connected.
    // BLE не принимает параллельные записи — команды строго по очереди
    private val sendLock = Mutex()
    private val hikeLock = Mutex()
    private var hikeReply: Triple<Int, Long, CompletableDeferred<Int>>? = null
    val hikeBusy = MutableStateFlow(false)

    private val _markDelivery = MutableStateFlow(MarkDelivery.IDLE)
    internal val markDelivery: StateFlow<MarkDelivery> = _markDelivery
    private var markJob: Job? = null
    private var markReply: CompletableDeferred<Int?>? = null
    private var lastMarkBeforeWrite = 0

    private val storeRetryNeeded = MutableStateFlow(false)

    /** Разрыв отменяет таймер. Повторное подключение начинает новый период без догоняющих команд. */
    private fun pollConnected(periodMs: Long, action: () -> Unit) = scope.launch {
        link.collectLatest { state ->
            if (state != LinkState.CONNECTED) return@collectLatest
            while (isActive) {
                delay(periodMs)
                if (link.value == LinkState.CONNECTED) action()
            }
        }
    }

    init {
        attach(initialTransport)
        pollConnected(1_000) {
            val wasFresh = _statusFresh.value
            _statusFresh.value = hasFreshStatus()
            if (!_statusFresh.value) refreshLive()
            if ((wasFresh && !_statusFresh.value) || accelerometer.expired(elapsedMs())) refreshChecks()
        }
        // Самопроверка на устройстве идёт раз в минуту — INFO перезапрашиваем, чтобы не устаревал
        pollConnected(30_000) { send(Cmd.GetInfo) }
        // «Телефон тут»: без команд 60 с устройство само рвёт связь (gadget-logic.md, 1.3)
        pollConnected(20_000) { sendSession() }
        // Не переписываем восстановленный кэш в простое. Финальная запись при разрыве
        // принудительная, при ошибке её нужно повторить даже без нового соединения.
        if (store != null) scope.launch {
            val writing = combine(link, storeRetryNeeded) { state, retry -> state == LinkState.CONNECTED || retry }
            var interval = 1_000L
            while (isActive) {
                if (link.value != LinkState.CONNECTED && !storeRetryNeeded.value) writing.first { it }
                // Retry a full disk less often. A new connection or a successful forced
                // flush resets the delay. Explicit saves never wait for this timer.
                if (interval > 1_000L && storeRetryNeeded.value) {
                    val epoch = connectionEpoch
                    val reset = withTimeoutOrNull(interval) {
                        combine(link, storeRetryNeeded) { state, retry ->
                            !retry || (state == LinkState.CONNECTED && epoch != connectionEpoch)
                        }.first { it }
                    }
                    if (reset == true) {
                        interval = 1_000L
                        continue
                    }
                } else delay(1_000)
                val connected = link.value == LinkState.CONNECTED
                if (connected || storeRetryNeeded.value) {
                    interval = if (flushPending()) 1_000L else
                        minOf(interval * 2, if (connected) 5_000L else 30_000L)
                } else interval = 1_000L
            }
        }
        scope.launch {
            for (request in previewRequests) {
                delay(150)
                // Ограничиваем только промежуточные снимки большой выгрузки.
                // Запись в Room, подсчёт пакетов и метки продолжаются независимо.
                val sync = historySync
                val deferPreview = sync != null && !sync.trackDone && track.value.size >= 10_000 &&
                    sync.lastPreviewAt?.let { elapsedMs() - it < 1_000 } == true
                // Даже если поток пакетов остановится, отложенный снимок должен выйти.
                if (dirtyPoints && deferPreview) previewRequests.trySend(Unit)
                if (dirtyPoints && !deferPreview) {
                    dirtyPoints = false
                    sync?.lastPreviewAt = elapsedMs()
                    val source = points
                    val zones = blacklist.value
                    val snapshot = withContext(trackContext) {
                        PublishedTrack(excludeBlacklisted(source.values.toList(), zones))
                    }
                    if (source === points) track.value = snapshot
                }
                if (dirtyMarks) {
                    dirtyMarks = false
                    val source = markMap
                    val zones = blacklist.value
                    val snapshot = withContext(trackContext) { excludeBlacklistedMarks(source.values.toList(), zones) }
                    if (source === markMap) marks.value = snapshot
                }
            }
        }
    }

    fun connect() = transport.connect()
    fun disconnect() = transport.disconnect()
    val currentTransport: Transport get() = transport

    /** Сменить источник байтов: старый отключается, данные очищаются (это другое устройство). */
    fun use(t: Transport) {
        if (t === transport || ota.busy) return
        ota.deviceChanged(t.key)
        connectionEpoch++
        markJob?.cancel()
        markReply = null
        _markDelivery.value = MarkDelivery.IDLE
        stopArchive()
        clearHistorySync()
        inMemoryTrackSync = null
        lifecycle.value=null; lifecycleFresh.value=false; lifecyclePending.value=false
        finishLifecycleWait()
        statusReceivedAt = null
        _statusFresh.value = false
        _firmwareConfirmed.value = false
        _deviceOptions.value = null
        _strideOnlyAvailable.value = false
        val previous = stateToSave()
        scope.launch { flushPending(force = true, snapshot = previous) }
        transport.disconnect()
        // Загрузка из базы для прошлого источника могла ещё не закончиться — иначе она допишет
        // его поход (например, эмулятора) в данные нового гаджета
        restoreJob?.cancel()
        linkJob?.cancel()
        incomingJob?.cancel()
        clearSamples()
        verifiedMarkTime = 0L
        lastInfo = null
        // A newly selected or offline transport has no known mounting yet.
        // Keep only the explicit stride, just as on a short INFO response.
        if (pdrOverride == null) {
            _pdrSettings.value = defaultPdr.copy(strideCm = savedStride ?: defaultPdr.strideCm)
        }
        accelerometer.reset()
        compassState.value = null
        navigationState.value = null
        temperatureOffset100.value = null
        settingReply?.second?.complete(null)
        hikeStartSec = null
        hikeCachePending = false
        hikeStartMs.value = null
        status.value = null
        info.value = null
        stats.value = LinkStats()
        log.value = emptyList()
        logSeq = 0L
        resetLogTransfer()
        lastSavedMs = 0L
        receivedForSelectedDevice = false
        lastSeenMs.value = null
        lastStatusBytes = null
        clearSatellites()
        lastInfoBytes = null
        savedWithStatus = false
        attach(t)
    }

    /** Живой или тихий сеанс (приложение на экране или свёрнуто) */
    fun setLive(on: Boolean) {
        val changed = liveWanted != on
        liveWanted = on
        if (link.value != LinkState.CONNECTED) return
        if (changed) sendSession()
        if (changed && on && foreground && !hasFreshStatus()) {
            nextRecoveryAt = elapsedMs() + RECOVERY_INTERVAL_MS
            if (canRefreshLive()) {
                send(Cmd.GetInfo, recovering = true)
                if (supportsGpsPolicy2()) return // The INFO reply already requests fresh evidence.
            }
        }
        // A short trip to the background may not have reached the quiet-session timer.
        if (on && foreground && deferredPositionEpoch == connectionEpoch) sendPhoneEvidence()
    }

    /** Попрощаться: гаджет сразу вернётся к маячку и не будет ждать 60 с */
    fun bye() {
        val target = transport
        val epoch = connectionEpoch
        val background = visibilityEpoch
        fun stillInBackground() = !foreground && !liveWanted && visibilityEpoch == background &&
            target === transport && epoch == connectionEpoch && target.state.value == LinkState.CONNECTED &&
            link.value == LinkState.CONNECTED && !stats.value.syncing && !ota.busy
        if (!stillInBackground()) return
        scope.launch {
            sendLock.withLock {
                val bye = Codec.encode(Cmd.Bye)
                // BYE itself tears down the link. A late retry after returning to the app
                // would close the live session. Retry only an unsubmitted write on a busy stack.
                var submitted = false
                for (attempt in 0..3) {
                    if (attempt > 0) delay(150L * attempt)
                    if (!stillInBackground()) return@launch
                    if (target.sendOnce(bye, ::stillInBackground) { submitted = true } || submitted) break
                }
            }
            delay(300)
            if (stillInBackground()) target.disconnect()
        }
    }

    // ---- Локальная база ----

    private var unreadableIntent = false

    private suspend fun restoreBeforeLive(target: Transport) {
        val dao = store ?: return
        var intentKnown = false
        repeat(2) { attempt ->
            if (transport !== target) return
            try {
                if (!intentKnown) {
                    val pending = dao.hikePending(target.key)
                    if (transport !== target) return
                    lifecyclePending.value = pending != null
                    intentKnown = true
                }
                restore(target.key)
                return
            } catch (e: android.database.sqlite.SQLiteException) {
                if (transport !== target) return
                if (attempt == 0) {
                    delay(250)
                } else {
                    // Accept live readings, but never guess that a pending operation was absent.
                    if (!intentKnown) {
                        unreadableIntent = true
                        lifecyclePending.value = true
                    }
                    AppLog.e("STORE", "Не прочитан кэш прибора: ${e.javaClass.simpleName}")
                    _notices.tryEmit("Не удалось прочитать историю. Проверьте память телефона")
                }
            }
        }
    }

    private suspend fun restore(key: String) {
        val dao = store ?: return
        // A one-shot query uses the device prefix of the primary key. Do not subscribe
        // to the full archive or query the newest row a second time on each switch.
        val (latest, completed) = withContext(trackContext) {
            var revision = Long.MIN_VALUE
            var latest: HikeStateMsg? = null
            val completed = mutableListOf<Long>()
            for (row in dao.deviceHikeStates(key)) {
                val life = runCatching { Codec.decodeMsg(row.data) as? HikeStateMsg }.getOrNull()
                if (life?.phase == HikeStateMsg.ENDED) completed += row.hike
                if (row.revision > revision) {
                    revision = row.revision
                    latest = life
                }
            }
            latest to completed
        }
        if (transport.key != key) return
        // Upgrading from a phone without archive receipts must not replay all past finishes.
        completed.forEach { knownCompletions.add(key to it) }
        lifecycle.value = latest
        val confirmedLog = dao.logThrough(key) ?: 0L
        if (transport.key != key) return
        logSeq = confirmedLog
        val g = dao.gadget(key) ?: return
        if (transport.key != key) return  // источник сменился, пока читали базу
        lastSeenMs.value = g.lastSeenMs
        g.hike?.let { hike ->
            hikeStartSec = hike
            hikeStartMs.value = hike * 1000
            // If loading the saved prefix fails, INFO must reload it before requesting a suffix.
            hikeCachePending = true
            loadHike(key, hike)
            hikeCachePending = false
        }
        lastSatsBytes = g.sats
        lastSats = g.sats?.let { runCatching { Codec.decodeMsg(it) }.getOrNull() as? SatsMsg }
        lastStatusBytes = g.status
        g.status?.let { b -> (runCatching { Codec.decodeMsg(b) }.getOrNull() as? StatusMsg)?.let { status.value = it.toStatus(lastSats) } }
        lastInfoBytes = g.info
        g.info?.let { b ->
            (runCatching { Codec.decodeMsg(b) }.getOrNull() as? InfoMsg)?.let {
                lastInfo = it
                temperatureOffset100.value=it.tempOffset100
                navigationState.value=it.checks.firstOrNull { c -> c.id==10 }?.code
                info.value = buildInfo(it, status.value)
            }
        }
    }

    /** Точки и метки похода из базы в память (то, что уже скачано с гаджета раньше) */
    private suspend fun loadHike(key: String, hike: Long) {
        val dao = store ?: return
        val target = transport
        val (loaded, loadedMarks) = withContext(trackContext) {
            val samples = ConcurrentSkipListMap<Long, TrackPoint>()
            dao.points(key, hike).forEach { row ->
                (runCatching { Codec.decodeMsg(row.data) }.getOrNull() as? PointMsg)?.let {
                    samples[it.timeUtc * 1000] = it.toTrackPoint()
                }
            }
            val labels = ConcurrentSkipListMap<Int, Mark>()
            dao.marks(key, hike).forEach { row ->
                (runCatching { Codec.decodeMsg(row.data) }.getOrNull() as? MarkMsg)?.let {
                    labels[it.id] = it.toMark()
                }
            }
            samples to labels
        }
        if (transport !== target || target.key != key || hike != hikeStartSec) return
        points = loaded
        markMap = loadedMarks
        requestPreview(trackChanged = true, marksChanged = true)
    }

    // Capture the owner and all its readings together, before dispatch or suspension.
    private data class StateToSave(
        val key: String, val hike: Long?, val status: ByteArray?, val sats: ByteArray?,
        val info: ByteArray?, val seen: Long?, val epoch: Long,
    )

    private fun stateToSave() = StateToSave(
        transport.key, hikeStartSec, lastStatusBytes, lastSatsBytes, lastInfoBytes,
        lastSeenMs.value.takeIf { receivedForSelectedDevice }, connectionEpoch,
    )

    private suspend fun flushPending(force: Boolean = false, snapshot: StateToSave = stateToSave()): Boolean {
        return try {
            persist(force = force, snapshot = snapshot)
            storeRetryNeeded.value = false
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!storeRetryNeeded.value) {
                AppLog.e("STORE", "Не удалось записать данные: ${e.javaClass.simpleName}")
                _notices.tryEmit("Данные не сохранены. Проверьте свободное место на телефоне")
                storeRetryNeeded.value = true
            }
            false
        }
    }

    private suspend fun persist(
        force: Boolean = false, checkpoint: TrackSyncRow? = null, snapshot: StateToSave = stateToSave(),
    ) = persistLock.withLock {
        val dao = store ?: return@withLock
        val key = snapshot.key
        val firstStatus = !savedWithStatus && snapshot.status != null
        if (key != "none" && snapshot.seen != null &&
            (force || firstStatus || key in pendingStates || System.currentTimeMillis() - lastSavedMs > 30_000)) {
            pendingStates[key] = snapshot
        }
        val pts: List<PointRow>
        val mks: List<MarkRow>
        val lgs: List<GadgetLogRow>
        synchronized(pendingPoints) {
            pts = ArrayList(pendingPoints); pendingPoints.clear()
            mks = ArrayList(pendingMarks); pendingMarks.clear()
            lgs = ArrayList(pendingLogs); pendingLogs.clear()
        }
        // Each DAO call commits independently. If a later table fails, retry
        // only work whose commit is still unknown, ahead of any new arrivals.
        var pointsSaved = false
        var marksSaved = false
        try {
            if (checkpoint != null) dao.saveTrackSync(pts, checkpoint)
            else if (pts.isNotEmpty()) dao.putPoints(pts)
            pointsSaved = true
            if (mks.isNotEmpty()) dao.putMarks(mks)
            marksSaved = true
            if (lgs.isNotEmpty()) dao.putGadgetLog(lgs)
        } catch (e: Exception) {
            synchronized(pendingPoints) {
                if (!pointsSaved) pendingPoints.addAll(0, pts)
                if (!marksSaved) pendingMarks.addAll(0, mks)
                pendingLogs.addAll(0, lgs)
            }
            throw e
        }
        val states = pendingStates.values.iterator()
        while (states.hasNext()) {
            val item = states.next()
            dao.saveState(item.key, item.hike, item.status, item.sats, item.info, checkNotNull(item.seen))
            states.remove()
            if (transport.key == item.key && connectionEpoch == item.epoch) {
                lastSavedMs = System.currentTimeMillis()
                savedWithStatus = item.status != null
            }
        }
    }

    // Ожидание ответа относится только к этому соединению. Запись о неподтверждённой
    // команде остаётся до свежего снимка от прибора, в том числе при быстром возврате.
    private fun finishLifecycleWait() {
        val reply = lifecycleReply
        lifecycleReply = null
        reply?.second?.complete(null)
    }

    private fun attach(t: Transport) {
        transport = t
        altitudePackets = false
        powerPackets = false
        unreadableIntent = false
        restoreJob = if (store != null && t !== NoTransport) scope.launch { restoreBeforeLive(t) } else null
        linkJob = scope.launch {
            t.state.collect { st ->
                // Notifications have a large buffer and most carry no request ID. Discard
                // the old subscription, including its queued packets, at a link boundary.
                incomingJob?.cancel()
                incomingJob = null
                val was = link.value
                if (st != was) {
                    connectionEpoch++
                    clearSatellites()
                    settingReply?.second?.complete(null)
                    markReply?.complete(null)
                    _markDelivery.compareAndSet(MarkDelivery.UNKNOWN, MarkDelivery.CHECK_LIST)
                    resetLogTransfer()
                    finishLifecycleWait()
                    stopArchive()
                    altitudePackets = false
                    powerPackets = false
                    lifecycleFresh.value=false
                    statusReceivedAt = null
                    nextRecoveryAt = elapsedMs() + STATUS_FRESH_MS
                    accelerometer.reset(keepConfirmedFailure = true)
                    _statusFresh.value = false
                    _firmwareConfirmed.value = false
                    _deviceOptions.value = null
                    _strideOnlyAvailable.value = false
                }
                link.value = st
                if(st!=was)ota.connection(st==LinkState.CONNECTED)
                if (st != was) AppLog.i("BLE", "${t.deviceName}: ${was.title} → ${st.title}")
                if (st == LinkState.CONNECTED) {
                    val epoch = connectionEpoch
                    // Subscribe before GET_INFO, even with an immediate transport reply.
                    incomingJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        t.incoming.collect { packet ->
                            restoreJob?.join()
                            if (t === transport && epoch == connectionEpoch && t.state.value == LinkState.CONNECTED)
                                onPacket(packet)
                        }
                    }
                    onConnected(epoch)
                } else if (was == LinkState.CONNECTED) {
                    // StateFlow can conflate DISCONNECTED followed by CONNECTING.
                    historySync?.let {
                        AppLog.i("SYNC", "Связь закрыта до окончания выгрузки. Получено точек: ${it.pointsReceived}")
                    }
                    clearHistorySync()
                    // Room may still be flushing when the next connection is established.
                    // Keep the snapshot's owner and serialize writes via persistLock.
                    val snapshot = stateToSave()
                    scope.launch { flushPending(force = true, snapshot = snapshot) }
                }
            }
        }
    }

    // ---- Команды ----

    suspend fun manageHike(hike: Long, delete: Boolean): Boolean = manageHike(hike, delete, null)

    private suspend fun manageHike(hike: Long, delete: Boolean, attempt: DeletionAttempt?): Boolean = hikeLock.withLock {
        val selected = transport
        if (link.value != LinkState.CONNECTED || stats.value.syncing) {
            _notices.tryEmit("Подключитесь к устройству и дождитесь окончания синхронизации")
            return@withLock false
        }
        if (!delete && supportsLifecycle()) {
            _notices.tryEmit("Завершение и начало нового похода теперь выполняются отдельно")
            return@withLock false
        }
        val code = if (delete) Proto.CMD_DELETE_HIKE else Proto.CMD_NEW_HIKE
        val cmd = if (delete) Cmd.DeleteHike(hike) else Cmd.NewHike(hike)
        val reply = CompletableDeferred<Int>()
        hikeBusy.value = true
        hikeReply = Triple(code, hike, reply)
        try {
            val sent = sendLock.withLock {
                if (selected !== transport) false
                else if (attempt != null) selected.sendDeletion(Codec.encode(cmd)) { attempt.submitted = true }
                else selected.send(Codec.encode(cmd))
            }
            val result = if (sent) withTimeoutOrNull(15_000) { reply.await() } else null
            if (result != null && result != Proto.ACK_OK) attempt?.submitted = false
            if (transport !== selected || result != Proto.ACK_OK) {
                _notices.tryEmit(when (result) {
                    Proto.ACK_UNSUPPORTED -> "Обновите прошивку до 0.1.13 для управления походами"
                    Proto.ACK_BUSY -> "Устройство занято, поход ещё текущий или SD недоступна. Дождитесь синхронизации и повторите"
                    else -> "Нет подтверждения устройства. Поход в телефоне не удалён; переподключитесь перед повтором"
                })
                return@withLock false
            }
            persist(force = true)
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AppLog.e("HIKE", "операция с походом не завершена: ${e.message}")
            _notices.tryEmit("Не удалось завершить операцию. Копия в телефоне не удалена")
            false
        } finally {
            hikeReply = null
            hikeBusy.value = false
        }
    }

    private fun sendPhoneEvidence() {
        if (!currentPeerKnown || transport.key == VIRTUAL_ID || ota.busy) return
        if (!foreground) {
            // Save only the fact that a request was skipped. Never cache coordinates for resume.
            deferredPositionEpoch = connectionEpoch
            return
        }
        deferredPositionEpoch = null
        val fix = phonePosition?.invoke() ?: return
        if (fix.ageMs !in 0L..30_000L) return
        val packet = if (supportsGpsPolicy2()) {
            Cmd.PhoneEvidence(fix.lat, fix.lon, fix.accuracyM, fix.ageMs, fix.provider)
        } else Cmd.PhonePos(fix.lat, fix.lon, fix.accuracyM)
        send(packet, phoneFix = fix)
    }

    fun supportsGpsPolicy2()=lastInfo?.let{it.fwMajor>0||it.fwMinor>1||(it.fwMinor==1&&it.fwPatch>=25)}==true

    private fun recordControlsAllowed() = !supportsLifecycle() ||
        (lifecycleFresh.value && lifecycle.value?.phase==HikeStateMsg.ACTIVE)

    suspend fun changeHike(
        action: Int,
        expected: HikeStateMsg? = lifecycle.value,
        expectedSession: Long = connectionEpoch,
    ): Boolean = hikeLock.withLock {
        // Hike numbers and revisions can coincide across devices, including two empty logs.
        if (ota.busy || expectedSession != connectionEpoch) return@withLock false
        val current=lifecycle.value
        if (!supportsLifecycle() || current==null || expected==null || expected.hike!=current.hike || expected.revision!=current.revision || !lifecycleFresh.value || !hasFreshStatus() ||
            lifecyclePending.value || stats.value.syncing) {
            _notices.tryEmit("Подключитесь и дождитесь состояния похода и окончания синхронизации")
            return@withLock false
        }
        val target=transport
        val epoch=connectionEpoch
        val operation=(java.util.UUID.randomUUID().leastSignificantBits and 0xffffffffL).coerceAtLeast(1)
        val command=Cmd.HikeAction(action,current.hike,current.revision,operation)
        val bytes=Codec.encode(command)
        val reply=CompletableDeferred<HikeStateMsg?>()
        lifecycleReply=operation to reply
        hikeBusy.value=true
        var journaled = false
        var submitted = false
        try {
            // Remember whether Room committed even if the screen closes during the write.
            withContext(NonCancellable) {
                store?.putHikePending(HikePendingRow(target.key, bytes))
                journaled = true
            }
            currentCoroutineContext().ensureActive()
            if (target !== transport || epoch != connectionEpoch) return@withLock false
            lifecyclePending.value = true
            fun allowed(): Boolean {
                val state = lifecycle.value
                return target === transport && epoch == connectionEpoch && !ota.busy && !stats.value.syncing &&
                    hasFreshStatus() && lifecycleFresh.value && state?.revision == current.revision &&
                    state.hike == current.hike && state.phase == current.phase
            }
            val result = withTimeoutOrNull(15_000) {
                sendLock.withLock {
                    for (attempt in 0..3) {
                        if (attempt > 0) delay(150L * attempt)
                        if (!allowed()) break
                        val sent = target.sendOnce(bytes, ::allowed) { submitted = true }
                        if (sent) submitted = true
                        if (submitted) break
                    }
                }
                // A failed GATT callback cannot invalidate a correlated firmware response.
                if (submitted) reply.await() else null
            }
            if (!submitted) {
                _notices.tryEmit("Команда похода не отправлена. Проверьте связь и состояние похода")
                false
            } else if (target!==transport || epoch!=connectionEpoch || result==null) {
                _notices.tryEmit("Результат не подтверждён. Подключитесь и проверьте состояние похода; команда не будет повторена автоматически.")
                false
            } else {
                store?.clearHikePending(target.key)
                if (target === transport) lifecyclePending.value=false
                if (result.result!=Proto.ACK_OK) {
                    _notices.tryEmit("Действие не выполнено: состояние изменилось, устройство занято или данные не удалось сохранить. Проверьте SD и повторите после обновления.")
                    false
                } else {
                    // The live header shows start, pause and resume. An ACK cannot guarantee ongoing SD writes.
                    if (result.phase == HikeStateMsg.ENDED) {
                        _notices.tryEmit("Поход завершён и сохранён на устройстве")
                    }
                    true
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            _notices.tryEmit("Не удалось подтвердить операцию похода. Проверьте состояние после подключения.")
            false
        } finally {
            lifecycleReply = null
            try {
                if (journaled && !submitted) withContext(NonCancellable) {
                    store?.clearHikePending(target.key)
                    if (target === transport) lifecyclePending.value = false
                }
            } catch (_: android.database.sqlite.SQLiteException) {
                // Leave the safety interlock in place until the next authoritative snapshot.
                _notices.tryEmit("Проверьте память телефона и переподключитесь к прибору")
            } finally {
                hikeBusy.value = false
            }
        }
    }

    private fun send(
        cmd: Cmd,
        requireFreshStatus: Boolean = false,
        recovering: Boolean = false,
        phoneFix: PhoneLocation.Fix? = null,
    ) {
        if(ota.busy && cmd !is Cmd.Session && cmd !is Cmd.GetInfo)return
        if (requireFreshStatus && (!hasFreshStatus() || !recordControlsAllowed())) {
            _notices.tryEmit("Подключите устройство и дождитесь свежих показаний")
            return
        }
        val target=transport
        val epoch=connectionEpoch
        val queuedAt=elapsedMs()
        val visibility = visibilityEpoch
        // RECORD and CLAP carry no hike identity. A newer active hike or a
        // fresh STATUS on return cannot validate a tap from an earlier screen.
        val button = if (cmd is Cmd.Record || cmd == Cmd.Clap) markDestination else null
        scope.launch {
            var bytes = Codec.encode(cmd)
            var submitted = false
            if (sendLock.withLock {
                if (target !== transport || epoch != connectionEpoch) return@launch
                if (recovering && (visibility != visibilityEpoch || !canRefreshLive() ||
                        elapsedMs() - queuedAt >= RECOVERY_INTERVAL_MS)) return@launch
                // Re-evaluate the live/quiet choice after waiting behind other BLE writes.
                if (cmd is Cmd.Session) bytes = Codec.encode(session())
                // Upgrade an existing request, including the periodic refresh.
                if (cmd == Cmd.GetInfo && !ota.busy && supportsOptions()) bytes = Codec.encode(Cmd.ReadOptions)
                if (cmd is Cmd.SyncLog && !canReadLog()) {
                    logTransfer = null
                    clearLogProgress()
                    return@launch
                }
                if (phoneFix != null) {
                    // Android may retry inside GATT, including after a long bonding prompt.
                    // Recheck identity, access and elapsed age at each actual write.
                    fun prepare(): ByteArray? {
                        if (target !== transport || epoch != connectionEpoch ||
                            visibility != visibilityEpoch || !foreground) return null
                        val age = phoneFix.ageMs + (elapsedMs() - queuedAt).coerceAtLeast(0)
                        if (age !in 0L..30_000L || !phonePositionAllowed(phoneFix)) return null
                        if (cmd is Cmd.PhoneEvidence) bytes = Codec.encode(cmd.copy(ageMs = age))
                        return bytes
                    }
                    val sent = if (target is BleTransport) target.sendCurrent(::prepare)
                        else prepare()?.let { target.send(it) }
                    if (sent != null) return@withLock sent
                    if (target === transport && epoch == connectionEpoch &&
                        (visibility != visibilityEpoch || !foreground)) sendPhoneEvidence()
                    return@launch
                }
                if (button != null) {
                    fun allowed() = target === transport && button == markDestination && visibility == visibilityEpoch &&
                        foreground && !ota.busy && !hikeBusy.value && !lifecyclePending.value &&
                        elapsedMs() - queuedAt in 0 until STATUS_FRESH_MS && hasFreshStatus() && recordControlsAllowed() &&
                        (!supportsLifecycle() || lifecycle.value?.hike == hikeStartSec)
                    // Retry a busy local stack only before it accepts the write.
                    // A missing GATT result cannot justify a second clap or pause.
                    for (attempt in 0..3) {
                        if (attempt > 0) delay(150L * attempt)
                        if (!allowed()) return@withLock false
                        val sent = target.sendOnce(bytes, ::allowed) { submitted = true }
                        if (sent || submitted) return@withLock sent
                    }
                    return@withLock false
                }
                (!requireFreshStatus || (hasFreshStatus() && recordControlsAllowed())) && target.send(bytes)
            }) {
                addLog(LogEntry(System.currentTimeMillis(), true, cmdName(bytes), bytes.size, logCommand(cmd, bytes)))
                stats.value = stats.value.copy(packetsOut = stats.value.packetsOut + 1)
            } else {
                if (cmd is Cmd.SyncLog && epoch == connectionEpoch) {
                    logTransfer = null
                    clearLogProgress()
                }
                if (button != null) {
                    if (target === transport && epoch == connectionEpoch && visibility == visibilityEpoch && foreground) {
                        _notices.tryEmit(if (submitted) "Нет подтверждения. Проверьте запись и метки перед повтором."
                            else "Команда не отправлена. Проверьте связь и состояние похода.")
                    }
                    return@launch
                }
                AppLog.w("BLE", "команда ${cmdName(bytes)} не ушла: нет связи")
                _notices.tryEmit(if (requireFreshStatus) "Команда не отправлена: дождитесь свежих показаний устройства"
                    else "Устройство не подключено")
            }
        }
    }

    internal val markDestination: MarkDestination
        get() = MarkDestination(connectionEpoch, hikeStartMs.value, lifecycle.value?.revision)

    internal fun markBlocker(): String? {
        val life = lifecycle.value
        val st = status.value
        return when {
            link.value != LinkState.CONNECTED || transport.state.value != LinkState.CONNECTED ->
                "Подключите устройство, чтобы поставить метку"
            !foreground || !hasFreshStatus() || st == null || !_firmwareConfirmed.value ->
                "Ждём свежие показания устройства"
            ota.busy || hikeBusy.value || lifecyclePending.value || settingBusy.value ->
                "Дождитесь окончания операции на устройстве"
            supportsLifecycle() && (!lifecycleFresh.value || life == null) -> "Уточняем состояние похода"
            hikeStartSec == null || (supportsLifecycle() && life?.phase != HikeStateMsg.ACTIVE) ->
                "Метки доступны во время активного похода"
            supportsLifecycle() && life?.hike != hikeStartSec -> "Уточняем номер похода"
            !st.recording -> "Возобновите запись похода для установки меток"
            st.sdOk != true || st.alerts and Proto.AL_SD_ERROR != 0 -> "Проверьте карту SD на устройстве"
            else -> null
        }
    }

    override fun addMark(type: MarkType, text: String) {
        submitMark(type, text, markDestination)
    }

    /** Claim the slot synchronously: two clicks can arrive before a coroutine or recomposition runs. */
    internal fun submitMark(type: MarkType, text: String, expected: MarkDestination): Boolean {
        if (_markDelivery.value.blocked) return false
        if (Codec.markTextBytes(text) !in 0..Proto.MAX_TEXT || text.any { it.isISOControl() }) {
            _markDelivery.value = MarkDelivery.INVALID
            return false
        }
        if (expected != markDestination || markBlocker() != null) {
            _markDelivery.value = MarkDelivery.NOT_SENT
            return false
        }
        val target = transport
        val visibility = visibilityEpoch
        val queuedAt = elapsedMs()
        val bytes = Codec.encode(Cmd.Mark(type.ordinal, text))
        fun allowed() = target === transport && expected == markDestination && visibility == visibilityEpoch &&
            elapsedMs() - queuedAt in 0..2_000L && markBlocker() == null

        _markDelivery.value = MarkDelivery.PENDING
        markJob = scope.launch {
            val reply = CompletableDeferred<Int?>()
            var submitted = false
            val result = try {
                withTimeoutOrNull(8_000L) {
                    sendLock.withLock {
                        if (allowed()) {
                            target.sendOnce(bytes, ::allowed) {
                                lastMarkBeforeWrite = markMap.lastEntry()?.key ?: 0
                                submitted = true
                                markReply = reply
                            }
                        }
                    }
                    // GATT success only acknowledges the write. A device ACK can arrive even if
                    // the Android completion callback was lost or returned an error.
                    if (submitted) reply.await() else null
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                null
            } finally {
                if (markReply === reply) markReply = null
            }
            if (target !== transport) return@launch
            if (submitted) {
                addLog(LogEntry(System.currentTimeMillis(), true, cmdName(bytes), bytes.size, "Скрыто"))
                stats.value = stats.value.copy(packetsOut = stats.value.packetsOut + 1)
            }
            // A late ACK cannot be matched to another MARK on this connection. Wait for a new
            // connection after uncertain delivery. History events remain the only source of rows.
            _markDelivery.value = when {
                !submitted -> MarkDelivery.NOT_SENT
                expected.generation != connectionEpoch -> MarkDelivery.CHECK_LIST
                result == null -> MarkDelivery.UNKNOWN
                expected != markDestination -> MarkDelivery.CHECK_LIST
                result == Proto.ACK_OK -> MarkDelivery.ACCEPTED
                result == Proto.ACK_BUSY -> MarkDelivery.BUSY
                else -> MarkDelivery.REJECTED
            }
            if (_markDelivery.value == MarkDelivery.ACCEPTED) {
                delay(1_500L)
                val missing = expected == markDestination && (markMap.lastEntry()?.key ?: 0) <= lastMarkBeforeWrite
                val next = if (missing) MarkDelivery.AWAITING_ROW else MarkDelivery.IDLE
                if (_markDelivery.compareAndSet(MarkDelivery.ACCEPTED, next) && missing) {
                    _notices.tryEmit(requireNotNull(next.message))
                }
            }
        }
        return true
    }

    override fun clap() = send(Cmd.Clap, requireFreshStatus = true)
    override fun setRecording(on: Boolean) {
        if (!hasFreshStatus() || !recordControlsAllowed()) {
            _notices.tryEmit("Подключите устройство и дождитесь свежих показаний")
            return
        }
        send(Cmd.Record(on), requireFreshStatus = true)
        if (on) sendPhoneEvidence()
        // On resume the recording STATUS triggers a fresh check. Requesting it
        // earlier could just return the paused result again.
        if (!on || !accelerometer.rechecksOnResume) send(Cmd.GetInfo)
    }
    override fun findDevice() = send(Cmd.Find)

    // Unlike the raw command, the on-screen action must never repeat an
    // unacknowledged sound, or start after leaving this connection.
    private val findMutex = Mutex()
    private var lastFind: Long? = null
    internal suspend fun ringConnectedDevice(device: String, session: Long): Boolean {
        if (!findMutex.tryLock()) return false
        try {
            val tapped = elapsedMs()
            val visible = visibilityEpoch
            fun sameDevice() = visible == visibilityEpoch && foreground &&
                session == connectionEpoch && device != VIRTUAL_ID && device == transport.key &&
                link.value == LinkState.CONNECTED && transport.state.value == LinkState.CONNECTED &&
                _firmwareConfirmed.value && !ota.busy
            if (!sameDevice() || lastFind?.let { tapped - it in 0 until 4_000L } == true) return false
            val accepted = changeSetting(Cmd.Find) {
                sameDevice() && elapsedMs() - tapped in 0 until 2_000L
            }
            if (accepted) lastFind = elapsedMs()
            return accepted && sameDevice()
        } finally {
            findMutex.unlock()
        }
    }


    fun achievementChime() {
        val supported=lastInfo?.let {it.fwMajor>0 || it.fwMinor>1 || (it.fwMinor==1&&it.fwPatch>=17)}==true
        if(supported && status.value?.recording==true) send(Cmd.AchievementChime, requireFreshStatus = true)
    }

    fun setBlacklistRadius(index: Int, radiusM: Int) {
        require(index in blacklist.value.indices && radiusM in 100..50000)
        requestPreview(trackChanged = true, marksChanged = true)
        blacklist.value = blacklist.value.mapIndexed { i, p -> if (i == index) p.copy(radiusM = radiusM) else p }
        if (link.value == LinkState.CONNECTED && currentPeerKnown) {
            send(blacklistCommand())
        }
    }

    fun refreshInfo() = send(Cmd.GetInfo)

    private fun canRefreshLive() = foreground && liveWanted && !ota.busy &&
        link.value == LinkState.CONNECTED && transport.state.value == LinkState.CONNECTED &&
        !hasFreshStatus() && restoreJob?.isActive != true && archiveJob?.isActive != true &&
        !hikeBusy.value && !settingBusy.value && (!stats.value.syncing || supportsLogPages())

    /** Reassert the current session without restarting a transfer or inventing fresh readings. */
    fun refreshLive() {
        val now = elapsedMs()
        if (now < nextRecoveryAt || !canRefreshLive()) return
        nextRecoveryAt = now + RECOVERY_INTERVAL_MS
        AppLog.d("LINK", "Нет свежего STATUS, повторяю запрос показаний")
        send(session(), recovering = true)
        if (!stats.value.syncing) send(Cmd.GetInfo, recovering = true)
    }

    private fun onConnected(epoch: Long) = scope.launch {
        // Сначала дочитать базу: тогда догрузим только то, чего в телефоне ещё нет
        restoreJob?.join()
        if (epoch != connectionEpoch || transport.state.value != LinkState.CONNECTED) return@launch
        syncAfterInfo = true
        stats.value = stats.value.copy(lastSeq = null, syncing = false)
        val now = System.currentTimeMillis()
        val tz = java.util.TimeZone.getDefault().getOffset(now) / 60_000
        send(Cmd.SetTime(now / 1000, tz))
        // Дальше — по ответу INFO: понять, тот же ли поход, и догрузить недостающее
        send(Cmd.GetInfo)
    }

    private fun clearHistorySync(keepSyncing: Boolean = false) {
        historyTimeout?.cancel()
        historyTimeout = null
        historySync = null
        if (!keepSyncing) {
            stats.value = stats.value.copy(syncing = false)
            if (_transfer.value?.stage != TransferStage.LOG) _transfer.value = null
        }
    }

    private fun session() = Cmd.Session(
        live = liveWanted && !stats.value.syncing,
        includeAltitude = altitudePackets,
        includePower = powerPackets,
        statusOnly = liveWanted && stats.value.syncing && supportsLogPages(),
    )

    private fun sendSession() = send(session())

    private fun clearLogProgress() {
        logRows = 0
        if (_transfer.value?.stage == TransferStage.LOG) _transfer.value = null
    }

    private fun resetLogTransfer() {
        pageJob?.cancel()
        pageJob = null
        logTransfer = null
        deferLegacyLog = false
        clearLogProgress()
    }

    private fun canReadLog() = !deferLegacyLog && !ota.busy && !stats.value.syncing &&
        archiveJob?.isActive != true && !hikeBusy.value && !settingBusy.value &&
        link.value == LinkState.CONNECTED && transport.state.value == LinkState.CONNECTED

    private fun requestLog(retry: Boolean = false, gap: Long? = null) {
        if (!canReadLog() || pageJob?.isActive == true) return
        val now = elapsedMs()
        val previous = logTransfer
        if (previous != null) {
            if (now - previous.lastActivityMs < 30_000) return
            logTransfer = null
            clearLogProgress()
            if (previous.largeLegacyBatch(previous.received)) {
                deferLegacyLog = true
                AppLog.w("SYNC", "Нет подтверждения большого журнала. Продолжим при подключении")
                return
            }
        }
        val limit = if (supportsLogPages()) Proto.MAX_LOG_PAGE else null
        logTransfer = LogTransfer(logSeq, now, retry, gap, limit)
        send(Cmd.SyncLog(logSeq, limit))
    }

    private fun nextLogPage() {
        // Leave the command queue free for a finish, settings, or another hike.
        pageJob = scope.launch {
            delay(180)
            pageJob = null
            if (canReadLog() && liveWanted) requestLog() else clearLogProgress()
        }
    }

    private suspend fun finishLog(sent: Long) {
        val batch = logTransfer ?: return
        logTransfer = null
        val outcome = batch.finish(sent)
        val more = !outcome.incomplete && batch.limit?.toLong() == sent && outcome.through > logSeq
        if (!more) clearLogProgress()
        val epoch = connectionEpoch
        val key = transport.key
        if (outcome.through > logSeq) {
            // Сначала строки. Сбой между этими записями вызовет только безопасный повтор
            // (ключ device,seq уникален), но не пропуск после перезапуска.
            val saved = flushPending()
            if (epoch != connectionEpoch) return
            if (!saved) return clearLogProgress()
            try {
                store?.saveLogThrough(LogSyncRow(key, outcome.through))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (epoch == connectionEpoch) clearLogProgress()
                AppLog.e("SYNC", "Не удалось сохранить позицию журнала: ${e.javaClass.simpleName}")
                return
            }
            if (epoch != connectionEpoch) return
            logSeq = outcome.through
        }
        when {
            outcome.repeat -> {
                AppLog.w("SYNC", "Неполная выгрузка журнала. Повтор после строки $logSeq")
                requestLog(retry = true, gap = outcome.gap)
            }
            outcome.incomplete -> {
                if (batch.largeLegacyBatch(sent)) deferLegacyLog = true
                AppLog.w("SYNC", "Журнал получен не полностью. Продолжим со строки $logSeq")
            }
            outcome.gap != null -> AppLog.w("SYNC", "Прибор не выдал строку журнала ${outcome.gap}. Число пакетов совпало")
        }
        if (more) nextLogPage()
    }

    private suspend fun startHistorySync(
        hike: Long, allowFollowUp: Boolean = true, replay: PointReplay? = null,
    ) {
        if (historySync != null || ota.busy) return
        val key = transport.key
        val epoch = connectionEpoch
        pageJob?.cancel()
        clearLogProgress()
        _transfer.value = TransferProgress(TransferStage.TRACK)
        stats.value = stats.value.copy(syncing = true)
        val needsAltitudeBackfill = altitudePackets && points.values.any { it.relativeAltitudeM == null }
        val since = replay?.since ?: if (needsAltitudeBackfill) 0L else store?.trackSyncThrough(key, hike)
            ?: inMemoryTrackSync?.takeIf { it.device == key && it.hike == hike }?.throughUtc
            ?: 0L
        if (epoch != connectionEpoch || key != transport.key || hike != hikeStartSec) return
        val sync = HistorySync(key, hike, since, elapsedMs(), allowFollowUp, replay)
        historySync = sync
        AppLog.i("SYNC", when {
            !allowFollowUp -> "Повторная выгрузка истории"
            since == 0L -> "Выгрузка истории с начала похода"
            else -> "Догрузка истории от последней подтверждённой точки"
        })
        // POINT uses the same packet for history and live data. Keep the live stream
        // quiet until SYNC_DONE so its count describes the batch unambiguously.
        sendSession()
        send(Cmd.SyncTrack(since))
        // A live mark can arrive beyond a hole in the previous batch.
        send(Cmd.SyncMarks(verifiedMarkTime))
        historyTimeout = scope.launch {
            while (historySync === sync) {
                delay(HISTORY_IDLE_TIMEOUT_MS)
                if (historySync === sync && elapsedMs() - sync.activityAt >= HISTORY_IDLE_TIMEOUT_MS) {
                    clearHistorySync()
                    sendSession()
                    syncArchive()
                    AppLog.w("SYNC", "Выгрузка прервана по тайм-ауту. Точек: ${sync.pointsReceived}. Конец трека: ${sync.trackDone}, конец меток: ${sync.marksDone}")
                    _notices.tryEmit("История загружена не полностью. Догрузка продолжится при подключении.")
                }
            }
        }
    }

    private suspend fun onHistoryDone(msg: SyncDoneMsg) {
        val sync = historySync ?: return
        if (msg.what != Proto.CMD_SYNC_TRACK && msg.what != Proto.CMD_SYNC_MARKS) return
        sync.activityAt = elapsedMs()
        when (msg.what) {
            Proto.CMD_SYNC_TRACK -> {
                if (sync.trackDone) return
                sync.trackDone = true
                _transfer.value = TransferProgress(TransferStage.MARKS, sync.markIds.size.toLong())
                if (sync.verifiedCount(msg.count)) {
                    // Periodic saves and this final write share one lock. The marker
                    // only advances in the transaction that stores the last batch.
                    try {
                        val checkpoint = TrackSyncRow(sync.device, sync.hike, sync.through)
                        if (store == null) inMemoryTrackSync = checkpoint
                        else persist(checkpoint = checkpoint)
                        sync.trackVerified = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.e("SYNC", "Не удалось сохранить выгрузку трека: ${e.message}")
                    }
                } else if (msg.incomplete) {
                    AppLog.w("SYNC", "Прибор не дочитал трек. Получено точек: ${sync.pointsReceived}")
                } else if (sync.checkAgain != null) {
                    AppLog.w("SYNC", "Повтор точки или перевод часов. Выгрузка требует сверки")
                } else {
                    AppLog.w("SYNC", "Устройство отправило ${msg.count} точек, телефон получил ${sync.pointsReceived}")
                }
            }
            Proto.CMD_SYNC_MARKS -> {
                sync.marksDone = true
                sync.marksVerified = msg.count == sync.markIds.size.toLong()
                if (sync.marksVerified) verifiedMarkTime = maxOf(verifiedMarkTime, sync.marksThrough)
            }
        }
        if (historySync !== sync || !sync.trackDone || !sync.marksDone) return
        val fetchTail = elapsedMs() - sync.startedAt >= HISTORY_IDLE_TIMEOUT_MS
        if (sync.allowFollowUp && (!sync.trackVerified || !sync.marksVerified || fetchTail)) {
            clearHistorySync(keepSyncing = true)
            startHistorySync(sync.hike, allowFollowUp = false, replay = sync.checkAgain)
        } else {
            clearHistorySync()
            if (!sync.trackVerified || !sync.marksVerified) {
                _notices.tryEmit("История загружена не полностью. Догрузка продолжится при подключении.")
            } else {
                AppLog.i("SYNC", "Выгрузка истории завершена. Точек в последней порции: ${sync.pointsReceived}")
            }
            sendSession()
            syncArchive()
            if (!supportsArchive() && sync.trackVerified && sync.marksVerified &&
                lifecycle.value?.phase == HikeStateMsg.ENDED && lifecycle.value?.hike == sync.hike) {
                if (!flushPending(force = true)) return
                if (knownCompletions.add(sync.device to sync.hike)) {
                    scheduleBackup()
                    _archiveArrivals.tryEmit(listOf(sync.device to sync.hike))
                }
            }
        }
    }

    // ---- Входящие пакеты ----

    private suspend fun onPacket(p: Packet) {
        com.vabugeode.app.protocol.ArchiveWire.reply(p.data)?.let {
            archiveSession?.receive(it)
            return
        }
        if(p.data.size>=2&&(p.data[1].toInt() and 255)==com.vabugeode.app.protocol.OtaWire.QUERY){
            runCatching{com.vabugeode.app.protocol.OtaWire.decode(p.data)}.onSuccess{ota.receive(it)}
            return
        }
        val msg = try {
            Codec.decodeMsg(p.data)
        } catch (e: ProtocolException) {
            AppLog.e("PROTO", "не разобран пакет ${p.data.size} Б: ${e.message}")
            addLog(LogEntry(System.currentTimeMillis(), false, e.message ?: "ошибка", p.data.size, "Содержимое скрыто", error = true))
            stats.value = stats.value.copy(errors = stats.value.errors + 1)
            return
        }
        if(msg is AckMsg && msg.cmd in 0x30..0x35 && msg.result==Proto.ACK_UNSUPPORTED)ota.unsupported()
        val s = stats.value
        stats.value = s.copy(packetsIn = s.packetsIn + 1, bytesIn = s.bytesIn + p.data.size)
        receivedForSelectedDevice = true
        lastSeenMs.value = System.currentTimeMillis()
        // STATUS, POINT и LOG идут потоком — в журнал пишем не каждый, иначе он забьётся
        val noisy = msg is PointMsg || msg is LogMsg || (msg is StatusMsg && msg.seq % 10 != 0)
        if (!noisy) addLog(LogEntry(System.currentTimeMillis(), false, msgName(msg), p.data.size,
            when (msg) {
                is MarkMsg -> "Скрыто"
                is StatusMsg -> {
                    // All v2 STATUS variants have the same 12-byte prefix followed
                    // by lat/lon i32. Leave the other bytes available for diagnosis.
                    p.data.copyOfRange(0, 12).toHex() + " ** ** ** ** ** ** ** ** " +
                        p.data.copyOfRange(20, p.data.size).toHex()
                }
                else -> p.data.toHex()
            }))

        // A failed Room operation must not kill the sole notification collector.
        val epoch = connectionEpoch
        try {
            applyMessage(p, msg)
        } catch (e: android.database.sqlite.SQLiteException) {
            if (epoch != connectionEpoch) return
            if (msg is HikeStateMsg && msg.result != HikeStateMsg.ARCHIVE) {
                lifecycleFresh.value = false
                // Keep the durable intent. Reconcile from a snapshot, never by resending.
                finishLifecycleWait()
            }
            // Reading the checkpoint can fail between showing progress and creating
            // HistorySync. No timeout is armed yet. Retry on the next regular INFO.
            val interruptedStart = stats.value.syncing && historySync == null
            if (interruptedStart) clearHistorySync()
            if (msg is InfoMsg || interruptedStart) {
                syncAfterInfo = true
                sendSession()
            }
            AppLog.e("STORE", "Не удалось обновить поход: ${e.javaClass.simpleName}")
            _notices.tryEmit("Ошибка памяти телефона. Проверьте свободное место и состояние похода")
        }
    }

    private suspend fun applyMessage(p: Packet, msg: com.vabugeode.app.protocol.DeviceMsg) {
        when (msg) {
            is HikeStateMsg -> {
                if (msg.result==HikeStateMsg.ARCHIVE) {
                    if (msg.phase==HikeStateMsg.ENDED && store?.deletion(transport.key,msg.hike)?.deleted != true) store?.putHikeState(HikeStateRow(transport.key,msg.hike,msg.revision,p.data))
                    return
                }
                val old=lifecycle.value
                // A corrupt NVS can no longer supply its previous revision. Do not hide that error.
                if (old!=null && msg.revision<old.revision && msg.phase!=HikeStateMsg.ERROR) return
                val key=transport.key
                val epoch = connectionEpoch
                store?.putHikeState(HikeStateRow(key,msg.hike,msg.revision,p.data))
                if (epoch != connectionEpoch || transport.state.value != LinkState.CONNECTED) return
                lifecycle.value=msg; lifecycleFresh.value=true
                refreshChecks()
                if (msg.phase==HikeStateMsg.ENDED && old?.phase!=HikeStateMsg.ENDED && msg.hike == hikeStartSec) {
                    startHistorySync(msg.hike)
                }
                val reply=lifecycleReply
                if (reply!=null && reply.first==msg.operation && msg.result!=HikeStateMsg.SNAPSHOT) reply.second.complete(msg)
                else if (reply==null && msg.result==HikeStateMsg.SNAPSHOT && lifecyclePending.value) {
                    // Reconcile only; never automatically resend an operation after reconnect/restart.
                    store?.clearHikePending(key)
                    unreadableIntent = false
                    lifecyclePending.value = false
                    _notices.tryEmit("Состояние похода проверено на устройстве")
                }
            }
            is StatusMsg -> {
                val now = elapsedMs()
                val received = p.receivedAtMs ?: now
                if (now - received !in 0 until STATUS_FRESH_MS) return
                // UTC can be corrected while connected. Use the wrapping firmware counter,
                // scoped to this live session, to keep a replay from reviving a stale fix.
                val previous = status.value?.statusSequence
                if (statusReceivedAt != null && previous != null &&
                    ((msg.seq - previous) and 0xffff) !in 1..0x7fff) return
                lastStatusBytes = p.data
                onStatus(msg, received)
            }
            is SatsMsg -> {
                val now = elapsedMs()
                val sample = p.receivedAtMs ?: now
                if (now - sample !in 0L..SATELLITE_FRESH_MS ||
                    sample < (satsReceivedAt ?: Long.MIN_VALUE)) return
                satsReceivedAt = sample
                lastSats = msg
                lastSatsBytes = p.data
            }
            is InfoMsg -> {
                lastInfoBytes = p.data
                onInfo(msg)
            }
            is MarkMsg -> {
                historySync?.let { sync ->
                    if (!sync.marksDone && msg.timeUtc >= verifiedMarkTime) {
                        sync.markIds.add(msg.id)
                        if (sync.trackDone) _transfer.value = TransferProgress(TransferStage.MARKS, sync.markIds.size.toLong())
                        sync.marksThrough = maxOf(sync.marksThrough, msg.timeUtc)
                        sync.activityAt = elapsedMs()
                    }
                }
                val mark = msg.toMark()
                if (markMap.put(msg.id, mark) != mark) requestPreview(marksChanged = true)
                if (msg.id > lastMarkBeforeWrite) _markDelivery.compareAndSet(MarkDelivery.AWAITING_ROW, MarkDelivery.IDLE)
                hikeStartSec?.let { h -> synchronized(pendingPoints) { pendingMarks += MarkRow(transport.key, h, msg.id, p.data) } }
            }
            is PointMsg -> {
                historySync?.let { sync ->
                    if (!sync.trackDone && msg.timeUtc >= sync.since) {
                        sync.point(msg.timeUtc, p.data)
                        if (sync.pointsReceived == 1L || sync.pointsReceived % 8 == 0L)
                            _transfer.value = TransferProgress(TransferStage.TRACK, sync.pointsReceived)
                        sync.activityAt = elapsedMs()
                    }
                }
                // В одной секунде обычная запись могла предшествовать ручной привязке.
                // Поздняя выгрузка старой записи не должна затереть эту привязку.
                if (points[msg.timeUtc*1000]?.src==PositionSource.START && !msg.startAnchor) return
                val sample = msg.toTrackPoint()
                if (points.put(msg.timeUtc * 1000, sample) != sample) requestPreview(trackChanged = true)
                hikeStartSec?.let { h -> synchronized(pendingPoints) { pendingPoints += PointRow(transport.key, h, msg.timeUtc, p.data) } }
            }
            is SyncDoneMsg -> {
                if (msg.incomplete) {
                    AppLog.w("SYNC", "${cmdNameByCode(msg.what)}: неполная выгрузка с прибора")
                } else if (msg.what != Proto.CMD_SYNC_LOG || msg.count > 0) {
                    AppLog.d("SYNC", "${cmdNameByCode(msg.what)}: ${msg.count} записей")
                }
                if (msg.what == Proto.CMD_SYNC_LOG) finishLog(msg.count) else onHistoryDone(msg)
            }
            is AlertMsg -> {
                // Подмену всплывашкой не показываем — она видна на Главной и на карте
                alertLogMessage(msg)?.let { AppLog.w("ALERT", it) }
            }
            is LogMsg -> {
                logTransfer?.let {
                    it.receive(msg.seq, elapsedMs())
                    // Avoid flashing a progress indicator for routine 3–4 row polls.
                    if (!stats.value.syncing && ++logRows % 8 == 0L)
                        _transfer.value = TransferProgress(TransferStage.LOG, logRows)
                }
                if (store != null) synchronized(pendingPoints) {
                    pendingLogs += GadgetLogRow(
                        transport.key, msg.seq, msg.timeUtc * 1000, msg.uptimeSec, msg.level, msg.timeOk, msg.module, msg.text,
                    )
                }
            }
            is HikeResultMsg -> {
                hikeReply?.let { (code, hike, reply) ->
                    if (code == msg.cmd && hike == msg.hike) reply.complete(msg.result)
                }
            }
            is AckMsg -> {
                if (msg.cmd == Proto.CMD_BLACKLIST_V2 && currentPeerKnown && readSettingsAfterZones) {
                    readSettingsAfterZones = false
                    val missing = if (supportsOptions()) _deviceOptions.value == null
                        else pdrOverride == null && lastInfo?.strideCm == null
                    if (missing && !ota.busy &&
                        (msg.result == Proto.ACK_OK || msg.result == Proto.ACK_BUSY)) {
                        awaitingSettingsSince = elapsedMs()
                        send(Cmd.GetInfo)
                    }
                }
                if (msg.cmd == Proto.CMD_MARK) {
                    markReply?.complete(msg.result)
                    return
                }
                val pendingSetting = settingReply?.takeIf { it.first == msg.cmd }
                pendingSetting?.second?.complete(msg.result)
                if (msg.result != Proto.ACK_OK && msg.cmd!=Proto.CMD_GET_HIKE_END && !(msg.cmd==Proto.CMD_ACHIEVEMENT && msg.result==Proto.ACK_BUSY)) {
                hikeReply?.let { (code, _, reply) -> if (code == msg.cmd) reply.complete(msg.result) }
                AppLog.w("BLE", "устройство отклонило ${cmdNameByCode(msg.cmd)}: ${ackText(msg.result)}")
                // changeSetting explains failures to its caller, including pre-submission failures.
                if (pendingSetting == null) _notices.tryEmit(if (msg.cmd == Proto.CMD_CALIB_COMPASS && msg.result == Proto.ACK_BAD_ARGS)
                    "Калибровка не сохранена: вращайте по всем трём осям не менее 20 с, затем положите горизонтально и повторите."
                    else "Устройство отклонило ${cmdNameByCode(msg.cmd)}: ${ackText(msg.result)}")
                }
            }
        }
    }

    private suspend fun onInfo(m: InfoMsg) {
        if(!ota.busy && foreground)ota.checkIfNeeded()
        val firstInfo = syncAfterInfo
        val current = transport
        val epoch = connectionEpoch
        powerPackets = (m.fwMajor > 0 || m.fwMinor > 1 || (m.fwMinor == 1 && m.fwPatch >= 52)) &&
            (current !is com.vabugeode.app.transport.BleTransport || current.negotiatedMtu >= Proto.STATUS_POWER_SIZE + 3)
        altitudePackets = m.gnssMask and Proto.INFO_ALTITUDE_TRACK != 0 &&
            (current !is com.vabugeode.app.transport.BleTransport || current.negotiatedMtu >= Proto.STATUS_ALT_SIZE + 3)
        lastInfo = m
        val handshake = !currentPeerKnown
        infoEpoch = epoch
        if (unreadableIntent && !supportsLifecycle()) {
            // Legacy firmware never sends lifecycle snapshots or accepts these commands.
            unreadableIntent = false
            lifecyclePending.value = false
        }
        // V2 opts us into extended INFO. Older firmware sends the extra fields
        // only on the next GET_INFO or PDR_SETTINGS. Ask at most once per link.
        val settingsReply = !handshake && m.hikeStartUtc == hikeStartSec &&
            awaitingSettingsSince?.let { elapsedMs() - it in 0L..3_000L } == true
        awaitingSettingsSince = null
        _strideOnlyAvailable.value = supportsOptions()
        val selected = if (_strideOnlyAvailable.value && savedStride != null) null else pdrOverride
        if (handshake) {
            checkSavedStride = _strideOnlyAvailable.value && savedStride != null
            temperatureOffset100.value = null
            val shortInfo = supportsEconomy() && m.strideCm == null
            readSettingsAfterZones = if (supportsOptions()) m.options == null
                else shortInfo && pdrOverride == null
            if (shortInfo && selected != null) awaitingSettingsSince = elapsedMs()
            send(blacklistCommand())
        }
        // Unsolicited short packets follow other commands. They carry no new
        // options, so keep the last valid answer until this connection ends.
        val firstOptions = supportsOptions() && m.options != null && _deviceOptions.value == null
        if (!supportsOptions()) _deviceOptions.value = null
        else m.options?.let { _deviceOptions.value = it }
        m.tempOffset100?.let { temperatureOffset100.value=it }
        if (handshake || (supportsGpsPolicy2() && !settingsReply)) sendPhoneEvidence()
        compassState.value = m.checks.firstOrNull { it.id == 4 }?.code
        navigationState.value = m.checks.firstOrNull { it.id == 10 }?.code
        if (selected == null) {
            val stride = m.strideCm
            if (supportsEconomy() && stride != null && stride in 30..150) {
                val actual = _deviceOptions.value
                _pdrSettings.value = Cmd.PdrSettings(stride, actual?.headingOffset10 ?: 0, actual?.inverted ?: false)
            } else if (handshake) {
                _pdrSettings.value = defaultPdr.copy(strideCm = savedStride ?: defaultPdr.strideCm)
            }
        } else if (handshake && supportsPdr()) {
            send(selected)
        }
        val newHike = m.hikeStartUtc != hikeStartSec
        if (newHike) {
            stopArchive()
            clearHistorySync()
            inMemoryTrackSync = null
            if (_firmwareConfirmed.value) accelerometer.reset()
            statusReceivedAt=null; _statusFresh.value=false
            // Другой поход на устройстве: в памяти — только его точки. Что уже скачано раньше, берём из базы,
            // иначе вкладка «Графики» покажет лишь хвост, а гаджет будет заново слать весь поход
            AppLog.i("SYNC", "поход на устройстве ${m.hikeStartUtc}, в приложении был $hikeStartSec")
            if (supportsLifecycle() && !supportsArchive()) hikeStartSec?.let { send(Cmd.HikeEnd(it)) }
            hikeStartSec = m.hikeStartUtc
            hikeCachePending = m.hikeStartUtc != null
            hikeStartMs.value = m.hikeStartUtc?.let { it * 1000 }
            if (!handshake && !firstInfo && !supportsGpsPolicy2()) sendPhoneEvidence()
            clearSamples()
            verifiedMarkTime = 0L
        }
        // После подключения или смены похода догружаем только недостающее — с последней известной записи
        if (syncAfterInfo || newHike) {
            syncAfterInfo = false
            val key = transport.key
            val hike = m.hikeStartUtc
            // A disconnect can cancel loadHike after the ID changed. The next connection
            // still needs the local prefix before it asks the device for the suffix.
            if (hikeCachePending && hike != null) loadHike(key, hike)
            if (key != transport.key || epoch != connectionEpoch) return
            hikeCachePending = false
            if (hike != null) startHistorySync(hike)
            else sendSession()
        }
        if (epoch != connectionEpoch || current.state.value != LinkState.CONNECTED) return
        refreshChecks(newReport = true)
        _firmwareConfirmed.value = true
        if (checkSavedStride && m.strideCm != null && supportsOptions()) {
            checkSavedStride = false
            val wanted = savedStride
            if (wanted != null && wanted != m.strideCm) scope.launch {
                // A manual edit, a different device, or a reconnect supersedes this work.
                if (epoch != connectionEpoch || wanted != savedStride || settingBusy.value) return@launch
                val ok = changeSetting(Cmd.SetStride(wanted)) {
                    epoch == connectionEpoch && wanted == savedStride && supportsOptions()
                }
                if (ok && epoch == connectionEpoch && wanted == savedStride)
                    _pdrSettings.value = _pdrSettings.value.copy(strideCm = wanted)
            }
        }
        if (firstOptions || (handshake && !supportsOptions())) syncLoggingChoice()
        if (firstInfo || newHike) {
            if (m.hikeStartUtc == null) syncArchive()
        } else requestLog()
    }

    private fun onStatus(m: StatusMsg, received: Long) {
        val prev = stats.value.lastSeq
        if (prev != null) {
            val gap = ((m.seq - prev) and 0xFFFF) - 1
            if (gap in 1..1000) stats.value = stats.value.copy(lostStatus = stats.value.lostStatus + gap)
        }
        stats.value = stats.value.copy(lastSeq = m.seq)
        // Получение STATUS не означает, что человек заметил тревогу.
        // ACK_ALERT подавил бы повторный сигнал самого прибора.
        // SATS normally arrives every five seconds. Never reuse bars from a
        // cached snapshot, a previous GPS wake or a stalled second channel.
        if (m.flags and Proto.F_GPS_ON == 0) {
            clearSatellites()
            // Reject late events queued before the receiver was switched off.
            satsReceivedAt = received
        } else if (satsReceivedAt?.let { elapsedMs() - it in 0L..SATELLITE_FRESH_MS } != true) {
            clearSatellites()
        }
        val st = m.toStatus(lastSats)
        status.value = st
        statusReceivedAt = received
        nextRecoveryAt = received + STATUS_FRESH_MS
        accelerometer.status(received)
        refreshChecks()
        _statusFresh.value = hasFreshStatus()
    }

    private fun refreshChecks(newReport: Boolean = false) {
        val report = lastInfo ?: return
        if (!newReport && !_firmwareConfirmed.value) return
        val st = status.value
        val reason = accelerometer.deferredReason(
            report, lifecycle.value.takeIf { lifecycleFresh.value }, st?.recording, elapsedMs(), newReport,
        ) { send(Cmd.GetInfo) }
        info.value = buildInfo(report, st, reason)
    }

    private fun logCommand(cmd: Cmd, bytes: ByteArray): String = when (cmd) {
        is Cmd.SetStart, is Cmd.PhonePos, is Cmd.PhoneEvidence, is Cmd.Blacklist, is Cmd.Target ->
            "Координаты скрыты"
        is Cmd.Mark -> "Скрыто"
        else -> bytes.toHex()
    }

    private fun addLog(e: LogEntry) {
        val l = log.value
        log.value = (if (l.size >= 60) l.drop(l.size - 59) else l) + e
    }

    // ---- Перевод протокола в модель приложения ----

    private fun StatusMsg.toStatus(sats: SatsMsg?): DeviceStatus {
        val fixE = GpsFix.entries.getOrElse(fix) { GpsFix.OFF }
        val policy=if(src and 0x80!=0)2 else 1
        val positionSrc=src and 0x0F
        val uncertain=src and 0x40!=0
        val mask = spoofMask
        val recovering = uncertain || (policy<2 && GpsEvidence.recoveryOnly(mask))
        val satellites = if (has(Proto.F_GPS_ON)) sats?.sats.orEmpty().map {
            Satellite(sysName(it.system), it.prn, it.snr, it.used)
        } else emptyList()
        return DeviceStatus(
            timeUtcMs = timeUtc * 1000,
            mode = PowerMode.entries.getOrElse(mode) { PowerMode.CAMP },
            recording = has(Proto.F_RECORDING),
            gps = GpsState(
                gpsPolicy=policy,uncertain=uncertain,fix = fixE, satsUsed = satsUsed, satsInView = satsView, hdop = hdop?.takeIf { it > 0 } ?: Double.NaN,
                speedKmh = speedKmh, courseDeg = courseDeg, altGps = altGps,
                satellites = satellites, spoof = (has(Proto.F_SPOOF) && !recovering), spoofMask = mask,
            ),
            env = EnvState(
                tempRaw = tempRaw ?: Double.NaN, tempCorr = tempCorr ?: Double.NaN,
                humidity = humidity.measuredHumidity(pressureHpa, tempRaw), pressureHpa = pressureHpa.measuredPressure(),
                altBaro = altBaro ?: Double.NaN, pressureTrend3h = trend3h ?: Double.NaN,
                relativeAltitudeM = relativeAltitudeM,
            ),
            power = PowerState(
                voltage = battMv / 1000.0, currentMa = battMa.takeUnless { it == Proto.NA16 / 10.0 } ?: Double.NaN, percent = battPct,
                charging = has(Proto.F_CHARGING), usedMah = usedMah.toDouble(), hoursLeft = hoursLeft, load = load,
            ),
            steps = steps.toInt(), headingDeg = headingDeg, distanceKm = distanceM / 1000.0,
            positionSource = if ((recovering && positionSrc != 4)) PositionSource.NONE else srcOf(positionSrc),
            lat = lat?.takeUnless { positionSrc!=4 && recovering },
            lon = lon?.takeUnless { positionSrc!=4 && recovering },
            sdOk = has(Proto.F_SD_OK),
            lowBattery = has(Proto.F_LOW_BATT),
            alerts = alerts,
            timeSynced = has(Proto.F_TIME_SYNCED),
            statusSequence = seq,
        )
    }

    private fun buildInfo(m: InfoMsg, st: DeviceStatus?, deferredAccelerometer: String? = null): DeviceInfo {
        val systems = listOf("GPS", "BeiDou", "ГЛОНАСС", "Galileo").filterIndexed { i, _ -> m.gnssMask and (1 shl i) != 0 }
        return DeviceInfo(
            name = transport.deviceName,
            chipModel = when (m.chip) { 1 -> "ESP32-S3"; 2 -> "ESP32-C3"; else -> "чип неизвестен" },
            firmware = "${m.fwMajor}.${m.fwMinor}.${m.fwPatch}",
            uptimeSec = m.uptimeSec,
            sdTotalMb = m.sdTotalMb.toInt(), sdFreeMb = m.sdFreeMb.toInt(),
            gnssSystems = systems.joinToString(" + ").ifEmpty { "—" },
            checks = m.checks.map {
                val check = checkText(it, st, m)
                if (it.id == 3 && deferredAccelerometer != null) {
                    check.copy(level = CheckLevel.DEFERRED, detail = deferredAccelerometer)
                } else check
            },
        )
    }

    companion object {
        private const val SATELLITE_FRESH_MS = 10_000L
        const val STATUS_FRESH_MS = 5_000L
        private const val RECOVERY_INTERVAL_MS = 10_000L
        private const val HISTORY_IDLE_TIMEOUT_MS = 30_000L
        private fun sysName(s: Int) = when (s) { 0 -> "GPS"; 1 -> "BDS"; 2 -> "GLO"; else -> "GAL" }

        private fun srcOf(s: Int) = when (s) { 4 -> PositionSource.START; 1 -> PositionSource.GPS; 2 -> PositionSource.PDR; 3 -> PositionSource.PAUSE; else -> PositionSource.NONE }

        private fun f(fmt: String, vararg a: Any) = String.format(Locale("ru"), fmt, *a)

        /** Текст проверки: по id и коду причины + живые значения из STATUS. */
        fun checkText(c: CheckMsg, st: DeviceStatus?, info: InfoMsg): SelfCheck {
            val level = when (c.level) { 0 -> CheckLevel.OK; 1 -> CheckLevel.WARN; else -> CheckLevel.ERROR }
            val name = when (c.id) {
                1 -> "Экран"
                2 -> "Питание INA219"
                3 -> "Акселерометр MPU6050"
                4 -> when (c.addr) {
                    0x2C -> "Компас QMC5883P"
                    0x1E -> "Компас HMC5883L"
                    else -> "Компас QMC5883L"
                }
                5 -> "Климат BME280"
                6 -> "Карта SD"
                7 -> "GPS ATGM336H"
                8 -> "Аккумулятор"
                9 -> if (c.addr == 0x68) "Часы DS3231" else "Часы прибора"
                10 -> "Приблизительный маршрут"
                else -> "Узел #${c.id}"
            }
            val okDetail = when (c.id) {
                1 -> "Отвечает"
                2 -> st?.power?.let {
                    listOfNotNull(
                        it.voltage.takeIf { v -> v.isFinite() && v > 0 }?.let { v -> f("%.2f В", v) },
                        it.currentMa.takeIf(Double::isFinite)?.let { ma -> f("%.0f мА", ma) },
                    ).joinToString(", ").ifEmpty { "Нет показаний" }
                }
                3 -> st?.let { "Шаги: ${it.steps}" }
                4 -> "Откалиброван"
                5 -> st?.env?.let {
                    listOfNotNull(
                        it.tempRaw.takeIf(Double::isFinite)?.let { t -> f("%.1f °C", t) },
                        it.pressureHpa.takeIf(Double::isFinite)?.let { p -> f("%.0f гПа", p) },
                    ).joinToString(" / ").ifEmpty { "Нет показаний" }
                }
                6 -> f("FAT32, свободно %.1f ГБ", info.sdFreeMb / 1024.0)
                7 -> st?.gps?.let {
                    val hdop = it.hdop.takeIf { h -> h in 0.1..25.4 }
                    f("NMEA идёт, %d спутн.", it.satsUsed) + (hdop?.let { h -> f(", HDOP %.1f", h) } ?: "")
                }
                8 -> st?.let { if (it.power.batteryKnown) f("%d %%", it.power.percent) else "Заряд неизвестен" }
                9 -> "Идут, время сверено"
                10 -> "Направление автоматически настроено по GPS и ходьбе"
                else -> null
            } ?: "Отвечает"
            val detail = when (c.code) {
                0 -> okDetail
                1 -> "Не найден на шине — проверьте провода и питание"
                2 -> "Неверный chip id — возможно, другой датчик (BMP280?)"
                3 -> if (c.id == 4 && c.addr == 0x2C && (info.fwMajor > 0 || info.fwMinor > 1 || (info.fwMinor == 1 && info.fwPatch >= 14)))
                    if (info.fwMajor > 0 || info.fwMinor > 1 || info.fwPatch >= 15)
                        "Дополнительный компас не откалиброван; автоматический маршрут работает без него"
                    else "Нужна калибровка: Настройки → Маршрут по шагам" else "Обнаружен; калибровка и направление пока не поддерживаются"
                13 -> "Калибровка: вращайте корпус по трём осям, затем завершите в настройках"
                14 -> "Нужна короткая прогулка с достоверным GPS; шаги считаются при любой ориентации"
                15 -> "Гироскоп настроится автоматически, когда устройство пару секунд неподвижно"
                16 -> "Нет устойчивого направления ходьбы; приблизительная линия может прерваться"
                17 -> "Долго без GPS: ошибка направления накапливается"
                18 -> "Обнаружен; отключён для экономии питания"
                19 -> "GPS + шаги. Без GPS — пунктир между привязками, гироскоп выключен"
                4 -> "Нет данных NMEA — проверьте TX/RX и питание"
                5 -> "NMEA идёт, но подозрение на подмену"
                6 -> if (c.id == 7 && st?.gps?.recovering == true) "Проверка восстановления GPS: ждём устойчивые координаты"
                    else "Ищет спутники${st?.let { " (${it.gps.satsInView} видно)" } ?: ""}"
                7 -> "Выключен — стоянка, экономия заряда"
                8 -> "Низкий заряд${st?.let { " — ${it.power.percent} %" } ?: ""}"
                9 -> "Карта не вставлена или не читается"
                10 -> "Мало места на карте"
                11 -> "Часы стояли (села батарейка?) — время не проверено, ждём телефон или GPS"
                12 -> "Напряжение аккумулятора не измеряется — проверьте подключение; возможно питание от USB"
                else -> "Код ${c.code}"
            }
            val addr = if (c.addr != 0) "0x%02X".format(c.addr) else when (c.id) { 6 -> "SPI"; 7 -> "UART"; else -> null }
            return SelfCheck(name, detail, level, addr, id = c.id, code = c.code)
        }

        fun msgName(m: Any): String = when (m) {
            is HikeStateMsg -> "HIKE_STATE ${m.hike}: ${m.phase}"
            is HikeResultMsg -> "HIKE_RESULT ${m.hike}: ${ackText(m.result)}"
            is StatusMsg -> "STATUS #${m.seq}"
            is SatsMsg -> "SATS ×${m.sats.size}"
            is InfoMsg -> "INFO"
            is MarkMsg -> "MARK #${m.id}"
            is PointMsg -> "POINT"
            is SyncDoneMsg -> "SYNC_DONE ${when (m.what) { Proto.CMD_SYNC_TRACK -> "трек"; Proto.CMD_SYNC_LOG -> "журнал"; else -> "метки" }}: " +
                if (m.incomplete) "неполная выгрузка" else m.count.toString()
            is LogMsg -> "LOG #${m.seq}"
            is AckMsg -> "ACK ${cmdNameByCode(m.cmd)} → ${ackText(m.result)}"
            is AlertMsg -> "ALERT ${alertText(m.alerts)}"
            else -> "?"
        }

        fun cmdName(bytes: ByteArray) = cmdNameByCode(Codec.cmdCode(bytes))

        fun cmdNameByCode(code: Int) = when (code) {
            Proto.CMD_GET_HIKE_END -> "GET_HIKE_END"
            Proto.CMD_HIKE_ACTION -> "HIKE_ACTION"
            Proto.CMD_HIKE_TARGET -> "HIKE_TARGET"
            Proto.CMD_ACTIVE_TARGET -> "ACTIVE_TARGET"
            Proto.CMD_NEW_HIKE -> "NEW_HIKE"
            Proto.CMD_DELETE_HIKE -> "DELETE_HIKE"
            Proto.CMD_PDR_SETTINGS -> "PDR_SETTINGS"
            Proto.CMD_SET_STRIDE -> "SET_STRIDE"
            Proto.CMD_TEMP_OFFSET -> "TEMP_OFFSET"
            Proto.CMD_SET_START -> "SET_START"
            Proto.CMD_BLACKLIST_V2 -> "BLACKLIST"
            Proto.CMD_SET_TIME -> "SET_TIME"
            Proto.CMD_PHONE_POS -> "PHONE_POS"
            Proto.CMD_RECORD -> "RECORD"
            Proto.CMD_MARK -> "MARK"
            Proto.CMD_CLAP -> "CLAP"
            Proto.CMD_FIND -> "FIND"
            Proto.CMD_ACHIEVEMENT -> "ACHIEVEMENT"
            Proto.CMD_SET_INTERVALS -> "SET_INTERVALS"
            Proto.CMD_CALIB_ALT -> "CALIB_ALT"
            Proto.CMD_CALIB_COMPASS -> "CALIB_COMPASS"
            Proto.CMD_BLACKLIST -> "BLACKLIST"
            Proto.CMD_GET_INFO -> "GET_INFO"
            Proto.CMD_SYNC_TRACK -> "SYNC_TRACK"
            Proto.CMD_SYNC_MARKS -> "SYNC_MARKS"
            Proto.CMD_ACK_ALERT -> "ACK_ALERT"
            Proto.CMD_SET_RADIO -> "SET_RADIO"
            Proto.CMD_SET_GPS_MODE -> "SET_GPS_MODE"
            Proto.CMD_BYE -> "BYE"
            Proto.CMD_SESSION -> "SESSION"
            Proto.CMD_SYNC_LOG -> "SYNC_LOG"
            Proto.CMD_SET_DEBUG -> "SET_DEBUG"
            else -> "0x%02X".format(code)
        }

        internal fun alertLogMessage(msg: AlertMsg): String? {
            val fresh = msg.fresh and Proto.AL_SPOOF.inv()
            if (fresh == 0) return null
            val charge = if (msg.battPct in 0..100) "заряд ${msg.battPct}%" else "заряд неизвестен"
            return "тревога: ${alertText(fresh)}, $charge"
        }

        fun alertText(mask: Int) = buildList {
            if (mask and Proto.AL_SPOOF != 0) add("подмена GPS")
            if (mask and Proto.AL_LOW_BATT != 0) add("низкий заряд")
            if (mask and Proto.AL_CRIT_BATT != 0) add("критический заряд")
            if (mask and Proto.AL_SD_ERROR != 0) add("ошибка SD")
        }.joinToString(", ").ifEmpty { "нет" }

        fun ackText(r: Int) = when (r) {
            Proto.ACK_OK -> "OK"
            Proto.ACK_BAD_ARGS -> "неверные аргументы"
            Proto.ACK_BUSY -> "занято"
            Proto.ACK_UNSUPPORTED -> "не поддерживается"
            Proto.ACK_NOT_BONDED -> "нет сопряжения"
            else -> "код $r"
        }
    }
}

// STATUS and POINT use unsigned fields for humidity and pressure. On a
// missing BME sample both are zero. A real sample can still have 0 % RH.
private fun Double.measuredPressure() = takeIf { it in 300.0..1100.0 } ?: Double.NaN
private fun Double.measuredHumidity(pressure: Double, temperature: Double?) = when {
    this !in 0.0..100.0 -> Double.NaN
    this == 0.0 && !pressure.measuredPressure().isFinite() && temperature?.isFinite() != true -> Double.NaN
    else -> this
}

/** Пакеты из базы и по радио → модель экранов */
internal fun PointMsg.toTrackPoint(): TrackPoint {
    val recoveryOnly = gpsPolicy<2 && GpsEvidence.recoveryOnly(spoofMask)
    val recovering = recoveryOnly && !startAnchor
    return TrackPoint(
        gpsPolicy=gpsPolicy,breakBefore=breakBefore || measurementGap,uncertain=uncertain,measurementGap=measurementGap,
        tsUtcMs = timeUtc * 1000, lat = if (recovering) Double.NaN else lat ?: Double.NaN,
        lon = if (recovering) Double.NaN else lon ?: Double.NaN,
        altGps = altGps.takeUnless { recovering }, sats = sats, hdop = hdop ?: 99.9,
        speedKmh = if (recovering) 0.0 else speedKmh,
        spoof = spoof && !recoveryOnly, spoofMask = spoofMask,
        spoofLat = spoofLat.takeUnless { recoveryOnly }, spoofLon = spoofLon.takeUnless { recoveryOnly },
        tempRaw = tempRaw ?: Double.NaN, tempCorr = tempCorr ?: Double.NaN,
        humidity = humidity.measuredHumidity(pressureHpa, tempRaw),
        pressureHpa = pressureHpa.measuredPressure(), altBaro = altBaro ?: Double.NaN,
        relativeAltitudeM = altitude?.let { it.relativeM ?: Double.NaN },
        battV = battMv / 1000.0, battMa = 0.0, battPercent = battPct,
        steps = steps.toInt(), headingDeg = headingDeg,
        src = if (recovering) PositionSource.NONE else if (startAnchor) PositionSource.START else srcOfCode(src), markId = null,
    )
}

internal fun MarkMsg.toMark() = Mark(
    id = id, tsUtcMs = timeUtc * 1000,
    type = MarkType.entries.getOrElse(type) { MarkType.MARK },
    text = text, lat = lat, lon = lon,
)

private fun srcOfCode(s: Int) = when (s) { 4 -> PositionSource.START; 1 -> PositionSource.GPS; 2 -> PositionSource.PDR; 3 -> PositionSource.PAUSE; else -> PositionSource.NONE }
