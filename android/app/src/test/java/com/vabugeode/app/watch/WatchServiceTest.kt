package com.vabugeode.app.watch

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import com.vabugeode.app.data.SharedLinkPrefs
import com.vabugeode.app.data.Source
import com.vabugeode.app.protocol.BeaconMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.transport.FoundGadget
import com.vabugeode.app.transport.GadgetScanner
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchServiceTest {
    private val app = RuntimeEnvironment.getApplication()
    private val link = SharedLinkPrefs(app)
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"
    private val screen = object : GadgetScanner {
        override val found = MutableStateFlow<Map<String, FoundGadget>>(emptyMap())
        override val scanning = MutableStateFlow(true)
        override val error = MutableStateFlow<String?>(null)
        override fun start() = error("service started a borrowed scanner")
        override fun stop() = error("service stopped a borrowed scanner")
    }

    private fun prepare() {
        link.gadgetId = a
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        WatchPrefs(app).apply { enabled = true; phoneAlerts = true }
    }

    private fun emit(id: String, time: Long, mask: Int = Proto.AL_SD_ERROR, battery: Int = 80) {
        val beacon = BeaconMsg(1, 0, mask, null, battery, 7, null, 0, 1, 0)
        screen.found.value += id to FoundGadget(id, "test", -60, beacon, time)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun withService(body: (WatchService) -> Unit) {
        // Инициализировать SQLite до фоновой записи AppLog при смене SDK в Robolectric.
        com.vabugeode.app.store.StoreDb.get(app).openHelper.writableDatabase
        val controller = Robolectric.buildService(WatchService::class.java).create()
        try {
            body(controller.get())
        } finally {
            controller.destroy()
        }
    }

    @Test fun disabledByDefaultAndLateRestartCannotEnableListening() {
        link.gadgetId = a
        WatchService.sync(app, screen)
        assertNull(shadowOf(app).nextStartedService)
        assertFalse(WatchPrefs(app).enabled)
        withService {
            assertEquals(Service.START_NOT_STICKY, it.onStartCommand(null, 0, 1))
            assertFalse(WatchService.state.value.enabled)
        }
        WatchPrefs(app).enabled = true
        assertFalse(WatchPrefs(app).phoneAlerts)
    }

    @Test fun existingOptInIsRetainedAndLegacyGlobalMaskIsIgnored() {
        link.gadgetId = a
        app.getSharedPreferences("watch", Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", true).putInt("notified", Proto.AL_SD_ERROR).apply()
        val prefs = WatchPrefs(app)
        assertTrue(prefs.phoneAlerts)
        assertEquals(0, prefs.notifiedAlerts)
        prefs.phoneAlerts = false
        prefs.processAlerts(Proto.AL_SD_ERROR) { fail("alerts switched off"); true }
        assertEquals(0, prefs.notifiedAlerts)
    }

    @Test fun failedDeliveryDoesNotConsumeAnAlertAndEachBitRearmsIndependently() {
        prepare()
        val prefs = WatchPrefs(app)
        val both = Proto.AL_SD_ERROR or Proto.AL_LOW_BATT
        prefs.processAlerts(both) { false }
        assertEquals(0, prefs.notifiedAlerts)
        val posted = mutableListOf<Int>()
        for (mask in listOf(both, both, Proto.AL_LOW_BATT, both, 0, Proto.AL_SPOOF, Proto.AL_SD_ERROR)) {
            prefs.processAlerts(mask) { posted.add(it) }
        }
        assertEquals(listOf(both, Proto.AL_SD_ERROR, Proto.AL_SD_ERROR), posted)
        link.gadgetId = b
        assertEquals(0, WatchPrefs(app).notifiedAlerts)
    }

    @Config(sdk = [34, 35])
    @Test fun permissionIsCheckedAtLaunchAndAgainByTheService() {
        prepare()
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)
        WatchService.sync(app, screen)
        assertNull(shadowOf(app).nextStartedService)
        assertNotNull(WatchService.state.value.problem)
        assertTrue(WatchPrefs(app).enabled)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN)
        WatchService.sync(app, screen)
        assertNotNull(shadowOf(app).nextStartedService)
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        withService {
            assertEquals(Service.START_NOT_STICKY, it.onStartCommand(Intent(), 0, 1))
            assertNull(WatchService.state.value.runningId)
            assertNotNull(WatchService.state.value.problem)
        }
    }

    @Test fun rejectedStartDoesNotCrashOrPretendTheServiceIsRunning() {
        prepare()
        val denied = object : android.content.ContextWrapper(app) {
            override fun startForegroundService(service: Intent): android.content.ComponentName =
                throw SecurityException("permission changed")
        }
        WatchService.sync(denied, screen)
        assertTrue(WatchService.state.value.enabled)
        assertNotNull(WatchService.state.value.problem)
        assertNull(WatchService.state.value.runningId)
        assertEquals(0, screen.found.subscriptionCount.value)
    }

    @Test
    @Config(sdk = [34, 35])
    fun backgroundScannerRetriesAReportedFailureWithBackoffAndOnlyOneRegistration() {
        prepare()
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val scanner = shadowOf(adapter.bluetoothLeScanner)
        val main = shadowOf(Looper.getMainLooper())
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            WatchService.background()
            main.idle()
            fun failAndWait(seconds: Long) {
                val failed = scanner.scanCallbacks.single()
                failed.onScanFailed(6)
                main.idle()
                assertTrue(scanner.scanCallbacks.isEmpty())
                assertNotNull(WatchService.state.value.problem)
                main.idleFor(java.time.Duration.ofSeconds(seconds - 1))
                assertTrue(scanner.scanCallbacks.isEmpty())
                main.idleFor(java.time.Duration.ofSeconds(1))
                val retry = scanner.scanCallbacks.single()
                assertNotSame(failed, retry)
                assertEquals(a, scanner.activeScans.single().scanFilters().single().deviceAddress)
                assertNull(WatchService.state.value.problem)
                failed.onScanFailed(2)
                assertSame(retry, scanner.scanCallbacks.single())
            }
            failAndWait(60)
            failAndWait(120)
            failAndWait(240)
            main.idleFor(java.time.Duration.ofSeconds(60))
            failAndWait(60)
        }
        main.idle()
        assertTrue(scanner.scanCallbacks.isEmpty())
    }

    @Test
    @Config(sdk = [34, 35])
    fun revokedScanPermissionIgnoresAQueuedBeaconAndPreservesTheUsersOptIn() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)
            emit(a, 1_000, Proto.AL_SD_ERROR)
            assertEquals(0, WatchPrefs(app).notifiedAlerts)
            assertNull(WatchService.state.value.runningId)
            assertNotNull(WatchService.state.value.problem)
            assertTrue(WatchPrefs(app).enabled)
            assertEquals(0, screen.found.subscriptionCount.value)
            screen.found.value = emptyMap()
            shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN)
            WatchService.sync(app, screen)
            service.onStartCommand(Intent(), 0, 2)
            emit(a, 2_000, Proto.AL_SD_ERROR)
            assertEquals(a, WatchService.state.value.runningId)
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
        }
    }

    @Test
    @Config(sdk = [34, 35])
    fun aPendingBackgroundRetryCannotRestartAfterSwitchingToTheScreen() {
        prepare()
        val scanner = shadowOf(app.getSystemService(BluetoothManager::class.java).adapter.bluetoothLeScanner)
        val main = shadowOf(Looper.getMainLooper())
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            WatchService.background()
            main.idle()
            scanner.scanCallbacks.single().onScanFailed(2)
            main.idle()
            WatchService.sync(app, screen)
            main.idleFor(java.time.Duration.ofMinutes(15))
            assertTrue(scanner.scanCallbacks.isEmpty())
            assertEquals(1, screen.found.subscriptionCount.value)
            assertEquals(a, WatchService.state.value.runningId)
        }
    }

    @Test fun switchDropsOldCollectorAndForgetStopsObservation() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            assertEquals(Service.START_STICKY, service.onStartCommand(Intent(), 0, 1))
            emit(a, 1)
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
            assertEquals(1, screen.found.subscriptionCount.value)
            link.gadgetId = b
            WatchService.sync(app, screen)
            emit(a, 2, 0)
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app, a).notifiedAlerts)
            assertEquals(b, WatchService.state.value.runningId)
            assertEquals(0, WatchPrefs(app).notifiedAlerts)
            assertEquals(1, screen.found.subscriptionCount.value)
            emit(b, 1)
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
            link.gadgetId = null
            WatchService.sync(app, screen)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, screen.found.subscriptionCount.value)
            assertFalse(WatchPrefs(app).enabled)
            assertFalse(WatchService.state.value.enabled)
        }
    }

    @Test fun oneFilteredScanOnlyInBackgroundAndNoneInDemo() {
        prepare()
        val scanner = shadowOf(app.getSystemService(BluetoothManager::class.java).adapter.bluetoothLeScanner)
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            assertTrue(scanner.scanCallbacks.isEmpty())
            WatchService.background()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, scanner.scanCallbacks.size)
            assertEquals(a, scanner.activeScans.single().scanFilters().single().deviceAddress)
            assertEquals(0, screen.found.subscriptionCount.value)
            WatchService.sync(app, screen)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(scanner.scanCallbacks.isEmpty())
            link.source = Source.EMULATOR
            WatchService.sync(app, screen)
            WatchService.background()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(scanner.scanCallbacks.isEmpty())
            assertFalse(WatchService.state.value.enabled)
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 2))
        }
    }

    @Test fun notificationStopUpdatesLiveSwitchAndPreventsStickyRestart() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            val summary = shadowOf(manager).allNotifications.single()
            val stop = shadowOf(summary.actions.single().actionIntent).savedIntent
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(stop, 0, 2))
            assertFalse(WatchService.state.value.enabled)
            assertFalse(WatchPrefs(app).enabled)
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 3))
        }
    }

    @Test fun unchangedMinuteAndSummarySkipRepostingButAlertsAndTimeStillAdvance() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            fun posted() = shadowOf(manager).allNotifications.single { it.channelId == WatchService.CH_WATCH }
            emit(a, 1000, 0)
            val first = posted()
            for (second in 2L..59L) {
                emit(a, second * 1000, Proto.AL_SD_ERROR)
                assertSame(first, posted())
            }
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
            emit(a, 61_000, 0)
            val nextMinute = posted()
            assertNotSame(first, nextMinute)
            assertEquals(0, WatchPrefs(app).notifiedAlerts)
            emit(a, 62_000, 0, battery = 79)
            assertNotSame(nextMinute, posted())
            assertTrue(posted().extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("79 %"))
            service.onStartCommand(Intent(), 0, 2)
            assertTrue(posted().extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("79 %"))
        }
    }

    @Test @Config(sdk = [34, 35])
    fun cachedScreenResultCannotClearNewerBackgroundWarning() {
        prepare()
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val radio = shadowOf(adapter.bluetoothLeScanner)
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(java.time.Duration.ofSeconds(10))
        val first = com.vabugeode.app.transport.scanFrame(adapter, a, android.os.SystemClock.elapsedRealtimeNanos())
        val scope = kotlinx.coroutines.MainScope()
        val borrowed = com.vabugeode.app.transport.BleScanner(app, scope)
        borrowed.start()
        try {
            val ui = radio.scanCallbacks.single()
            WatchService.sync(app, borrowed)
            withService { service ->
                service.onStartCommand(Intent(), 0, 1)
                ui.onScanResult(1, first)
                main.idleFor(java.time.Duration.ofSeconds(5))
                WatchService.background()
                main.idle()
                val worker = radio.scanCallbacks.single { it !== ui }
                worker.onScanResult(1, com.vabugeode.app.transport.scanFrame(adapter, a,
                    android.os.SystemClock.elapsedRealtimeNanos(), Proto.AL_SD_ERROR))
                main.idle()
                assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
                WatchService.sync(app, borrowed)
                main.idle()
                assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
                main.idleFor(java.time.Duration.ofSeconds(5))
                ui.onScanResult(1, com.vabugeode.app.transport.scanFrame(adapter, a,
                    android.os.SystemClock.elapsedRealtimeNanos()))
                main.idle()
                assertEquals(0, WatchPrefs(app).notifiedAlerts)
            }
        } finally {
            borrowed.stop()
            scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        }
        assertTrue(radio.scanCallbacks.isEmpty())
    }

    @Test fun wallClockRollbackCannotSuppressSilenceReportOrBackgroundRecovery() {
        prepare()
        val scanner = shadowOf(app.getSystemService(BluetoothManager::class.java).adapter.bluetoothLeScanner)
        val main = shadowOf(Looper.getMainLooper())
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            // The phone clock has been corrected backwards relative to the last received beacon.
            emit(a, System.currentTimeMillis() + 86_400_000, 0)
            WatchService.background()
            main.idle()
            val old = scanner.scanCallbacks.single()
            main.idleFor(java.time.Duration.ofMinutes(10))
            assertSame(old, scanner.scanCallbacks.single())
            main.idleFor(java.time.Duration.ofMinutes(1))
            assertNotSame(old, scanner.scanCallbacks.single())
            val latest = shadowOf(manager).allNotifications.single { it.channelId == WatchService.CH_WATCH }
            assertTrue(latest.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().startsWith("Нет сигнала"))
            assertEquals(a, scanner.activeScans.single().scanFilters().single().deviceAddress)
        }
        assertTrue(scanner.scanCallbacks.isEmpty())
    }

    @Test fun coalescedScreenTransitionKeepsTheOriginalSubscriptionUsable() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            emit(a, 1, 0)
            // Both writes reach StateFlow before the UI dispatcher can collect the intermediate state.
            val both = java.util.concurrent.FutureTask<Unit> {
                WatchService.background()
                WatchService.sync(app, screen)
            }
            Thread(both).start()
            both.get(5, java.util.concurrent.TimeUnit.SECONDS)
            emit(a, 2)
            assertEquals(1, screen.found.subscriptionCount.value)
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
        }
    }

    @Test fun blockedNotificationsAreRetriedAfterPermissionReturns() {
        prepare()
        shadowOf(manager).setNotificationsEnabled(false)
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            emit(a, 1)
            assertFalse(WatchService.state.value.alertsAvailable)
            assertEquals(0, WatchPrefs(app).notifiedAlerts)
            shadowOf(manager).setNotificationsEnabled(true)
            WatchService.sync(app, screen)
            emit(a, 2)
            assertTrue(WatchService.state.value.alertsAvailable)
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
            assertEquals(1, shadowOf(manager).allNotifications.count { it.channelId == WatchService.CH_ALERTS })
        }
    }

    private fun currentAlert() = shadowOf(manager).allNotifications.singleOrNull { it.channelId == WatchService.CH_ALERTS }

    private fun alertText(): String = requireNotNull(currentAlert()).extras
        .getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString()

    @Test
    @Config(sdk = [34, 35])
    fun aSecondProblemKeepsAllActiveAlertsAndPartialClearUpdatesSilently() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            emit(a, 1, Proto.AL_SD_ERROR)
            assertTrue(alertText().contains("Ошибка карты SD"))
            emit(a, 2, Proto.AL_SD_ERROR or Proto.AL_LOW_BATT)
            assertTrue(alertText().contains("Ошибка карты SD"))
            assertTrue(alertText().contains("Низкий заряд"))
            val both = currentAlert()
            emit(a, 3, Proto.AL_SD_ERROR or Proto.AL_LOW_BATT)
            assertSame(both, currentAlert())
            emit(a, 4, Proto.AL_LOW_BATT)
            assertTrue(alertText().contains("Низкий заряд"))
            assertFalse(alertText().contains("Ошибка карты SD"))
            assertTrue(currentAlert()!!.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0)
            emit(a, 5, 0)
            assertNull(currentAlert())
            emit(a, 6, Proto.AL_SD_ERROR)
            assertTrue(alertText().contains("Ошибка карты SD"))
            assertEquals(0, currentAlert()!!.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE)
        }
    }

    @Test
    @Config(sdk = [34, 35])
    fun oldCriticalWarningCannotRemainWhenOnlyTheSdAlertIsActive() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            emit(a, 1, Proto.AL_CRIT_BATT or Proto.AL_SD_ERROR)
            assertTrue(alertText().contains("Критический заряд"))
            emit(a, 2, Proto.AL_SD_ERROR)
            assertTrue(alertText().contains("Ошибка карты SD"))
            assertFalse(alertText().contains("Критический заряд"))
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
        }
    }

    @Test
    @Config(sdk = [34, 35])
    fun partialClearMustNotResurfaceADismissedAlert() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            emit(a, 1, Proto.AL_SD_ERROR or Proto.AL_LOW_BATT)
            val id = manager.activeNotifications.single { it.notification.channelId == WatchService.CH_ALERTS }.id
            manager.cancel(id)
            emit(a, 2, Proto.AL_SD_ERROR)
            assertNull(currentAlert())
            emit(a, 3, Proto.AL_SD_ERROR or Proto.AL_CRIT_BATT)
            assertTrue(alertText().contains("Ошибка карты SD"))
            assertTrue(alertText().contains("Критический заряд"))
        }
    }

    @Test
    @Config(sdk = [34, 35])
    fun permissionRestoredAfterALaterWarningPostsTheWholeCurrentSetOnlyOnce() {
        prepare()
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            emit(a, 1, Proto.AL_SD_ERROR)
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val both = Proto.AL_LOW_BATT or Proto.AL_SD_ERROR
            emit(a, 2, both)
            assertEquals(Proto.AL_SD_ERROR, WatchPrefs(app).notifiedAlerts)
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            emit(a, 3, both)
            assertEquals(both, WatchPrefs(app).notifiedAlerts)
            assertTrue(alertText().contains("Низкий заряд"))
            assertTrue(alertText().contains("Ошибка карты SD"))
            val posted = currentAlert()
            emit(a, 4, both)
            assertSame(posted, currentAlert())
        }
    }

    @Test fun blockedAlertsChannelDoesNotCountAsDelivered() {
        prepare()
        manager.createNotificationChannel(NotificationChannel(WatchService.CH_ALERTS, "test", NotificationManager.IMPORTANCE_NONE))
        WatchService.sync(app, screen)
        withService { service ->
            service.onStartCommand(Intent(), 0, 1)
            emit(a, 1)
            assertFalse(WatchService.state.value.alertsAvailable)
            assertEquals(0, WatchPrefs(app).notifiedAlerts)
        }
    }
}
