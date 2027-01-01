package com.vabugeode.app.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.log.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Настоящий гаджет по Bluetooth LE (docs/protocol.md, «GATT» и «Порядок при подключении»).
 * Подключение → MTU 247 → поиск сервиса → подписка на Status и Event → CONNECTED.
 * Сопряжение: команды пишутся только по шифрованной связи; первый раз Android покажет
 * запрос сопряжения — на приборе сначала откройте окно добавления телефона.
 *
 * На реальном железе не проверено.
 */
@SuppressLint("MissingPermission")
class BleTransport(
    private val context: Context,
    private val scope: CoroutineScope,
    val address: String,
    override val deviceName: String,
) : Transport, GattRetry {

    private val retry = GattBackoff { android.os.SystemClock.elapsedRealtime() }
    override fun retryInMs(): Long? = retry.retryInMs()

    override val key = address
    override val state = MutableStateFlow(LinkState.DISCONNECTED)
    override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 8192)

    /** Последняя ошибка для человека (почему не подключилось) */
    val lastError = MutableStateFlow<String?>(null)

    @Volatile var negotiatedMtu: Int = 23
        private set
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var disconnecting = false
    private fun active(g: BluetoothGatt) = g === gatt && !disconnecting
    private var cmdChar: BluetoothGattCharacteristic? = null
    private var setupJob: Job? = null
    private var connectTimeoutJob: Job? = null
    private var disconnectTimeoutJob: Job? = null

    // GATT в Android выполняет одну операцию за раз: следующая — только после ответа на предыдущую
    private val opLock = Mutex()
    private enum class Operation { MTU, SERVICES, DESCRIPTOR, WRITE }
    private class Pending(
        val connection: BluetoothGatt,
        val operation: Operation,
        val attribute: Any?,
        val result: CompletableDeferred<Int> = CompletableDeferred(),
    )

    @Volatile private var pending: Pending? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = synchronized(this@BleTransport) {
            if (g !== gatt) return  // запоздалый ответ предыдущей попытки
            if (disconnecting) {
                if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) cleanup(g)
                return
            }
            // Коды Android: 0 ок, 8 потеря связи, 19 гаджет отключился сам, 22 отключил телефон, 133 общая ошибка стека
            AppLog.log(if (status == BluetoothGatt.GATT_SUCCESS) AppLog.DBG else AppLog.WARN, "GATT", "состояние $newState, код $status")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (state.value == LinkState.CONNECTING && setupJob == null) {
                    setupJob = scope.launch { setup(g) }
                }
            } else if (status == GATT_ERROR || status == CONNECTION_TIMEOUT) {
                recoverGatt(g, "код $status", disconnect = newState != BluetoothProfile.STATE_DISCONNECTED)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                if (state.value == LinkState.CONNECTING && status != BluetoothGatt.GATT_SUCCESS) {
                    lastError.value = "Устройство не ответило (код $status)"
                }
                cleanup(g, disconnect = newState != BluetoothProfile.STATE_DISCONNECTED)
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = synchronized(this@BleTransport) {
            if (!active(g)) return
            if (status == BluetoothGatt.GATT_SUCCESS) negotiatedMtu = mtu
            AppLog.d("GATT", "MTU $mtu, код $status")
            complete(g, Operation.MTU, status)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) =
            complete(g, Operation.SERVICES, status)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
            complete(g, Operation.DESCRIPTOR, status, d)

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            complete(g, Operation.WRITE, status, c)

        // Android 13+
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (g === gatt) onNotify(g, c.uuid, value)
        }

        // Android 12 и старше
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (g === gatt && Build.VERSION.SDK_INT < 33) onNotify(g, c.uuid, c.value ?: return)
        }
    }

    @Synchronized
    private fun onNotify(g: BluetoothGatt, uuid: UUID, value: ByteArray) {
        if (!active(g)) return
        val ch = when (uuid) {
            Proto.CHAR_STATUS -> Channel.STATUS
            Proto.CHAR_EVENT -> Channel.EVENT
            else -> return
        }
        // Archive reads and Room restore can stall the consumer for longer than a live fix lasts.
        val received = if (ch == Channel.STATUS) android.os.SystemClock.elapsedRealtime() else null
        if (!incoming.tryEmit(Packet(ch, value.copyOf(), received))) {
            // Продолжение с пропущенным пакетом могло бы подтвердить неполную выдачу.
            fail(g, "Переполнен буфер Bluetooth. Нужна повторная синхронизация.")
        }
    }

    private fun complete(g: BluetoothGatt, kind: Operation, status: Int, attribute: Any? = null) {
        val current = pending ?: return
        // У обоих дескрипторов подписки одинаковый UUID. Сравниваем именно объект GATT.
        if (active(g) && current.connection === g && current.operation == kind && current.attribute === attribute) {
            current.result.complete(status)
        }
    }

    private suspend fun op(
        g: BluetoothGatt, kind: Operation, attribute: Any? = null,
        timeoutMs: Long = 5_000, start: () -> Boolean,
    ): Int = opLock.withLock {
        if (!active(g)) return@withLock BluetoothGatt.GATT_FAILURE
        val request = Pending(g, kind, attribute)
        pending = request
        var accepted = false
        try {
            accepted = synchronized(this@BleTransport) { active(g) && start() }
            if (!accepted) return@withLock BluetoothGatt.GATT_FAILURE
            val status = withTimeoutOrNull(timeoutMs) { request.result.await() } ?: TIMEOUT
            // После 133 не повторяем команду на повреждённом GATT.
            if (status == GATT_ERROR) recoverGatt(g, "${operationName(request)}: код $status")
            status
        } catch (_: SecurityException) {
            fail(g, NO_ACCESS)
            BluetoothGatt.GATT_FAILURE
        } catch (e: IllegalStateException) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            fail(g, "Bluetooth недоступен")
            BluetoothGatt.GATT_FAILURE
        } finally {
            pending = null
            // Новый WRITE на том же объекте неотличим от ответа на прерванный WRITE.
            // MTU запрашивается один раз и может завершиться позже, уже во время поиска сервисов.
            if (accepted && kind != Operation.MTU && !request.result.isCompleted) {
                recoverGatt(g, "${operationName(request)}: нет ответа")
            }
        }
    }

    // Android 13+ can return a permission denial instead of throwing SecurityException.
    // Only check the immediate submission result. Async GATT status 6 means a different error.
    @androidx.annotation.RequiresApi(33)
    private fun acceptedWrite(g: BluetoothGatt, code: Int): Boolean {
        if (code == BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION) fail(g, NO_ACCESS)
        return code == BluetoothStatusCodes.SUCCESS
    }

    private fun operationName(request: Pending): String =
        (request.attribute as? BluetoothGattDescriptor)?.characteristic?.let { subscription(it) }
            ?: request.operation.name

    private fun subscription(c: BluetoothGattCharacteristic) =
        if (c.uuid == Proto.CHAR_STATUS) "подписка STATUS" else "подписка EVENT"

    private suspend fun setup(g: BluetoothGatt) {
        if (g !== gatt) return
        // MTU 247 accommodates OTA DATA (238 bytes); OTA checks the negotiated value.
        op(g, Operation.MTU) { g.requestMtu(Proto.MTU) }
        val services = op(g, Operation.SERVICES, timeoutMs = 10_000) { g.discoverServices() }
        if (services != BluetoothGatt.GATT_SUCCESS) {
            recoverGatt(g, "поиск сервисов: код $services")
            return
        }
        val svc = g.getService(Proto.SERVICE)
        if (svc == null) {
            fail(g, "У выбранного устройства нет Bluetooth-сервиса «ПОЛИМЕР».")
            return
        }
        val command = svc.getCharacteristic(Proto.CHAR_COMMAND) ?: run {
            fail(g, "Нет характеристики команд")
            return
        }
        for (uuid in listOf(Proto.CHAR_STATUS, Proto.CHAR_EVENT)) {
            val c = svc.getCharacteristic(uuid) ?: run {
                fail(g, "Не та версия прошивки (нет характеристики)")
                return
            }
            if (!enableNotify(g, c)) return
        }
        synchronized(this) {
            if (g !== gatt) return
            cmdChar = command
            connectTimeoutJob?.cancel()
            connectTimeoutJob = null
            lastError.value = null
            retry.reset()
            state.value = LinkState.CONNECTED
        }
    }

    private suspend fun enableNotify(g: BluetoothGatt, c: BluetoothGattCharacteristic): Boolean {
        val label = subscription(c)
        val cccd = c.getDescriptor(CCCD) ?: run {
            fail(g, "$label: отсутствует дескриптор уведомлений")
            return false
        }
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        var registered = false
        for (attempt in 1..3) {
            if (g !== gatt) return false
            var refused: String? = null
            val status = op(g, Operation.DESCRIPTOR, cccd) {
                if (!registered) registered = g.setCharacteristicNotification(c, true)
                if (!registered) {
                    refused = "Android отклонил регистрацию"
                } else if (Build.VERSION.SDK_INT >= 33) {
                    val code = g.writeDescriptor(cccd, value)
                    if (!acceptedWrite(g, code)) refused = "запуск записи, код $code"
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = value
                    @Suppress("DEPRECATION")
                    if (!g.writeDescriptor(cccd)) refused = "запись не начата"
                }
                refused == null
            }
            // A timeout or 133 has already closed this GATT. Never wait for a
            // second callback on an operation with an unknown outcome.
            if (g !== gatt) return false
            if (status == BluetoothGatt.GATT_SUCCESS) return true
            val why = "$label, попытка $attempt: " + (refused ?: "ответ CCCD, код $status")
            // Android may still be enabling encryption on the bonded link.
            // Only CCCD writes are repeated here, never a command or deletion.
            val transient = refused != null || status in AUTH_ERRORS ||
                status == BluetoothGatt.GATT_CONNECTION_CONGESTED || status == BluetoothGatt.GATT_FAILURE
            if (!transient || attempt == 3) {
                recoverGatt(g, why)
                return false
            }
            AppLog.w("GATT", why)
            delay(250L * attempt)
        }
        return false
    }

    @Synchronized
    private fun recoverGatt(g: BluetoothGatt, reason: String, disconnect: Boolean = true) {
        if (!active(g)) return
        val wait = retry.failed()
        AppLog.w("GATT", "$reason, пауза перед повтором ${wait} мс")
        lastError.value = "Соединение Bluetooth прервалось. Повторяем подключение…"
        cleanup(g, disconnect)
    }

    /** При уничтожении ViewModel ждать callback в уже отменённом scope нельзя. */
    @Synchronized
    internal fun close() {
        gatt?.let { cleanup(it, disconnect = true) }
    }

    @Synchronized
    private fun fail(g: BluetoothGatt, why: String) {
        if (g !== gatt) return
        AppLog.e("GATT", why)
        lastError.value = why
        cleanup(g, disconnect = true)
    }

    @Synchronized
    private fun cleanup(g: BluetoothGatt, disconnect: Boolean = false) {
        if (g !== gatt) return
        gatt = null
        disconnecting = false
        disconnectTimeoutJob?.cancel()
        disconnectTimeoutJob = null
        connectTimeoutJob?.cancel()
        connectTimeoutJob = null
        setupJob?.cancel()
        setupJob = null
        pending?.result?.complete(BluetoothGatt.GATT_FAILURE)
        cmdChar = null
        negotiatedMtu = 23
        // Права могли отозвать уже после подключения. Локальный сеанс всё равно закрываем.
        if (disconnect) runCatching { g.disconnect() }
        runCatching { g.close() }
        state.value = LinkState.DISCONNECTED
    }

    @Synchronized
    override fun connect() {
        if (state.value != LinkState.DISCONNECTED) return
        try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null || !adapter.isEnabled) {
                lastError.value = "Bluetooth выключен"
                return
            }
            val device = adapter.getRemoteDevice(address)
            val attempt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (attempt == null) {
                lastError.value = "Bluetooth не готов"
                return
            }
            gatt = attempt
            retry.started()
            lastError.value = null
            state.value = LinkState.CONNECTING
            // На стоянке между маячками до 60 с.
            connectTimeoutJob = scope.launch {
                delay(CONNECT_TIMEOUT_MS)
                synchronized(this@BleTransport) {
                    if (gatt === attempt && state.value == LinkState.CONNECTING) {
                        recoverGatt(attempt, "устройство не ответило за ${CONNECT_TIMEOUT_MS / 1000} с")
                    }
                }
            }
        } catch (_: SecurityException) {
            lastError.value = NO_ACCESS
        } catch (_: IllegalArgumentException) {
            lastError.value = "Неверный адрес устройства"
        } catch (_: IllegalStateException) {
            lastError.value = "Bluetooth не готов"
        }
    }

    @Synchronized
    override fun disconnect() {
        val g = gatt ?: return
        if (disconnecting) return
        // Do not let a pending CCCD retry publish CONNECTED after the user
        // has left this device. No session or BYE exists during setup.
        if (state.value == LinkState.CONNECTING) {
            cleanup(g, disconnect = true)
            return
        }
        // The native handle can survive for another two seconds. End application
        // traffic now, before Android's disconnect callback or any queued write.
        disconnecting = true
        pending?.result?.complete(BluetoothGatt.GATT_FAILURE)
        try {
            g.disconnect()
        } catch (_: SecurityException) {
            cleanup(g)
            return
        } catch (_: IllegalStateException) {
            cleanup(g)
            return
        }
        if (g !== gatt) return
        // Старый прибор уже не виден onCleared после смены источника. Закрываем GATT
        // и по таймауту, и при отмене scope, даже если таймер ещё не успел стартовать.
        val timeout = scope.launch { delay(2_000) }
        disconnectTimeoutJob = timeout
        timeout.invokeOnCompletion { cleanup(g) }
    }

    override suspend fun send(data: ByteArray): Boolean = sendCommand(data, null)

    override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean {
        val g = gatt ?: return false
        val c = cmdChar ?: return false
        // Pairing waits and retries in sendCommand could repeat a command or act on a different hike.
        return write(g, c, submitted) { if (allowed()) data else null } == BluetoothGatt.GATT_SUCCESS
    }

    override suspend fun sendDeletion(data: ByteArray, submitted: () -> Unit): Boolean =
        sendCommand(data, submitted)

    private suspend fun sendCommand(data: ByteArray, submitted: (() -> Unit)?): Boolean {
        if (state.value != LinkState.CONNECTED || disconnecting) return false
        val g = gatt ?: return false
        val c = cmdChar ?: return false
        return writeWithRetries(g, c, submitted) { data } == true
    }

    /** null means the time-sensitive packet expired before submission, without a link error. */
    internal suspend fun sendCurrent(prepare: () -> ByteArray?): Boolean? {
        if (state.value != LinkState.CONNECTED) return false
        val g = gatt ?: return false
        val c = cmdChar ?: return false
        return writeWithRetries(g, c, null, prepare)
    }

    private suspend fun writeWithRetries(
        g: BluetoothGatt,
        c: BluetoothGattCharacteristic,
        submitted: (() -> Unit)?,
        prepare: () -> ByteArray?,
    ): Boolean? {
        var started = false
        val onAccepted: (() -> Unit)? = submitted?.let { notify ->
            { started = true; notify() }
        }
        suspend fun attempt(): Int? {
            var expired = false
            val status = write(g, c, onAccepted) {
                prepare().also { if (it == null) expired = true }
            }
            return status.takeUnless { expired }
        }
        var st = attempt() ?: return null
        // Гаджет занят выгрузкой (буферы BLE заняты уведомлениями) — короткая пауза и ещё раз
        var retry = 0
        while (active(g) && !started && st != BluetoothGatt.GATT_SUCCESS && st != TIMEOUT && st !in AUTH_ERRORS && retry < 3 && state.value == LinkState.CONNECTED) {
            retry++
            AppLog.d("GATT", "запись команды: код $st, повтор $retry")
            delay(150L * retry)
            st = attempt() ?: return null
        }
        if (st != BluetoothGatt.GATT_SUCCESS) AppLog.w("GATT", "запись команды: код $st")
        if (!active(g)) return false
        if (st in AUTH_ERRORS) {
            if (started) return false
            // Команды — только по шифрованной связи: ждём, пока Android проведёт сопряжение, и пробуем снова
            lastError.value = "Подтвердите запрос сопряжения на телефоне"
            val bonded = withTimeoutOrNull(30_000) {
                try {
                    while (active(g) && g.device.bondState != BluetoothDevice.BOND_BONDED) delay(500)
                    active(g)
                } catch (_: SecurityException) {
                    fail(g, NO_ACCESS)
                    false
                }
            } ?: false
            if (!bonded) {
                AppLog.w("GATT", "сопряжение не состоялось за 30 с")
                return false
            }
            lastError.value = null
            st = attempt() ?: return null
        }
        return st == BluetoothGatt.GATT_SUCCESS
    }

    private suspend fun write(
        g: BluetoothGatt, c: BluetoothGattCharacteristic, submitted: (() -> Unit)?,
        prepare: () -> ByteArray?,
    ): Int = op(g, Operation.WRITE, c) {
        val data = prepare() ?: return@op false
        val accepted = if (Build.VERSION.SDK_INT >= 33) {
            acceptedWrite(g, g.writeCharacteristic(c, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT))
        } else {
            @Suppress("DEPRECATION")
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            c.value = data
            @Suppress("DEPRECATION")
            g.writeCharacteristic(c)
        }
        if (accepted) submitted?.invoke()
        accepted
    }

    companion object {
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val TIMEOUT = -1
        private const val GATT_ERROR = 133
        // 8 means link timeout only in onConnectionStateChange, not on CCCD writes.
        private const val CONNECTION_TIMEOUT = 8
        private const val NO_ACCESS = "Нет разрешения на подключение Bluetooth"
        // Нет шифрования/сопряжения (5, 15) и типичная ошибка Android при сопряжении (137)
        private val AUTH_ERRORS = setOf(5, 15, 137)
        private const val CONNECT_TIMEOUT_MS = 90_000L
    }
}
