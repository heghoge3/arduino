package com.vabugeode.app.watch

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vabugeode.app.MainActivity
import com.vabugeode.app.R
import com.vabugeode.app.data.rememberBeacon
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.log.AppLog
import com.vabugeode.app.store.StoreDb
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.transport.BleScanner
import com.vabugeode.app.transport.GadgetScanner
import com.vabugeode.app.transport.hasScanAccess
import com.vabugeode.app.ui.Fmt
import com.vabugeode.app.ui.screens.beaconSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class WatchState(
    val enabled: Boolean = false,
    val runningId: String? = null,
    val problem: String? = null,
    val phoneAlerts: Boolean = false,
    val alertsAvailable: Boolean = false,
)

/**
 * Только по запросу пользователя. Пока экран открыт, берём результаты обычного поиска.
 * В фоне слушаем маячки одного прибора без подключения и без команд на устройство.
 */
class WatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var lastHeardMs = 0L
    private var heardElapsedMs: Long? = null
    private var lastSummary: String? = null
    private var postedSummary: String? = null
    private var postedTime: String? = null
    private var gadgetId: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppLog.start(StoreDb.get(this).dao())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            disable(this)
            stopSelf()
            return START_NOT_STICKY
        }
        // Перезапуск системой или запоздавший Intent не должен включать наблюдение заново.
        val id = allowedDevice(this)
        if (id == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (input.value?.id != id) input.value = Input(id, null)
        try {
            createChannels(this)
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            val sameDevice = id == gadgetId
            val summary = postedSummary?.takeIf { sameDevice } ?: "Ищем устройство…"
            val time = postedTime?.takeIf { sameDevice }
            ServiceCompat.startForeground(this, NOTIF_WATCH, watchNotification(summary, time), type)
            postedSummary = summary
            postedTime = time
        } catch (e: RuntimeException) {
            startFailed(this, e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (observer == null) {
            val prevBeat = getSharedPreferences("watch_diag", 0).getLong("beat", 0)
            if (prevBeat > 0 && System.currentTimeMillis() - prevBeat > 20 * 60_000) {
                AppLog.w("WATCH", "перерыв в наблюдении ${Fmt.duration(System.currentTimeMillis() - prevBeat)}")
            }
            scope.launch {
                while (isActive) {
                    getSharedPreferences("watch_diag", 0).edit().putLong("beat", System.currentTimeMillis()).apply()
                    delay(5 * 60_000)
                }
            }
            observer = scope.launch {
                input.collectLatest { target ->
                    if (target != null) observe(target)
                }
            }
        }
        return START_STICKY
    }

    // StateFlow может объединить быстрый переход экран → фон → тот же экран.
    // Сравниваем Input по значению, как StateFlow, иначе действующая подписка замолчит.
    private suspend fun observe(target: Input): Unit = coroutineScope {
        val id = target.id
        if (gadgetId != id) {
            if (gadgetId != null) clearAlert(this@WatchService)
            gadgetId = id
            lastHeardMs = 0
            heardElapsedMs = null
            lastSummary = null
        }
        val prefs = WatchPrefs(this@WatchService, id)
        val ownScanner = target.screen == null
        val scanner = target.screen ?: BleScanner(this@WatchService, this, ScanSettings.SCAN_MODE_BALANCED, id)
        try {
            if (ownScanner) scanner.start()
            launch {
                combine(scanner.scanning, scanner.error) { active, error ->
                    error ?: if (active) null else "Поиск приостановлен"
                }.collect { problem ->
                    if (input.value != target) return@collect
                    report(this@WatchService, id, problem)
                    updateWatch(problem ?: lastSummary ?: "Ищем устройство…")
                }
            }
            launch {
                scanner.found.collect { all ->
                    val g = all[id] ?: return@collect
                    if (input.value != target || !prefs.enabled || id != selectedDevice(this@WatchService)) return@collect
                    // On handover the screen can replay its last, older StateFlow value.
                    val received = g.seenElapsedNanos?.div(1_000_000L)
                    if (received != null && received <= (heardElapsedMs ?: -1L)) return@collect
                    onBeacon(g, ownScanner, prefs)
                }
            }
            // Перевод часов телефона не должен останавливать восстановление сканера.
            var started = SystemClock.elapsedRealtime()
            var retryAfter = CHECK_MS
            while (isActive) {
                delay(CHECK_MS)
                if (input.value != target || !canObserve()) break
                val now = SystemClock.elapsedRealtime()
                val heard = heardElapsedMs
                if (heard != null && now - heard > SILENCE_MS && scanner.error.value == null) {
                    val summary = "Нет сигнала от устройства уже ${Fmt.duration(now - heard)}"
                    lastSummary = summary
                    updateWatch(summary)
                }
                if (!ownScanner) continue
                // A failed registration cannot hear even a nearby beacon. Use the existing
                // minute tick and back off on repeated refusals. Adapter broadcasts handle OFF.
                val failed = !scanner.scanning.value
                if (!failed) retryAfter = CHECK_MS
                val restart = if (failed) now - started >= retryAfter && bluetoothOn()
                    else now - maxOf(heard ?: started, started) > SILENCE_MS
                if (restart) {
                    scanner.stop()
                    scanner.start()
                    if (failed) retryAfter = minOf(retryAfter * 2, SILENCE_MS)
                    started = now
                }
            }
        } finally {
            if (ownScanner) scanner.stop()
        }
    }

    private fun bluetoothOn(): Boolean = try {
        getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    private fun canObserve(): Boolean {
        if (hasScanAccess(this)) return true
        pause(this, NO_PERMISSION)
        stopSelf()
        return false
    }

    private fun onBeacon(g: FoundGadget, save: Boolean, prefs: WatchPrefs) {
        if (g.seenAtMs == lastHeardMs || !canObserve()) return
        lastHeardMs = g.seenAtMs
        heardElapsedMs = g.seenElapsedNanos?.div(1_000_000L) ?: SystemClock.elapsedRealtime()
        val summary = beaconSummary(g.beacon)
        lastSummary = summary
        updateWatch(summary)
        // На экране маячок уже сохраняет AppViewModel.
        if (save) scope.launch(Dispatchers.IO) {
            StoreDb.get(this@WatchService).dao().rememberBeacon(this@WatchService, g)
        }
        val previous = prefs.notifiedAlerts
        val active = g.beacon.alerts
        // New bits trigger sound, but one shared notification must describe all current faults.
        prefs.processAlerts(active) { notifyAlerts(active) }
        val posted = prefs.notifiedAlerts
        if (previous == posted) return
        if (posted == 0) clearAlert(this)
        else if (posted and previous.inv() == 0 && prefs.phoneAlerts && alertStillVisible()) {
            // Quietly remove a resolved fault without reviving an alert the user dismissed.
            notifyAlerts(posted, quiet = true)
        }
    }

    private fun alertStillVisible(): Boolean = try {
        getSystemService(NotificationManager::class.java).activeNotifications.any {
            it.id == NOTIF_ALERT && it.tag == null && it.notification.channelId == CH_ALERTS
        }
    } catch (_: SecurityException) {
        false
    }

    private fun notifyAlerts(active: Int, quiet: Boolean = false): Boolean {
        if (!canNotify(this, CH_ALERTS)) return false
        val text = buildList {
            if (active and Proto.AL_CRIT_BATT != 0) add("Критический заряд устройства. Подключите питание.")
            else if (active and Proto.AL_LOW_BATT != 0) add("Низкий заряд устройства (< 15 %)")
            if (active and Proto.AL_SD_ERROR != 0) add("Ошибка карты SD. Проверьте сохранение записи.")
        }.joinToString("\n")
        val n = NotificationCompat.Builder(this, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("${getString(R.string.app_name)} — тревога")
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOnlyAlertOnce(quiet)
            .setSilent(quiet)
            .setContentIntent(openApp(this))
            .setAutoCancel(true)
            .build()
        return notify(NOTIF_ALERT, n)
    }

    private fun updateWatch(text: String) {
        val time = lastHeardMs.takeIf { it > 0 }?.let { Fmt.time(it) }
        // Пропускаем только одинаковое уведомление. Запись маячка и тревоги — отдельно.
        if (postedSummary == text && postedTime == time) return
        if (notify(NOTIF_WATCH, watchNotification(text, time))) {
            postedSummary = text
            postedTime = time
        }
    }

    private fun notify(id: Int, n: Notification): Boolean = try {
        getSystemService(NotificationManager::class.java).notify(id, n)
        true
    } catch (_: SecurityException) {
        false
    }

    private fun watchNotification(text: String, time: String?): Notification =
        NotificationCompat.Builder(this, CH_WATCH)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("${getString(R.string.app_name)} — наблюдение")
            .setContentText(text)
            .setSubText(time?.let { "маячок в $it" })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp(this))
            .addAction(0, "Остановить", PendingIntent.getService(
                this, 1, Intent(this, WatchService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            .build()

    override fun onDestroy() {
        AppLog.i("WATCH", "фоновое наблюдение остановлено")
        scope.cancel()
        val current = mutableState.value
        if (current.runningId != null) mutableState.value = current.copy(runningId = null, problem = "Служба остановлена")
        super.onDestroy()
    }

    companion object {
        const val CH_WATCH = "watch"
        const val CH_ALERTS = "alerts"
        private const val NOTIF_WATCH = 1
        private const val NOTIF_ALERT = 100
        private const val ACTION_STOP = "stop"

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CH_WATCH, "Наблюдение за устройством", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Постоянное уведомление со сводкой из маячка"
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_ALERTS, "Тревоги устройства", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Низкий заряд и ошибка карты SD"
                }
            )
        }

        private const val CHECK_MS = 60_000L
        private const val SILENCE_MS = 10 * 60_000L
        private const val NO_PERMISSION = "Нет разрешения на поиск Bluetooth"
        private data class Input(val id: String, val screen: GadgetScanner?)
        private val input = MutableStateFlow<Input?>(null)
        private val mutableState = MutableStateFlow(WatchState())
        internal val state = mutableState.asStateFlow()

        private fun canNotify(ctx: Context, channel: String): Boolean {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
            val manager = ctx.getSystemService(NotificationManager::class.java)
            val channelInfo = manager.getNotificationChannel(channel) ?: return false
            return manager.areNotificationsEnabled() && channelInfo.importance != NotificationManager.IMPORTANCE_NONE
        }

        private fun report(ctx: Context, id: String?, problem: String?) {
            mutableState.value = WatchState(true, id, problem, WatchPrefs(ctx).phoneAlerts, canNotify(ctx, CH_ALERTS))
        }

        private fun clearAlert(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ALERT)
        }

        private fun disable(ctx: Context) {
            val prefs = WatchPrefs(ctx)
            if (prefs.enabled) prefs.enabled = false
            if (state.value.enabled) clearAlert(ctx)
            input.value = null
            mutableState.value = WatchState()
        }

        private fun pause(ctx: Context, reason: String) {
            input.value = null
            report(ctx, null, reason)
        }

        private fun startFailed(ctx: Context, error: RuntimeException) {
            AppLog.w("WATCH", "Android отклонил запуск: ${error.javaClass.simpleName}")
            pause(ctx, "Android не разрешил запуск. Проверьте разрешения и повторите попытку.")
        }

        private fun allowedDevice(ctx: Context): String? {
            val id = selectedDevice(ctx)
            if (id == null || !WatchPrefs(ctx).enabled) {
                disable(ctx)
                return null
            }
            if (!hasScanAccess(ctx)) {
                pause(ctx, NO_PERMISSION)
                return null
            }
            return id
        }

        /** Вызывается с видимого экрана при выборе прибора, возврате и выдаче разрешений. */
        internal fun sync(ctx: Context, screen: GadgetScanner) {
            if (!state.value.enabled && !WatchPrefs(ctx).enabled) return
            val id = allowedDevice(ctx)
            if (id == null) {
                ctx.stopService(Intent(ctx, WatchService::class.java))
                return
            }
            if (state.value.phoneAlerts && !WatchPrefs(ctx).phoneAlerts) clearAlert(ctx)
            input.value = Input(id, screen)
            val current = state.value
            if (current.runningId == id) {
                report(ctx, id, current.problem)
                return
            }
            report(ctx, null, null)
            try {
                if (ctx.startForegroundService(Intent(ctx, WatchService::class.java)) == null) {
                    pause(ctx, "Не удалось запустить наблюдение")
                }
            } catch (e: RuntimeException) {
                startFailed(ctx, e)
            }
        }

        internal fun background() {
            input.value = input.value?.copy(screen = null)
        }

        private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
