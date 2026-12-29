package com.vabugeode.app.data

import com.vabugeode.app.log.AppLog
import com.vabugeode.app.widget.HikeProgressWidget
import android.content.Context
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.transport.GadgetScanner
import com.vabugeode.app.transport.GattRetry
import com.vabugeode.app.transport.NoTransport
import com.vabugeode.app.transport.PairedPolimer
import com.vabugeode.app.transport.Transport
import com.vabugeode.app.transport.VIRTUAL_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Откуда берём данные. */
enum class Source(val title: String) { EMULATOR("Эмулятор"), GADGET("Устройство") }

/** Где хранить выбор (SharedPreferences в приложении, память — в тестах). */
interface LinkPrefs {
    var source: Source
    var gadgetId: String?
    var gadgetName: String?
    var firstConnectionPending: Boolean
}

class SharedLinkPrefs(context: Context) : LinkPrefs {
    internal val appContext: Context = context.applicationContext
    private val defaultSource = Source.GADGET
    private val sp = context.getSharedPreferences("link", Context.MODE_PRIVATE)
    override var source: Source
        get() = runCatching { Source.valueOf(sp.getString("source", defaultSource.name)!!) }.getOrDefault(defaultSource)
        set(v) = sp.edit().putString("source", v.name).apply()
    override var gadgetId: String?
        get() = sp.getString("gadget", null)
        set(v) = sp.edit().putString("gadget", v).apply()
    override var gadgetName: String?
        get() = sp.getString("gadgetName", null)
        set(v) = sp.edit().putString("gadgetName", v).apply()
    override var firstConnectionPending: Boolean
        get() = sp.getBoolean("firstConnectionPending", false)
        set(v) = sp.edit().putBoolean("firstConnectionPending", v).apply()
}

/**
 * Пока приложение открыто, слушаем маячки и восстанавливаем связь с выбранным гаджетом.
 */
class LinkManager(
    private val scope: CoroutineScope,
    private val repo: ProtocolDeviceRepository,
    private val prefs: LinkPrefs,
    private val virtualScanner: GadgetScanner,
    private val virtualTransport: Transport,
    private val bleScanner: () -> GadgetScanner,
    private val bleTransport: (id: String, name: String) -> Transport,
    private val selectionChanged: (GadgetScanner) -> Unit = {},
) {
    val source = MutableStateFlow(prefs.source)
    val selectedId = MutableStateFlow(if (prefs.source == Source.EMULATOR) VIRTUAL_ID else prefs.gadgetId)
    val selectedName = MutableStateFlow(if (prefs.source == Source.EMULATOR) "Эмулятор" else prefs.gadgetName)

    private val _firstConnectionPending = MutableStateFlow(prefs.firstConnectionPending)
    val firstConnectionPending: StateFlow<Boolean> = _firstConnectionPending

    private val _scanner = MutableStateFlow(if (prefs.source == Source.EMULATOR) virtualScanner else bleScanner())
    val scanner: StateFlow<GadgetScanner> = _scanner

    /** Последняя сводка выбранного гаджета из маячка — видна и без подключения */
    val lastBeacon = MutableStateFlow<FoundGadget?>(null)

    private var foreground = false
    private var localArchive = false

    /** На новом телефоне чтение архива не требует ни сканирования, ни выбора прибора. */
    fun setLocalArchive(on: Boolean) {
        if (localArchive == on) return
        localArchive = on
        if (selectedId.value == null) updateDiscovery()
    }

    private val openSearches = mutableSetOf<Any>()
    private var watchedDevice: String? = null
    private var pauseDiscovery: Job? = null

    /** Multiple windows may be showing the picker, including during rotation. */
    internal fun requestDiscovery(): () -> Unit {
        val owner = Any()
        openSearches += owner
        updateDiscovery()
        return { if (openSearches.remove(owner)) updateDiscovery() }
    }

    internal fun setWatchedDevice(id: String?) {
        if (watchedDevice == id) return
        watchedDevice = id
        updateDiscovery()
    }

    private fun canPauseDiscovery() =
        source.value == Source.GADGET && selectedId.value != null &&
            repo.link.value == LinkState.CONNECTED && repo.currentTransport.state.value == LinkState.CONNECTED &&
            !_firstConnectionPending.value && watchedDevice != selectedId.value && openSearches.isEmpty()

    private fun updateDiscovery() {
        if (!foreground) return
        val scanner = _scanner.value
        if (!canPauseDiscovery()) {
            pauseDiscovery?.cancel()
            if (localArchive && selectedId.value == null) scanner.stop()
            else if (!scanner.scanning.value) scanner.start()
        } else if (scanner.scanning.value && pauseDiscovery?.isActive != true) {
            // A connected device stops advertising. Let a brief link or a quick return
            // to the picker reuse this scan rather than hitting Android's start limit.
            pauseDiscovery = scope.launch {
                delay(DISCOVERY_GRACE_MS)
                if (foreground && scanner === _scanner.value && canPauseDiscovery()) scanner.stop()
            }
        }
    }

    private var backgroundJob: Job? = null
    private var reconnectJob: Job? = null

    init {
        repo.use(
            when {
                prefs.source == Source.EMULATOR -> virtualTransport
                prefs.gadgetId != null -> bleTransport(prefs.gadgetId!!, prefs.gadgetName ?: "vabuGEOde")
                else -> NoTransport
            }
        )
        if (prefs is SharedLinkPrefs) HikeProgressWidget.bind(prefs.appContext, scope, repo, selectedId)
        scope.launch {
            repo.statusFresh.collect { fresh ->
                if (fresh && source.value == Source.GADGET && _firstConnectionPending.value) {
                    setFirstConnectionPending(false)
                }
            }
        }
        scope.launch {
            // Слушаем маячки текущего сканера и подключаемся к выбранному
            // collectLatest: сменили сканер или гаджет — старая подписка отменяется
            combine(_scanner, selectedId) { s, id -> s to id }.collectLatest { (s, id) ->
                s.found.collect { all ->
                    if (s !== _scanner.value || id != selectedId.value) return@collect
                    val g = id?.let { all[it] } ?: return@collect
                    lastBeacon.value = g
                    maybeConnect()
                }
            }
        }
    }

    /**
     * Приложение на экране (true) или свёрнуто (false).
     * Свернули: через 30 с — тихий сеанс, через 2 мин — BYE после выгрузки истории.
     */
    fun setForeground(on: Boolean) {
        if (on == foreground && repo.foreground == on) return
        AppLog.d("APP", if (on) "приложение на экране" else "приложение свёрнуто")
        foreground = on
        repo.foreground = on
        backgroundJob?.cancel()
        reconnectJob?.cancel()
        if (on) {
            repo.setLive(true)
            updateDiscovery()
            maybeConnect()
            reconnectJob = scope.launch {
                // После сбоя GATT не ждём следующего 8-секундного такта. Смена состояния
                // отменяет паузу, сворачивание отменяет и таймер, и эту подписку.
                launch {
                    repo.link.collectLatest { state ->
                        updateDiscovery()
                        if (state != LinkState.DISCONNECTED) return@collectLatest
                        val target = repo.currentTransport
                        val wait = (target as? GattRetry)?.retryInMs() ?: return@collectLatest
                        delay(wait)
                        if (target === repo.currentTransport) maybeConnect()
                    }
                }
                while (isActive) {
                    delay(RECONNECT_RETRY_MS)
                    // Once the first timer expires, a stable link or local-only use
                    // needs no periodic retries. Wake immediately on the next loss.
                    selectedId.first { it != null }
                    repo.link.first { it == LinkState.DISCONNECTED }
                    if (foreground && selectedId.value != null && repo.link.value == LinkState.DISCONNECTED) {
                        if (!_scanner.value.scanning.value) _scanner.value.start()
                        maybeConnect()
                    }
                }
            }
        } else {
            pauseDiscovery?.cancel()
            _scanner.value.stop()
            backgroundJob = scope.launch {
                delay(QUIET_AFTER_MS)
                if (foreground || !isActive) return@launch
                AppLog.d("LINK", "тихий сеанс (свёрнуто 30 с)")
                repo.setLive(false)
                delay(BYE_AFTER_MS - QUIET_AFTER_MS)
                if (foreground || !isActive) return@launch
                val target = repo.currentTransport
                if (repo.stats.value.syncing) {
                    AppLog.i("LINK", "Отключение отложено до окончания выгрузки истории")
                    repo.stats.first { !it.syncing }
                }
                if (foreground || !isActive || repo.currentTransport !== target ||
                    repo.link.value != LinkState.CONNECTED || target.state.value != LinkState.CONNECTED) return@launch
                AppLog.d("LINK", "BYE (приложение свёрнуто)")
                repo.bye()
            }
        }
    }

    private fun maybeConnect() {
        if (!foreground) return
        val target = repo.currentTransport
        if (selectedId.value == null || repo.link.value != LinkState.DISCONNECTED ||
            target.state.value != LinkState.DISCONNECTED || _scanner.value.error.value != null) return
        // Маячки и плановые повторы соблюдают одну паузу для этого GATT.
        if (((target as? GattRetry)?.retryInMs() ?: 0) > 0) return
        repo.connect()
    }

    fun setSource(s: Source) {
        if(repo.ota.busy)return
        if (s == source.value) return
        AppLog.i("LINK", "источник: ${if (s == Source.EMULATOR) "эмулятор" else "устройство"}")
        pauseDiscovery?.cancel()
        _scanner.value.stop()
        prefs.source = s
        source.value = s
        lastBeacon.value = null
        if (s == Source.EMULATOR) {
            selectedId.value = VIRTUAL_ID
            selectedName.value = "Эмулятор"
            repo.use(virtualTransport)
            _scanner.value = virtualScanner
        } else {
            selectedId.value = prefs.gadgetId
            selectedName.value = prefs.gadgetName
            repo.use(prefs.gadgetId?.let { bleTransport(it, prefs.gadgetName ?: "vabuGEOde") } ?: NoTransport)
            _scanner.value = bleScanner()
        }
        updateDiscovery()
        selectionChanged(_scanner.value)
        maybeConnect()
    }

    /** Выбрать гаджет из найденных и подключиться */
    fun choose(g: FoundGadget) {
        if(repo.ota.busy)return
        AppLog.i("LINK", "выбрано устройство, сигнал ${g.rssi} дБм")
        selectGadget(g.id, g.name, g)
    }

    internal val canChooseFirst get() =
        !repo.ota.busy && source.value == Source.GADGET && selectedId.value == null && !localArchive

    /** Explicit first choice after reinstall. Never replace an active selection or invent a beacon. */
    internal fun choosePaired(device: PairedPolimer) {
        if (!canChooseFirst) return
        AppLog.i("LINK", "выбран сопряжённый прибор из списка Android")
        selectGadget(device.address, device.name, null)
    }

    private fun selectGadget(id: String, name: String, beacon: FoundGadget?) {
        if (prefs.gadgetId == null) setFirstConnectionPending(true)
        prefs.gadgetId = id
        prefs.gadgetName = name
        selectedId.value = id
        selectedName.value = name
        lastBeacon.value = beacon
        repo.use(bleTransport(id, name))
        selectionChanged(_scanner.value)
        repo.connect()
    }

    fun forget() {
        if(repo.ota.busy)return
        AppLog.i("LINK", "устройство забыто")
        setFirstConnectionPending(false)
        prefs.gadgetId = null
        prefs.gadgetName = null
        selectedId.value = null
        selectedName.value = null
        lastBeacon.value = null
        repo.use(NoTransport)
        updateDiscovery()
        selectionChanged(_scanner.value)
    }

    private fun setFirstConnectionPending(pending: Boolean) {
        prefs.firstConnectionPending = pending
        _firstConnectionPending.value = pending
        updateDiscovery()
    }

    fun connectNow() {
        if (selectedId.value == null) return
        AppLog.i("LINK", "подключить (кнопка)")
        // A visible manual action can follow a stale ON_STOP from another activity.
        // Cancel the old quiet/BYE timers and ask for fresh readings again.
        if (!foreground) {
            setForeground(true)
            return
        }
        if (!_scanner.value.scanning.value) _scanner.value.start()
        if (repo.currentTransport.state.value == LinkState.DISCONNECTED) repo.connect()
    }

    /** Перезапустить поиск (после выдачи разрешений или включения Bluetooth) */
    fun restartScan() {
        _scanner.value.stop()
        updateDiscovery()
    }

    companion object {
        private const val DISCOVERY_GRACE_MS = 10_000L
        internal const val RECONNECT_RETRY_MS = 8_000L
        const val QUIET_AFTER_MS = 30_000L
        const val BYE_AFTER_MS = 120_000L
    }
}
