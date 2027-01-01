package com.vabugeode.app.demo

import com.vabugeode.app.astro.SunCalc
import com.vabugeode.app.protocol.HikeStateMsg
import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.DeviceOptions
import com.vabugeode.app.data.toTrackPoint
import com.vabugeode.app.data.toMark
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import com.vabugeode.app.model.DeviceStatus
import com.vabugeode.app.model.EnvState
import com.vabugeode.app.model.GpsFix
import com.vabugeode.app.model.GpsState
import com.vabugeode.app.model.Mark
import com.vabugeode.app.model.MarkType
import com.vabugeode.app.model.PositionSource
import com.vabugeode.app.model.PowerMode
import com.vabugeode.app.model.PowerState
import com.vabugeode.app.model.Satellite
import com.vabugeode.app.model.SpoofReason
import com.vabugeode.app.model.TrackPoint
import com.vabugeode.app.protocol.BeaconMsg
import com.vabugeode.app.protocol.CheckMsg
import com.vabugeode.app.protocol.Cmd
import com.vabugeode.app.protocol.InfoMsg
import com.vabugeode.app.protocol.LogMsg
import com.vabugeode.app.protocol.MarkMsg
import com.vabugeode.app.protocol.PointMsg
import com.vabugeode.app.protocol.Proto
import com.vabugeode.app.protocol.SatMsg
import com.vabugeode.app.protocol.SatsMsg
import com.vabugeode.app.protocol.StatusMsg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.roundToInt
import kotlin.random.Random

enum class EmulatorRestMode { SCENARIO, WALK, REST }

/**
 * Виртуальное устройство: ведёт себя как прошивка — пишет «на SD» трек и метки,
 * принимает команды и отдаёт данные в виде сообщений протокола (docs/protocol.md).
 * Наружу общается только через [VirtualTransport] байтами — как настоящий ESP32 по BLE.
 *
 * Симулирует поход под Петербургом. Сценарий:
 * - обычный запуск IDLE; отдельный START через протокол V2;
 * - restart(historyMin) генерирует подготовленные записи для тестов/истории;
 * - дальше поход идёт вживую с ускорением времени;
 * - после заката резко падает температура (исходная идея проекта);
 * - стоянки с выключенным GPS, потеря сигнала в здании, эпизоды подмены GNSS.
 */
class DemoDevice(
    private val scope: CoroutineScope,
    autoStart: Boolean = true,
    private val storage: EmulatorStorage? = null,
    initialWalkingSpeedKmh: Double = DEFAULT_WALKING_KMH,
    initialRestMode: EmulatorRestMode = EmulatorRestMode.SCENARIO,
    private val uptimeMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {

    private val zone = ZoneId.of("Europe/Moscow")
    private val rnd = Random(42)

    /** Чёрный список «на SD» — меняется командой BLACKLIST. */
    var blacklist: List<Cmd.Blacklist.Entry> = listOf(
        Cmd.Blacklist.Entry(60.0346, 30.5693, 1000),
        Cmd.Blacklist.Entry(60.1161, 31.3864, 1000),
    )
        private set

    /** Сигнал перезапуска/выключения для транспорта; сам по себе не создаёт новый ID. */
    val restarts = MutableStateFlow(0)

    /** Во сколько раз демо-время быстрее реального. */
    val speed = MutableStateFlow(30)
    private val walkingSpeedTarget = MutableStateFlow(
        initialWalkingSpeedKmh.takeIf { it.isFinite() }?.coerceIn(MIN_WALKING_KMH, MAX_WALKING_KMH) ?: DEFAULT_WALKING_KMH,
    )
    val walkingSpeedKmh = walkingSpeedTarget.asStateFlow()
    private val restSetting = MutableStateFlow(initialRestMode)
    val restMode = restSetting.asStateFlow()

    fun setWalkingSpeedKmh(kmh: Double) {
        if (!kmh.isFinite()) return
        val target = kmh.coerceIn(MIN_WALKING_KMH, MAX_WALKING_KMH)
        if (walkingSpeedTarget.value == target) return
        walkingSpeedTarget.value = target
        publish()
    }

    fun setRestMode(mode: EmulatorRestMode) {
        if (restSetting.value == mode) return
        val wasResting = isResting()
        if (powered.value && recording && lifecycle.value.phase == HikeStateMsg.ACTIVE &&
            wasResting != isResting(mode)
        ) {
            appendPointIfNew(wasResting, spoofTarget(), isIndoor())
        }
        restSetting.value = mode
        publish()
    }


    // ---- Внутреннее состояние симуляции ----
    private var startMs = 0L
    private var simMs = 0L
    private var sunsetMs = 0L
    private var lat = START_LAT
    private var lon = START_LON
    private var heading = 40.0
    private var steps = 0
    private var distanceM = 0.0
    private var usedMah = 0.0
    private var lastCurrent = 0.0
    private var dischargeAverageMa = NOMINAL_DISCHARGE_MA
    private var dischargeWeightSeconds = 60.0
    private var tempNoise = 0.0
    private var pressNoise = 0.0
    private var sinceLastPointMs = Long.MAX_VALUE
    private var recording = true
    private var measurementGapPending = false
    private var markSeq = 0
    private var points = ArrayList<TrackPoint>()
    private var markList = ArrayList<Mark>()

    // Счисление по шагам: оценка позиции, пока GPS нет или он подменён
    private var pdrLat = 0.0
    private var pdrLon = 0.0
    private var pdrActive = false
    private var prevSpoof = false

    private var job: Job? = null
    // Свой hike_start у каждого запуска приложения (секунды внутри минуты): иначе база склеит старый и новый демо-походы
    private var restartCount = ((System.currentTimeMillis() / 1000) % 60).toInt()
    private var current: DeviceStatus? = null
    private var timeSynced = false

    // Журнал гаджета (как в прошивке): номер растёт всё время жизни, перезапуск сценария его не сбрасывает
    private val logs = ArrayDeque<LogMsg>()
    private var logSeq = 0L
    private var debug = true
    private var lastBeatMs = 0L
    private var logResting = false
    private var logSpoof = false
    private var logIndoor = false
    private var movingIntervalMs = 10_000L
    private var idleIntervalMs = 60_000L
    private val scriptedDone = mutableSetOf<Int>()

    val lifecycle=MutableStateFlow(HikeStateMsg(0,255,1,0,0,0))
    val sdFailed=MutableStateFlow(false)
    val powered=MutableStateFlow(true)
    val loseNextReply=MutableStateFlow(false)
    private var preparedTarget: Cmd.HikeTarget? = null
    internal val hikeTarget: Pair<Double, Double>?
        get() = preparedTarget?.takeIf { target ->
            val state = lifecycle.value
            target.hike == state.hike && (state.phase == HikeStateMsg.ACTIVE || state.phase == HikeStateMsg.RECOVERY)
        }?.position
    private var lastAction: Cmd.HikeAction?=null
    internal val archive = EmulatorArchive()
    private var checkpointAt=0L
    private var savedCheckpoint:ByteArray?=null
    private val autoResumeWindowMs = 3_600_000L

    private val selected = MutableStateFlow(true)

    internal fun setSelected(value: Boolean) { selected.value = value }

    init { if(autoStart) boot() }

    private fun runClock() {
        job?.cancel()
        job=scope.launch {
            while(isActive){
                delay(TICK_MS)
                val phase = lifecycle.value.phase
                val idle = phase == HikeStateMsg.IDLE || phase == HikeStateMsg.ENDED
                // The idle simulator only advances its clock. While a real device is
                // selected, skip periodic status generation and synchronous snapshots.
                // Keep recording, manual pauses, recovery and power loss running.
                val ticks = if (!selected.value && powered.value && idle) {
                    val since = uptimeMs()
                    selected.first { it }
                    1 + (uptimeMs() - since).coerceAtLeast(0) / TICK_MS
                } else 1L
                val tick = ticks * TICK_MS * speed.value
                if(powered.value){
                    advance(tick);scriptedMarks();publish()
                    if(simMs-checkpointAt>=300_000){checkpoint();checkpointAt=simMs}
                } else simMs+=tick
            }
        }
    }

    private fun boot() {
        val saved=storage?.load()
        if(saved!=null){
            try { restore(saved) } catch(_:Exception){
                lifecycle.value=HikeStateMsg(4,255,1,0,0,0)
                recording=false;publish();runClock();return
            }
        }else{
            restart(historyMin=0,live=false)
            lifecycle.value=HikeStateMsg(0,255,1,0,0,0)
            recording=false;points.clear();markList.clear();publish();checkpoint()
        }
        // Opening the app restores the running simulator without simulating a device reboot.
        runClock()
    }

    fun reboot(downtimeSeconds: Long = 0) {
        val timeBefore=simMs
        restoreForPowerCycle()
        simMs=maxOf(simMs,timeBefore)+downtimeSeconds*1_000
        val old=lifecycle.value
        powered.value=true
        if (old.phase==HikeStateMsg.ACTIVE && recording) {
            val last=points.lastOrNull { it.src!=PositionSource.PAUSE || !it.breakBefore }?.tsUtcMs
            val resume=last!=null && last/1_000>=old.hike && timeSynced && !sdFailed.value &&
                simMs>=points.last().tsUtcMs && recoveryPointTime()-last in 0 until autoResumeWindowMs
            lifecycle.value=old.copy(phase=HikeStateMsg.RECOVERY,revision=old.revision+1)
            recording=false
            if (resume) {
                val before=snapshot()
                appendRecoveryPoint()
                lifecycle.value=old.copy(revision=old.revision+1)
                recording=true
                if (!checkpoint()) restore(before)
            }
        }
        publish();checkpoint();restarts.value++
    }

    private fun recoveryPointTime() = points.lastOrNull()?.let { maxOf(simMs,(it.tsUtcMs/1_000+1)*1_000) } ?: simMs

    private fun appendRecoveryPoint() {
        simMs=recoveryPointTime()
        points.add(makePoint(true,null,false).copy(src=PositionSource.PAUSE,lat=Double.NaN,lon=Double.NaN,breakBefore=true,measurementGap=false))
        sinceLastPointMs=Long.MAX_VALUE
        pdrActive=false
    }

    fun losePower() {
        val timeBefore=simMs
        restoreForPowerCycle()
        simMs=maxOf(simMs,timeBefore)
        powered.value=false;checkpoint();restarts.value++
    }

    private fun restoreForPowerCycle() {
        // Already recorded points are on the virtual SD. The periodic snapshot
        // is for restoring the Android process and may be older than those points.
        val saved = if (lifecycle.value.phase == HikeStateMsg.ERROR) storage?.load() ?: savedCheckpoint else snapshot()
        if (saved != null && runCatching { restore(saved) }.isFailure) {
            lifecycle.value = HikeStateMsg(HikeStateMsg.ERROR, 255, 1, 0, 0, 0)
        }
    }

    fun shutdown(finish: Boolean): Boolean {
        if(finish && lifecycle.value.phase in listOf(1,2)){
            val state=lifecycle.value
            if(handle(Cmd.HikeAction(2,state.hike,state.revision,java.util.UUID.randomUUID().leastSignificantBits.and(0xffffffffL).coerceAtLeast(1)))!=Proto.ACK_OK)return false
        }
        if(sdFailed.value)return false
        val before=snapshot()
        val current=lifecycle.value
        if(current.phase==HikeStateMsg.ACTIVE) {
            lifecycle.value=current.copy(phase=HikeStateMsg.RECOVERY,revision=current.revision+1)
            recording=false
        }
        powered.value=false
        if(!checkpoint()){restore(before);return false}
        restarts.value++;return true
    }

    fun setSdFailure(failed: Boolean){sdFailed.value=failed;publish()}
    fun archivedEnd(id: Long)=archive.completion(id)
    fun stateMessage(result:Int=255,operation:Long=lifecycle.value.operation)=lifecycle.value.copy(result=result,operation=operation)

    fun hikeAction(cmd: Cmd.HikeAction): Int {
        val old=lifecycle.value
        if(cmd.action !in 1..3 || cmd.operation !in 1..0xffffffffL || cmd.revision !in 1..0xffffffffL)return Proto.ACK_BAD_ARGS
        if(old.phase!=4 && lastAction==cmd)return Proto.ACK_OK
        if(!powered.value||sdFailed.value||old.phase==4||cmd.expectedHike!=old.hike||cmd.revision!=old.revision)return Proto.ACK_BUSY
        if((cmd.action==1&&old.phase !in listOf(0,3)) || (cmd.action==2&&old.phase !in listOf(1,2)) ||
            (cmd.action==3&&old.phase!=2))return Proto.ACK_BUSY
        if (cmd.action == HikeStateMsg.START && !archive.reserveSpace(this)) return Proto.ACK_BUSY
        val before=snapshot()
        when(cmd.action){
            1 -> {
                val next=maxOf(simMs/1000,old.hike+1)
                val clockTrusted=timeSynced
                val target = preparedTarget?.takeIf { it.hike == old.hike && it.revision == old.revision }
                restart(historyMin=0,live=false,notify=false)
                preparedTarget = target?.copy(hike = next, revision = old.revision + 1)
                timeSynced=clockTrusted
                startMs=next*1000;simMs=startMs;points.clear();markList.clear()
                lifecycle.value=HikeStateMsg(1,255,old.revision+1,next,0,cmd.operation)
                recording=true
                points.add(makePoint(resting = isResting(), spoof = null, indoor = false))
                sinceLastPointMs = 0
            }
            2 -> {
                if (old.phase == HikeStateMsg.ACTIVE && recording) {
                    appendPointIfNew(isResting(), spoofTarget(), isIndoor())
                }
                measurementGapPending=false
                recording=false
                lifecycle.value=old.copy(phase=3,revision=old.revision+1,endedAt=simMs/1000,operation=cmd.operation)
            }
            3 -> {
                appendRecoveryPoint()
                recording=true;lifecycle.value=old.copy(phase=1,revision=old.revision+1,operation=cmd.operation)
            }
            else -> return Proto.ACK_BAD_ARGS
        }
        if (cmd.action == HikeStateMsg.FINISH) archive.finish(this)
        lastAction=cmd;publish()
        if(!checkpoint()){restore(before);lifecycle.value=lifecycle.value.copy(phase=4);recording=false;publish();runClock();return Proto.ACK_BUSY}
        runClock();return Proto.ACK_OK
    }

    fun checkpoint(): Boolean = runCatching {
        if(lifecycle.value.phase==4)return false
        val bytes=snapshot()
        if(storage?.save(bytes)==false)false else {savedCheckpoint=bytes;true}
    }.getOrDefault(false)

    /** Compute the checksum on the writer's buffer. Only the finished record is copied out. */
    private class SnapshotOutput(pointCount: Int) : ByteArrayOutputStream(
        // Avoid repeated copies while recording, without reserving the whole archive.
        256 + pointCount.coerceAtMost(200_000) * (Int.SIZE_BYTES + Proto.POINT_ALT_SIZE),
    ) {
        fun checksum(): Long {
            val crc = java.util.zip.CRC32()
            crc.update(buf, 0, count)
            return crc.value
        }
    }

    fun snapshot(): ByteArray {
        val bytes = SnapshotOutput(points.size)
        DataOutputStream(bytes).use { out ->
            fun packet(b:ByteArray){out.writeInt(b.size);out.write(b)}
            out.writeInt(0x56325331);packet(Codec.encode(lifecycle.value))
            out.writeBoolean(lastAction!=null);lastAction?.let {packet(Codec.encode(it))}
            out.writeLong(startMs);out.writeLong(simMs);out.writeLong(sunsetMs)
            out.writeDouble(lat);out.writeDouble(lon);out.writeDouble(heading);out.writeInt(steps)
            out.writeDouble(distanceM);out.writeDouble(usedMah);out.writeBoolean(recording)
            out.writeBoolean(timeSynced);out.writeBoolean(powered.value)
            out.writeInt(points.size);for(i in points.indices)packet(Codec.encode(pointMsg(i)))
            out.writeInt(markList.size);for(i in markList.indices)packet(Codec.encode(markMsg(i)))
            out.writeInt(0) // Legacy END receipts are now part of the archive.
            out.writeBoolean(measurementGapPending)
            out.writeBoolean(preparedTarget != null)
            preparedTarget?.let { packet(Codec.encode(it)) }
            archive.write(out, ::packet)
            out.writeLong(bytes.checksum())
        }
        return bytes.toByteArray()
    }

    private fun restore(bytes: ByteArray) {
        require(bytes.size>=12)
        val size=bytes.size-8
        require(java.nio.ByteBuffer.wrap(bytes,size,8).long==java.util.zip.CRC32().apply{update(bytes,0,size)}.value)
        DataInputStream(ByteArrayInputStream(bytes, 0, size)).use { input ->
            fun packet():ByteArray {val size=input.readInt();require(size in 2..1024);return ByteArray(size).also {input.readFully(it)}}
            // Every counted item needs at least a four-byte length and
            // two packet bytes, including archived records. Bound allocation
            // by the bytes still present, also for older checkpoints.
            fun count() = input.readInt().also { require(it in 0..(input.available() / 6)) }
            require(input.readInt()==0x56325331)
            lifecycle.value=Codec.decodeMsg(packet()) as HikeStateMsg
            lastAction=if(input.readBoolean())Codec.decodeCmd(packet()) as Cmd.HikeAction else null
            startMs=input.readLong();simMs=input.readLong();sunsetMs=input.readLong()
            lat=input.readDouble();lon=input.readDouble();heading=input.readDouble();steps=input.readInt()
            distanceM=input.readDouble();usedMah=input.readDouble();recording=input.readBoolean()
            timeSynced=input.readBoolean();powered.value=input.readBoolean()
            val pointCount = count()
            points = ArrayList<TrackPoint>(pointCount).also { list ->
                repeat(pointCount) {
                    val point = Codec.decodeMsg(packet()) as PointMsg
                    list += point.toTrackPoint().copy(speedKmh = point.speedKmh)
                }
            }
            val markCount = count()
            markList = ArrayList<Mark>(markCount).also { list ->
                repeat(markCount) { list += (Codec.decodeMsg(packet()) as MarkMsg).toMark() }
            }
            val legacy = List(count()) { Codec.decodeMsg(packet()) as HikeStateMsg }
            measurementGapPending=input.available()>0 && input.readBoolean()
            preparedTarget = if (input.available() > 0 && input.readBoolean()) {
                Codec.decodeCmd(packet()) as Cmd.HikeTarget
            } else null
            archive.read(input, legacy, ::count, ::packet)
            val state = lifecycle.value
            if (state.phase == HikeStateMsg.ENDED && archive.needsRecords(state.hike)) archive.finish(this)
            require(input.available()==0);markSeq=markList.maxOfOrNull{it.id}?:0
        }
        dischargeAverageMa = NOMINAL_DISCHARGE_MA
        dischargeWeightSeconds = 60.0
        publish()
    }

    /**
     * Генератор подготовленного сценария для тестов и искусственной истории.
     * Пользовательское начало/завершение проходят только через HIKE_ACTION.
     * historyMin — сколько минут похода «уже записано» к моменту открытия.
     */
    fun restart(historyMin: Int = 120, day: LocalDate = LocalDate.now(zone), live: Boolean = true, notify: Boolean = true) {
        job?.cancel()
        val today = day
        // +N секунд на каждый перезапуск: у каждого похода свой hike_start, как на настоящем устройстве
        startMs = today.atTime(14, 0).atZone(zone).toInstant().toEpochMilli() + restartCount * 1000L
        restartCount++
        simMs = startMs
        sunsetMs = SunCalc.times(today, START_LAT, START_LON).sunsetUtcMs ?: (startMs + 3 * HOUR)
        lat = START_LAT; lon = START_LON; heading = 40.0
        steps = 0; distanceM = 0.0; usedMah = 420.0
        dischargeAverageMa = NOMINAL_DISCHARGE_MA
        dischargeWeightSeconds = 60.0
        tempNoise = 0.0; pressNoise = 0.0
        sinceLastPointMs = Long.MAX_VALUE
        recording = true; measurementGapPending = false; markSeq = 0
        points = ArrayList(); markList = ArrayList()
        pdrActive = false; prevSpoof = false
        scriptedDone.clear()
        timeSynced = false

        lifecycle.value=HikeStateMsg(1,255,lifecycle.value.revision+1,startMs/1000,0,0)
        lastAction=null
        preparedTarget = null

        // История: первые 2 часа похода считаем сразу
        logLine(2, 0, "включение: питание, прошивка V2 (эмулятор)")
        logLine(2, 5, "SD 7580 МБ, свободно 7400 МБ")
        logLine(1, 6, "часы не проверены — ждём телефон или GPS")
        logLine(2, 0, "новый поход ${startMs / 1000}")
        logResting = false; logSpoof = false; logIndoor = false; lastBeatMs = startMs
        if (historyMin > 0) addMarkInternal(MarkType.MARK, "Старт похода")
        val historyEnd = startMs + historyMin * 60_000L
        while (simMs < historyEnd) {
            advance(5_000)
            scriptedMarks()
        }
        publish()
        if(notify)restarts.value++
        if (!live) return

        runClock()
    }

    // ---- Сценарий ----

    private fun minute(): Double = (simMs - startMs) / 60_000.0

    /** First stop at 45 min, then 15 min resting and 50 min walking per cycle. */
    private fun scenarioPhaseMs(): Long {
        val elapsed = simMs - startMs - FIRST_WALK_MS
        return if (elapsed < 0) elapsed else elapsed % CYCLE_MS
    }

    private fun isResting(mode: EmulatorRestMode = restSetting.value): Boolean = when (mode) {
        EmulatorRestMode.REST -> true
        EmulatorRestMode.WALK -> false
        EmulatorRestMode.SCENARIO -> scenarioPhaseMs() in 0L until REST_MS
    }

    private fun untilTransitionMs(): Long {
        if (restSetting.value != EmulatorRestMode.SCENARIO) return Long.MAX_VALUE
        val phase = scenarioPhaseMs()
        return when {
            phase < 0 -> -phase
            phase < REST_MS -> REST_MS - phase
            else -> CYCLE_MS - phase
        }
    }

    /** Эпизоды подмены (минуты от старта). */
    private fun spoofTarget(): Pair<Double, Double>? {
        val m = minute()
        return when {
            m in 128.0..140.0 -> 60.0346 to 30.5693
            m in 252.0..262.0 -> 60.1161 to 31.3864
            else -> null
        }
    }

    /** Потеря сигнала внутри здания (урбекс). */
    private fun isIndoor(): Boolean = minute() in 196.0..206.0

    private fun scriptedMarks() {
        if(lifecycle.value.phase!=1 || !recording || sdFailed.value)return
        val m = minute().toInt()
        val script = mapOf(
            32 to (MarkType.INTERESTING to "Старая водонапорная башня"),
            70 to (MarkType.ENTER to "Зашли на территорию"),
            82 to (MarkType.FOUND to "Граффити на стене цеха"),
            84 to (MarkType.TEXT to "Вода"),
            101 to (MarkType.GUARD to "Собака, уходим"),
            196 to (MarkType.ENTER to "Зашли в корпус"),
            206 to (MarkType.FOUND to "Крыша, вид на закат"),
        )
        script[m]?.let { (type, text) ->
            if (scriptedDone.add(m)) addMarkInternal(type, text)
        }
    }

    // ---- Шаг симуляции ----

    private fun advance(dtMs: Long) {
        if (lifecycle.value.phase != HikeStateMsg.ACTIVE || !recording || !powered.value) {
            simMs += dtMs
            return
        }
        // A fast clock tick can straddle a stop. Finish each interval in its
        // original mode and save a boundary point before changing cadence.
        var left = dtMs
        while (left > 0) {
            val boundary = untilTransitionMs()
            val slice = minOf(left, boundary)
            advanceSlice(slice, isResting(), slice == boundary)
            left -= slice
        }
    }

    private fun advanceSlice(dtMs: Long, resting: Boolean, atTransition: Boolean) {
        simMs += dtMs
        val dt = dtMs / 1000.0
        val spoof = spoofTarget()
        val indoor = isIndoor()
        // Движение
        if (!resting) {
            heading += rnd.nextGaussian() * 6.0 * sqrt(dt / 5.0)
            // Не уходим дальше ~3 км от старта: плавно разворачиваемся
            val dLatM = (lat - START_LAT) * M_PER_DEG
            val dLonM = (lon - START_LON) * M_PER_DEG * cos(Math.toRadians(lat))
            if (sqrt(dLatM * dLatM + dLonM * dLonM) > 2500) {
                val toStart = Math.toDegrees(atan2(-dLonM, -dLatM))
                heading += angleDiff(toStart, heading) * 0.05
            }
            val speedMs = walkingSpeedSampleKmh() / 3.6 * (if (indoor) 0.4 else 1.0)
            val d = speedMs * dt
            lat += d * cos(Math.toRadians(heading)) / M_PER_DEG
            lon += d * sin(Math.toRadians(heading)) / (M_PER_DEG * cos(Math.toRadians(lat)))
            val previousStepsAtDistance = (distanceM / STEP_M).toInt()
            distanceM += d
            steps += (distanceM / STEP_M).toInt() - previousStepsAtDistance
            if (pdrActive) {
                // Оценка по шагам немного «уплывает» (~5 % пути)
                val err = Math.toRadians(heading + 8.0)
                pdrLat += d * 1.02 * cos(err) / M_PER_DEG
                pdrLon += d * 1.02 * sin(err) / (M_PER_DEG * cos(Math.toRadians(lat)))
            }
        }

        // PDR включается при подмене или потере сигнала, от последней достоверной точки
        val needPdr = (spoof != null || indoor) && !resting
        if (needPdr && !pdrActive) {
            val lastGood = points.lastOrNull { !it.spoof && it.src == PositionSource.GPS }
            pdrLat = lastGood?.lat ?: lat
            pdrLon = lastGood?.lon ?: lon
            pdrActive = true
        } else if (!needPdr && pdrActive) {
            pdrActive = false
        }

        // Ток потребления
        val current = when {
            resting -> 13.0 + rnd.nextGaussian()
            else -> 47.0 + rnd.nextGaussian() * 3
        }
        lastCurrent = current
        usedMah += current * dt / 3600.0
        dischargeWeightSeconds = minOf(dischargeWeightSeconds + dt, 30 * 60.0)
        dischargeAverageMa += (current - dischargeAverageMa) * dt / dischargeWeightSeconds

        // Медленные колебания: воздух не скачет на градус за 10 секунд
        val k = dt / 60.0
        tempNoise = (tempNoise * (1 - 0.05 * k) + rnd.nextGaussian() * 0.04 * sqrt(k)).coerceIn(-0.5, 0.5)
        pressNoise = (pressNoise * 0.95 + rnd.nextGaussian() * 0.02).coerceIn(-0.3, 0.3)

        // Запись точки: раз в 10 с в движении, раз в 60 с на стоянке
        sinceLastPointMs = if (sinceLastPointMs == Long.MAX_VALUE) Long.MAX_VALUE else sinceLastPointMs + dtMs
        val interval = if (resting) idleIntervalMs else movingIntervalMs
        if (atTransition || sinceLastPointMs >= interval) appendPointIfNew(resting, spoof, indoor)
        logEvents(resting, spoof, indoor)
    }

    private fun appendPointIfNew(resting: Boolean, spoof: Pair<Double, Double>?, indoor: Boolean) {
        if (sdFailed.value || simMs / 1000 <= (points.lastOrNull()?.tsUtcMs ?: 0) / 1000) return
        sinceLastPointMs = 0
        val point = makePoint(resting, spoof, indoor)
        points.add(point.copy(breakBefore = point.breakBefore || measurementGapPending, measurementGap = measurementGapPending))
        measurementGapPending = false
    }

    private fun walkingSpeedSampleKmh() = (walkingSpeedTarget.value + rnd.nextGaussian() * 0.3).coerceAtLeast(0.0)

    private fun positionSource(resting: Boolean, spoof: Pair<Double, Double>?, indoor: Boolean) = when {
        lifecycle.value.phase != HikeStateMsg.ACTIVE -> PositionSource.NONE
        !recording -> PositionSource.PAUSE
        resting || pdrActive || indoor || spoof != null -> PositionSource.NONE
        else -> PositionSource.GPS
    }

    private fun makePoint(resting: Boolean, spoof: Pair<Double, Double>?, indoor: Boolean): TrackPoint {
        val env = envNow(resting)
        val gps = gpsNow(resting || !recording || lifecycle.value.phase!=1, spoof, indoor)
        val src = positionSource(resting, spoof, indoor)
        val (pLat, pLon) = if(!recording) Double.NaN to Double.NaN else if (pdrActive) pdrLat to pdrLon else lat to lon
        val pw = powerNow()
        return TrackPoint(
            tsUtcMs = simMs,
            lat = pLat, lon = pLon,
            altGps = gps.altGps,
            sats = gps.satsUsed, hdop = gps.hdop, speedKmh = gps.speedKmh,
            spoof = gps.spoof, spoofMask = gps.spoofMask,
            spoofLat = spoof?.let { it.first + rnd.nextGaussian() * 0.00003 },
            spoofLon = spoof?.let { it.second + rnd.nextGaussian() * 0.00003 },
            tempRaw = env.tempRaw, tempCorr = env.tempCorr, humidity = env.humidity,
            pressureHpa = env.pressureHpa, altBaro = env.altBaro,
            battV = pw.voltage, battMa = pw.currentMa, battPercent = pw.percent,
            steps = steps, headingDeg = norm360(heading),
            src = src, markId = null,gpsPolicy=2,uncertain=gps.uncertain,
        )
    }

    // ---- Модели датчиков ----

    /** Рельеф: холмы 30–110 м. */
    private fun terrain(la: Double, lo: Double) = 70 + 25 * sin(la * 300) + 15 * cos(lo * 450)

    /** Давление на уровне моря падает после 2,5 ч и стабилизируется на 980 гПа. */
    private fun seaLevelPressure(ms: Long = simMs): Double {
        val hoursSinceDrop = ((ms - startMs) / 60_000.0 - 150).coerceAtLeast(0.0) / 60.0
        return (1016.0 - 1.3 * hoursSinceDrop).coerceAtLeast(980.0)
    }

    /** Температура воздуха: днём ~6,5°, после заката экспоненциально падает к −1°. */
    private fun airTemp(): Double {
        val h = (simMs - sunsetMs) / HOUR.toDouble()
        val base = when {
            h < -1.5 -> 6.6
            h < 0 -> 6.6 - 0.6 * (h + 1.5) / 1.5
            else -> 6.0 - 7.0 * (1 - exp(-h / 1.3))
        }
        return base + tempNoise
    }

    private fun envNow(resting: Boolean): EnvState {
        val t = airTemp()
        // Корпус греется от электроники: в движении (GPS включён) сильнее
        val heat = (if (resting) 0.9 else 1.8) + tempNoise * 0.3
        val alt = terrain(lat, lon)
        val p = seaLevelPressure() * (1 - alt / 44330.0).pow(5.255) + pressNoise
        // Барометрическая высота считается от давления калибровки (1016 на старте) — поэтому «плывёт» с погодой
        val altBaro = 44330.0 * (1 - (p / 1016.0).pow(1 / 5.255))
        val hum = (62 + (6.6 - t) * 4.2 + tempNoise * 5).coerceIn(35.0, 98.0)
        return EnvState(
            tempRaw = t + heat, tempCorr = t, humidity = hum,
            pressureHpa = p, altBaro = altBaro,
            // Тренд погоды — по давлению, приведённому к уровню моря, иначе подъёмы и спуски выглядят как «непогода».
            // В прошивке приведение будет по барометрической высоте с калибровкой.
            pressureTrend3h = if (simMs - startMs >= 3 * HOUR)
                seaLevelPressure() - seaLevelPressure(simMs - 3 * HOUR) else Double.NaN,
        )
    }


    private fun gpsNow(resting: Boolean, spoof: Pair<Double, Double>?, indoor: Boolean): GpsState {
        if (resting) {
            return GpsState(GpsFix.OFF, 0, 0, 99.9, 0.0, 0.0, null, emptyList(), false, 0)
        }
        if (indoor) {
            val sats = (1..4).map { Satellite(if (it % 2 == 0) "BDS" else "GPS", 3 + it * 5, 12 + rnd.nextInt(8), false) }
            return GpsState(GpsFix.SEARCHING, 0, sats.size, 99.9, 0.0, 0.0, null, sats, false, 0)
        }
        if (spoof != null) {
            // Подмена: всё «идеально» — много спутников, одинаковый сильный сигнал
            val sats = (1..11).map {
                Satellite(if (it <= 7) "GPS" else "BDS", it * 3, 41 + rnd.nextInt(2), it <= 10)
            }
            val reasons = mutableSetOf(SpoofReason.BLACKLIST,SpoofReason.IMPOSSIBLE_JUMP)
            if (!prevSpoof) reasons += SpoofReason.IMPOSSIBLE_JUMP
            prevSpoof = true
            return GpsState(
                GpsFix.FIX_3D, 10, 11, 0.7, 0.0, 0.0, 12.0, sats, false, SpoofReason.toMask(reasons) or 0x80, gpsPolicy=2,uncertain=true,
            )
        }
        prevSpoof = false
        val inView = 9 + rnd.nextInt(5)
        val sats = (1..inView).map {
            val sys = if (it <= inView / 2 + 1) "GPS" else "BDS"
            val snr = (18 + rnd.nextInt(28))
            Satellite(sys, if (sys == "GPS") it * 2 + 1 else 20 + it, snr, snr > 24)
        }
        val used = sats.count { it.used }
        return GpsState(
            fix = if (used >= 4) GpsFix.FIX_3D else GpsFix.FIX_2D,
            satsUsed = used, satsInView = inView,
            hdop = (0.8 + rnd.nextDouble() * 0.9),
            speedKmh = walkingSpeedSampleKmh(),
            courseDeg = norm360(heading),
            altGps = terrain(lat, lon) + rnd.nextGaussian() * 4,
            satellites = sats, spoof = false, spoofMask = 0,
        )
    }

    private fun powerNow(): PowerState {
        val pct = ((1 - usedMah / BATT_MAH) * 100).coerceIn(0.0, 100.0)
        // Упрощённая кривая разряда Li-ion
        val v = 3.30 + 0.9 * (pct / 100.0).pow(0.7) - lastCurrent * 0.0008
        return PowerState(
            voltage = v, currentMa = lastCurrent, percent = pct.toInt(), charging = false,
            usedMah = usedMah, hoursLeft = (BATT_MAH - usedMah).coerceAtLeast(0.0) / dischargeAverageMa,
        )
    }

    // ---- Публикация в UI ----

    private fun publish() {
        val paused = lifecycle.value.phase == HikeStateMsg.ACTIVE && !recording
        val resting = isResting()
        val spoof = spoofTarget()
        val indoor = isIndoor()
        val gps = gpsNow(resting || !recording || lifecycle.value.phase!=1, spoof, indoor)
        val last = points.lastOrNull()
        val env = if (paused) current?.env ?: EnvState(
            tempRaw = last?.tempRaw ?: Double.NaN, tempCorr = last?.tempCorr ?: Double.NaN,
            humidity = last?.humidity ?: Double.NaN, pressureHpa = last?.pressureHpa ?: Double.NaN,
            altBaro = last?.altBaro ?: Double.NaN, pressureTrend3h = Double.NaN,
        ) else envNow(resting)
        val src = positionSource(resting, spoof, indoor)
        val pos = when {
            src == PositionSource.GPS -> lat to lon
            pdrActive -> pdrLat to pdrLon
            else -> points.lastOrNull { !it.spoof }?.let { it.lat to it.lon } ?: (lat to lon)
        }
        current = DeviceStatus(
            timeUtcMs = simMs,
            mode = if (paused) current?.mode ?: PowerMode.CAMP else if (resting) PowerMode.CAMP else PowerMode.MOVING,
            recording = recording && lifecycle.value.phase==1,
            gps = gps, env = env, power = if (paused) current?.power ?: powerNow() else powerNow(),
            steps = steps, headingDeg = norm360(heading),
            distanceKm = distanceM / 1000.0,
            positionSource = src,
            lat = pos.first.takeUnless { paused }, lon = pos.second.takeUnless { paused },
        )
    }

    // ---- Выдача данных в формате протокола (как прошивка) ----

    val hikeStartUtcSec: Long get() = lifecycle.value.hike
    val pointCount: Int get() = points.size
    val markCount: Int get() = markList.size

    fun statusMsg(seq: Int): StatusMsg {
        val st = current ?: run { publish(); current!! }
        val g = st.gps
        var flags = if(sdFailed.value) 0 else Proto.F_SD_OK
        if (st.recording) flags = flags or Proto.F_RECORDING
        if (g.fix != GpsFix.OFF) flags = flags or Proto.F_GPS_ON
        if (g.spoof) flags = flags or Proto.F_SPOOF
        if (timeSynced) flags = flags or Proto.F_TIME_SYNCED
        if (st.power.percent < 20) flags = flags or Proto.F_LOW_BATT
        return StatusMsg(
            timeUtc = st.timeUtcMs / 1000, mode = st.mode.ordinal, flags = flags, fix = g.fix.ordinal,
            satsUsed = g.satsUsed, satsView = g.satsInView,
            hdop = if (g.fix == GpsFix.FIX_2D || g.fix == GpsFix.FIX_3D) g.hdop else null,
            lat = st.lat?.takeIf {it.isFinite()}, lon = st.lon?.takeIf {it.isFinite()}, src = srcCode(st.positionSource) or 0x80 or (if(g.uncertain)0x40 else 0), spoofMask = g.spoofMask,
            altGps = g.altGps, speedKmh = if (st.mode == PowerMode.MOVING) g.speedKmh.coerceAtLeast(0.0) else 0.0,
            courseDeg = g.courseDeg,
            tempRaw = st.env.tempRaw, tempCorr = st.env.tempCorr, humidity = st.env.humidity,
            pressureHpa = st.env.pressureHpa, altBaro = st.env.altBaro, trend3h = st.env.pressureTrend3h.takeIf { it.isFinite() },
            battMv = (st.power.voltage * 1000).toInt(), battMa = st.power.currentMa,
            battPct = st.power.percent, usedMah = st.power.usedMah.toInt(),
            steps = st.steps.toLong(), headingDeg = st.headingDeg, distanceM = (st.distanceKm * 1000).toLong(),
            hoursLeft = st.power.hoursLeft, seq = seq and 0xFFFF,
        )
    }

    /** Сводка для маячка — как в прошивке (makeBeacon). */
    fun beaconMsg(): BeaconMsg {
        val st = current ?: run { publish(); current!! }
        var flags = if(sdFailed.value) 0 else Proto.B_SD_OK
        if (st.recording) flags = flags or Proto.B_RECORDING
        if (st.gps.fix == GpsFix.FIX_3D || st.gps.fix == GpsFix.FIX_2D) flags = flags or Proto.B_FIX
        if (st.gps.spoof) flags = flags or Proto.B_SPOOF
        if (timeSynced) flags = flags or Proto.B_TIME_OK
        return BeaconMsg(
            mode = st.mode.ordinal, flags = flags,
            alerts = if (st.gps.spoof) Proto.AL_SPOOF else 0,
            tempCorr = st.env.tempCorr, battPct = st.power.percent, satsUsed = st.gps.satsUsed,
            pressureHpa = st.env.pressureHpa, lastRecordUtc = (points.lastOrNull()?.tsUtcMs ?: 0) / 1000,
            hikeId = (hikeStartUtcSec and 0xFFFF).toInt(), counter = (beaconCounter++) and 0xFF,
        )
    }
    private var beaconCounter = 0

    fun satsMsg(): SatsMsg = SatsMsg(
        (current?.gps?.satellites ?: emptyList()).map {
            SatMsg(
                system = when (it.system) { "GPS" -> 0; "BDS" -> 1; "GLO" -> 2; else -> 3 },
                prn = it.prn, snr = it.snr, used = it.used,
            )
        }
    )

    private var pdr = Cmd.PdrSettings(75, 0, false)

    fun infoMsg(withOptions: Boolean = false): InfoMsg {
        val st = current ?: run { publish(); current!! }
        val g = st.gps
        val gpsCheck = when {
            g.fix == GpsFix.OFF -> CheckMsg(7, 0, 7, 0)
            g.spoof -> CheckMsg(7, 1, 5, 0)
            g.fix == GpsFix.SEARCHING -> CheckMsg(7, 1, 6, 0)
            else -> CheckMsg(7, 0, 0, 0)
        }
        return InfoMsg(
            fwMajor = 0, fwMinor = 1, fwPatch = 40, chip = 1,
            uptimeSec = (simMs - startMs) / 1000,
            sdTotalMb = 7580, sdFreeMb = archive.freeMb(this), gnssMask = 0b11 or Proto.INFO_DEVICE_OPTIONS,
            tempOffset100 = if (withOptions) 0 else null,
            strideCm = if (withOptions) pdr.strideCm else null,
            options = if (withOptions) DeviceOptions(
                (movingIntervalMs / 1000).toInt(), (idleIntervalMs / 1000).toInt(),
                pdr.headingOffset10, pdr.inverted, debug,
            ) else null,
            hikeStartUtc = lifecycle.value.hike.takeIf{it>0},
            checks = listOf(
                CheckMsg(1, 0, 0, 0x3F),
                CheckMsg(2, 0, 0, 0x40),
                CheckMsg(3, 0, 0, 0x69),
                CheckMsg(4, 1, 3, 0x0D),
                CheckMsg(5, 0, 0, 0x76),
                CheckMsg(6, if(sdFailed.value)2 else 0, if(sdFailed.value)9 else 0, 0),
                gpsCheck,
                CheckMsg(8, if (st.power.percent < 20) 1 else 0, if (st.power.percent < 20) 8 else 0, 0),
                // Часы DS3231: до первой сверки с телефоном время считается непроверенным
                if (timeSynced) CheckMsg(9, 0, 0, 0x68) else CheckMsg(9, 1, 11, 0x68),
            ),
        )
    }

    fun pointMsg(i: Int): PointMsg {
        val p = points[i]
        return PointMsg(
            timeUtc = p.tsUtcMs / 1000, lat = p.lat.takeIf {it.isFinite()}, lon = p.lon.takeIf {it.isFinite()}, src = srcCode(p.src),gpsPolicy=p.gpsPolicy,uncertain=p.uncertain,breakBefore=p.breakBefore,
            measurementGap = p.measurementGap,
            spoof = p.spoof, spoofMask = p.spoofMask, spoofLat = p.spoofLat, spoofLon = p.spoofLon,
            tempRaw = p.tempRaw, tempCorr = p.tempCorr, humidity = p.humidity, pressureHpa = p.pressureHpa,
            altBaro = p.altBaro, altGps = p.altGps, battMv = (p.battV * 1000).roundToInt(), battPct = p.battPercent,
            sats = p.sats, hdop = if (p.sats > 0) p.hdop else null, steps = p.steps.toLong(),
            headingDeg = p.headingDeg, speedKmh = p.speedKmh.coerceAtLeast(0.0),
        )
    }

    fun markMsg(i: Int): MarkMsg {
        val m = markList[i]
        return MarkMsg(m.id, m.tsUtcMs / 1000, m.type.ordinal, m.lat, m.lon, m.text)
    }

    /** Записанный поход целиком — для прошлых демо-походов в базе */
    fun recorded(): Pair<List<PointMsg>, List<MarkMsg>> =
        List(points.size) { pointMsg(it) } to List(markList.size) { markMsg(it) }

    /** Индекс первой точки не раньше времени since (Unix-с). */
    fun firstPointSince(sinceSec: Long): Int {
        val ms = sinceSec * 1000
        var lo = 0; var hi = points.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (points[mid].tsUtcMs < ms) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun firstMarkSince(sinceSec: Long): Int = markList.indexOfFirst { it.tsUtcMs >= sinceSec * 1000 }.let { if (it < 0) markList.size else it }

    private fun srcCode(s: PositionSource) = when (s) {
        PositionSource.START -> 4
        PositionSource.PAUSE -> 3
        PositionSource.NONE -> 0
        PositionSource.GPS -> 1
        PositionSource.PDR -> 2
    }

    // ---- Команды (как обработчик в прошивке). Возвращает код ACK ----

    fun handle(cmd: Cmd): Int {
        logLine(3, 9, "команда ${cmd::class.simpleName}")
        when (cmd) {
            is Cmd.HikeAction -> return hikeAction(cmd)
            is Cmd.Target -> {
                val state = lifecycle.value
                val phaseAllowed = when (cmd) {
                    is Cmd.ActiveTarget -> state.phase == HikeStateMsg.ACTIVE && state.hike > 0
                    is Cmd.HikeTarget -> state.phase == HikeStateMsg.IDLE || state.phase == HikeStateMsg.ENDED
                }
                if (!powered.value || state.hike != cmd.hike || state.revision != cmd.revision || !phaseAllowed)
                    return Proto.ACK_BUSY
                val previous = preparedTarget
                // Keep the existing checkpoint layout readable by older versions.
                preparedTarget = cmd.position?.let { Cmd.HikeTarget(cmd.hike, cmd.revision, it) }
                if (!checkpoint()) {
                    preparedTarget = previous
                    return Proto.ACK_BUSY
                }
            }
            is Cmd.HikeEnd -> return if(archivedEnd(cmd.hike)!=null || (lifecycle.value.hike==cmd.hike&&lifecycle.value.phase==3))Proto.ACK_OK else Proto.ACK_BUSY
            is Cmd.NewHike -> return Proto.ACK_UNSUPPORTED
            is Cmd.DeleteHike -> return if (archive.legacyDelete(cmd.hike, simMs / 1000, this)) Proto.ACK_OK else Proto.ACK_BUSY
            is Cmd.SetTime -> {
                if (!timeSynced) logLine(2, 6, "время с телефона, часы проверены")
                timeSynced = true // время в демо ускорено — телефонное не применяем
            }
            is Cmd.PhonePos, is Cmd.PhoneEvidence -> {}
            is Cmd.Record -> {
                if (lifecycle.value.phase!=HikeStateMsg.ACTIVE) return Proto.ACK_BUSY
                if (recording != cmd.on) {
                    if (!cmd.on && sdFailed.value) return Proto.ACK_BUSY
                    val previousGap = measurementGapPending
                    recording = cmd.on
                    if (recording) measurementGapPending = true
                    if (!checkpoint()) {
                        recording = !cmd.on
                        measurementGapPending = previousGap
                        return Proto.ACK_BUSY
                    }
                    if (recording) {
                        sinceLastPointMs = Long.MAX_VALUE
                        pdrActive = false
                    }
                }
            }
            is Cmd.Mark -> {
                val type = MarkType.entries.getOrNull(cmd.type) ?: return Proto.ACK_BAD_ARGS
                if (Codec.markTextBytes(cmd.text) !in 0..Proto.MAX_TEXT || cmd.text.any { it.isISOControl() })
                    return Proto.ACK_BAD_ARGS
                if (!addMarkInternal(type, cmd.text, persist = true)) return Proto.ACK_BUSY
            }
            Cmd.Clap -> if (!addMarkInternal(MarkType.SYNC, "", persist = true)) return Proto.ACK_BUSY
            Cmd.Find -> {} // пищать нечему
            Cmd.AchievementChime -> {}
            is Cmd.SetIntervals -> {
                if (cmd.movingSec !in 1..3600 || cmd.idleSec !in 1..3600) return Proto.ACK_BAD_ARGS
                movingIntervalMs = cmd.movingSec * 1000L
                idleIntervalMs = cmd.idleSec * 1000L
            }
            is Cmd.CalibAlt -> {}
            is Cmd.CalibCompass -> {}
            is Cmd.SetStride -> pdr = pdr.copy(strideCm = cmd.cm)
            is Cmd.PdrSettings -> {
                if (cmd.strideCm !in 30..150 || cmd.headingOffset10 !in -1800..1800) return Proto.ACK_BAD_ARGS
                pdr = cmd
            }
            is Cmd.TemperatureOffset, is Cmd.SetStart -> return Proto.ACK_UNSUPPORTED
            is Cmd.Blacklist -> blacklist = cmd.points
            Cmd.GetInfo, Cmd.ReadOptions, is Cmd.SyncTrack, is Cmd.SyncMarks, is Cmd.SyncLog -> {} // ответы шлёт транспорт
            is Cmd.SetDebug -> debug = cmd.on
            is Cmd.Session, Cmd.Bye -> {} // режим сеанса ведёт транспорт
            is Cmd.SetGpsMode, is Cmd.SetRadio, is Cmd.AckAlert -> {}
        }
        publish()
        return Proto.ACK_OK
    }

    private fun addMarkInternal(type: MarkType, text: String, persist: Boolean = false): Boolean {
        if (!powered.value || lifecycle.value.phase != HikeStateMsg.ACTIVE || !recording ||
            sdFailed.value || markSeq >= 0xffff
        ) return false
        // Never substitute the most recent track point for a live GPS fix. In particular a
        // rest stop, spoofing episode or dead reckoning produces a time-only mark.
        val located = positionSource(isResting(), spoofTarget(), isIndoor()) == PositionSource.GPS &&
            lat in -90.0..90.0 && lon in -180.0..180.0
        markList.add(Mark(++markSeq, simMs, type, text, lat.takeIf { located }, lon.takeIf { located }))
        if (persist && !checkpoint()) {
            markList.removeAt(markList.lastIndex)
            markSeq--
            return false
        }
        logLine(2, 8, "метка #$markSeq ${type.title}")
        return true
    }

    // ---- Журнал ----

    private fun logLine(level: Int, module: Int, text: String) {
        if (level == 3 && !debug) return
        if (logs.size >= 5_000) logs.removeFirst()
        logs.add(LogMsg(++logSeq, simMs / 1000, (simMs - startMs) / 1000, level, timeSynced, module, text))
    }

    /** Как в прошивке, в подробном режиме на стоянке пишем снимок реже. */
    private fun logEvents(resting: Boolean, spoof: Pair<Double, Double>?, indoor: Boolean) {
        if (resting != logResting) {
            logLine(2, 1, if (resting) "режим в пути -> стоянка" else "режим стоянка -> в пути")
            logLine(2, 2, if (resting) "GPS выкл (стоянка)" else "GPS вкл")
            logResting = resting
        }
        val sp = spoof != null
        if (sp != logSpoof) {
            if (sp) logLine(1, 3, "координаты не подтверждены: скачок/ожидание опоры %.4f,%.4f".format(java.util.Locale.US, spoof!!.first, spoof.second))
            else logLine(2, 3, "непроверенный эпизод эмулятора завершён")
            logSpoof = sp
        }
        if (indoor != logIndoor) {
            logLine(if (indoor) 1 else 2, 2, if (indoor) "фикс потерян, спутн 3 — в здании?" else "фикс за 35 с: 9 спутн, HDOP 0.9")
            logIndoor = indoor
        }
        val every = when {
            !debug -> 600_000L
            resting -> 300_000L
            else -> 60_000L
        }
        if (simMs - lastBeatMs >= every) {
            lastBeatMs = simMs
            // Firmware heartbeats are INFO even with debug off. During a history
            // replay current still refers to the previous hike. Do not sample GPS
            // again here: consuming its random stream would change the track.
            val mode = if (resting) PowerMode.CAMP else PowerMode.MOVING
            val sats = points.lastOrNull()?.takeIf { it.tsUtcMs == simMs }?.sats
            val env = envNow(resting)
            val power = powerNow()
            logLine(2, 0, "ST mode=${mode.ordinal} rec=1 gps=${if (resting) 0 else 1}" +
                (sats?.let { " sats=$it" } ?: "") + " bt=0")
            logLine(2, 4, "ENV T=%.1f P=%.1f H=%.0f U=%.2f I=%.0f %d%%".format(
                java.util.Locale.US, env.tempCorr, env.pressureHpa, env.humidity,
                power.voltage, power.currentMa, power.percent,
            ))
        }
    }

    val logCount: Int get() = logs.size
    fun logMsg(i: Int): LogMsg = logs[i]

    /** Индекс первой строки с номером больше since; since = 0 — последние 500 */
    fun firstLogAfter(since: Long): Int {
        if (since == 0L) return maxOf(0, logs.size - 500)
        val index = logs.binarySearchBy(since) { it.seq }
        return if (index >= 0) index + 1 else index.inv()
    }

    /** Emitting a page may suspend. A rotation must not move unread rows underneath it. */
    internal fun logPage(since: Long, limit: Int?): List<LogMsg> {
        val from = firstLogAfter(since)
        val size = minOf(logs.size - from, limit ?: logs.size)
        return List(size) { logs[from + it] }
    }

    // ---- Утилиты ----

    private fun Random.nextGaussian(): Double {
        // Бокс — Мюллер
        val u1 = nextDouble().coerceAtLeast(1e-12)
        val u2 = nextDouble()
        return sqrt(-2 * kotlin.math.ln(u1)) * cos(2 * PI * u2)
    }

    private fun angleDiff(a: Double, b: Double): Double {
        var d = (a - b) % 360.0
        if (d > 180) d -= 360.0
        if (d < -180) d += 360.0
        return d
    }

    private fun norm360(a: Double): Double = ((a % 360.0) + 360.0) % 360.0

    companion object {
        const val START_LAT = 60.1580
        const val START_LON = 30.5150
        private const val HOUR = 3_600_000L
        const val DEFAULT_WALKING_KMH = 4.3
        const val MIN_WALKING_KMH = 1.0
        const val MAX_WALKING_KMH = 8.0
        private const val TICK_MS = 200L
        private const val FIRST_WALK_MS = 45 * 60_000L
        private const val REST_MS = 15 * 60_000L
        private const val CYCLE_MS = REST_MS + 50 * 60_000L
        private const val M_PER_DEG = 111_320.0
        private const val STEP_M = 0.75
        private const val BATT_MAH = 3000.0 // 18650 на тестах
        private const val NOMINAL_DISCHARGE_MA = 28.0
    }
}
