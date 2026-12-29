package com.vabugeode.app.transport

import com.vabugeode.app.demo.DemoDevice
import com.vabugeode.app.model.LinkState
import com.vabugeode.app.protocol.ArchiveWire
import com.vabugeode.app.protocol.HikeResultMsg
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.AckMsg
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.DeviceMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.protocol.ProtocolException
import com.vabugeode.app.protocol.SyncDoneMsg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Виртуальное устройство «по ту сторону BLE». Делает то же, что будет делать
 * BLE-сервер в прошивке: шлёт STATUS раз в секунду, SATS раз в 5 с, новые POINT/MARK
 * по мере записи, отвечает на команды ACK-ами и синхронизацией.
 * Все данные проходят через байтовый кодек — как по радио.
 */
class VirtualTransport(
    private val scope: CoroutineScope,
    private val device: DemoDevice,
) : Transport {

    override val deviceName = VIRTUAL_DEVICE_NAME
    override val key = VIRTUAL_ID
    override val state = MutableStateFlow(LinkState.DISCONNECTED)
    override val incoming = MutableSharedFlow<Packet>(extraBufferCapacity = 8192)

    private var session: Job? = null
    /** Живой сеанс: STATUS и SATS шлются только после SESSION live — как в прошивке. */
    private var live = false
    private var statusOnly = false
    private var seq = 0
    private var sentPoints = 0
    private var sentMarks = 0

    init {
        // Новый поход на устройстве (перезапуск демо) — как перезагрузка платы: связь рвётся
        scope.launch {
            device.restarts.drop(1).collect {
                if (state.value == LinkState.CONNECTED) {
                    disconnect()
                    delay(800)
                    if(device.powered.value)connect()
                }
            }
        }
    }

    override fun connect() {
        if (session != null || !device.powered.value) return
        state.value = LinkState.CONNECTING
        session = scope.launch {
            delay(700) // поиск и подключение
            // Новые записи шлём только после подключения; старое телефон заберёт синхронизацией
            sentPoints = device.pointCount
            sentMarks = device.markCount
            live = false
            statusOnly = false
            state.value = LinkState.CONNECTED
            var tick = 0
            while (isActive) {
                if (live || statusOnly) {
                    emit(Channel.STATUS, device.statusMsg(seq++))
                    if (live && tick % 5 == 0) emit(Channel.STATUS, device.satsMsg())
                }
                pushNew()
                tick++
                delay(1000)
            }
        }
    }

    override fun disconnect() {
        session?.cancel()
        session = null
        state.value = LinkState.DISCONNECTED
    }

    override suspend fun send(data: ByteArray): Boolean = sendCommand(data, null)

    override suspend fun sendDeletion(data: ByteArray, submitted: () -> Unit): Boolean =
        sendCommand(data, submitted)

    override suspend fun sendOnce(data: ByteArray, allowed: () -> Boolean, submitted: () -> Unit): Boolean =
        sendCommand(data, submitted, allowed)

    private suspend fun sendCommand(
        data: ByteArray, submitted: (() -> Unit)?, allowed: () -> Boolean = { true },
    ): Boolean {
        if (state.value != LinkState.CONNECTED) return false
        delay(30) // задержка радио
        if(state.value!=LinkState.CONNECTED || !device.powered.value)return false
        if (!allowed()) return false
        submitted?.invoke()
        ArchiveWire.parseRequest(data)?.let { request ->
            for (reply in device.archive.reply(request, device)) {
                if (state.value != LinkState.CONNECTED || !device.powered.value) return false
                incoming.emit(Packet(Channel.EVENT, reply))
            }
            return true
        }
        val code = Codec.cmdCode(data)
        if(code in 0x30..0x35){emit(Channel.EVENT,AckMsg(code,Proto.ACK_UNSUPPORTED));return true}
        val cmd = try {
            Codec.decodeCmd(data)
        } catch (e: ProtocolException) {
            emit(Channel.EVENT, AckMsg(code, Proto.ACK_BAD_ARGS))
            return true
        }
        val previous=device.hikeStartUtcSec
        val result = device.handle(cmd)
        if(previous!=device.hikeStartUtcSec){sentPoints=0;sentMarks=0}
        if(cmd is Cmd.HikeAction){
            if(device.loseNextReply.value){device.loseNextReply.value=false;return true}
            emit(Channel.EVENT,device.infoMsg())
            emit(Channel.EVENT,device.stateMessage())
            emit(Channel.EVENT,device.stateMessage(result,cmd.operation))
            return true
        }
        if (cmd is Cmd.Mark) {
            // The firmware can broadcast the mark before its ACK. Losing only the ACK
            // must still leave a real row in history without a duplicate on reconnect.
            pushNew()
            if (!device.loseNextReply.compareAndSet(true, false)) emit(Channel.EVENT, AckMsg(code, result))
            return true
        }
        emit(Channel.EVENT, AckMsg(code, result))
        when (cmd) {
            is Cmd.DeleteHike -> emit(Channel.EVENT, HikeResultMsg(code, result, cmd.hike))
            Cmd.GetInfo, Cmd.ReadOptions -> {
                emit(Channel.EVENT, device.infoMsg(withOptions = cmd == Cmd.ReadOptions))
                emit(Channel.EVENT,device.stateMessage())
            }
            is Cmd.HikeEnd -> if(result==Proto.ACK_OK){
                val state=device.archivedEnd(cmd.hike)?:device.lifecycle.value
                emit(Channel.EVENT,state.copy(result=HikeStateMsg.ARCHIVE))
            }
            is Cmd.SyncTrack -> {
                val from = device.firstPointSince(cmd.sinceUtc)
                val to = device.pointCount
                for (i in from until to) emit(Channel.EVENT, device.pointMsg(i))
                emit(Channel.EVENT, SyncDoneMsg(Proto.CMD_SYNC_TRACK, (to - from).toLong()))
                sentPoints = maxOf(sentPoints, to)
            }
            is Cmd.SyncMarks -> {
                val from = device.firstMarkSince(cmd.sinceUtc)
                val to = device.markCount
                for (i in from until to) emit(Channel.EVENT, device.markMsg(i))
                emit(Channel.EVENT, SyncDoneMsg(Proto.CMD_SYNC_MARKS, (to - from).toLong()))
                sentMarks = maxOf(sentMarks, to)
            }
            is Cmd.SyncLog -> {
                val from = device.firstLogAfter(cmd.sinceSeq)
                val to = cmd.limit?.let { minOf(device.logCount, from + it) } ?: device.logCount
                for (i in from until to) emit(Channel.EVENT, device.logMsg(i))
                emit(Channel.EVENT, SyncDoneMsg(Proto.CMD_SYNC_LOG, (to - from).toLong()))
            }
            is Cmd.Session -> {
                live = cmd.live
                statusOnly = cmd.statusOnly
            }
            Cmd.Bye -> disconnect()
            else -> pushNew() // метка по команде появится сразу
        }
        return true
    }

    /** Новые точки и метки, записанные с прошлого раза. */
    private suspend fun pushNew() {
        while (sentPoints < device.pointCount) {
            val point = device.pointMsg(sentPoints++)
            if (live || point.startAnchor) emit(Channel.EVENT, point)
        }
        while (sentMarks < device.markCount) emit(Channel.EVENT, device.markMsg(sentMarks++))
    }

    private suspend fun emit(ch: Channel, m: DeviceMsg) {
        incoming.emit(Packet(ch, Codec.encode(m)))
    }
}
