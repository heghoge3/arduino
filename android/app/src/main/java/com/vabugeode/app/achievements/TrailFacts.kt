package com.vabugeode.app.achievements

import com.vabugeode.app.astro.SunCalc
import com.vabugeode.app.data.distanceM
import com.vabugeode.app.data.stepsBeforeSignalLoss
import com.vabugeode.app.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.*

/** Только наблюдённые интервалы: разрыв, пауза и сброс счётчика не превращаются в движение. */
data class DayFacts(val steps: Double = 0.0, val km: Double = 0.0, val seconds: Double = 0.0,
    val low: Double = Double.POSITIVE_INFINITY, val high: Double = Double.NEGATIVE_INFINITY) {
    operator fun plus(b: DayFacts) = DayFacts(steps+b.steps,km+b.km,seconds+b.seconds,min(low,b.low),max(high,b.high))
}
data class TrailFacts(val values: Map<String,Double> = emptyMap(), val days: Map<LocalDate,DayFacts> = emptyMap(),
    val sets: Map<String,Set<String>> = emptyMap())

// Короткий измеренный интервал может пересекать полночь, границу
// местного часа или перевод часов. Длительности всегда считаем по UTC.
private inline fun eachLocalHour(
    fromMs: Long, toMs: Long, end: ZonedDateTime, visit: (ZonedDateTime, Long) -> Unit,
) {
    var cursor = fromMs
    while (cursor < toMs) {
        val local = Instant.ofEpochMilli(cursor).atZone(end.zone)
        val msInHour = local.toLocalTime().toNanoOfDay() / 1_000_000L % 3_600_000L
        var next = minOf(toMs, cursor + 3_600_000L - msInHour)
        if (local.offset != end.offset) {
            val transition = end.zone.rules.nextTransition(local.toInstant())
            if (transition != null) next = minOf(next, transition.instant.toEpochMilli())
        }
        visit(local, next - cursor)
        cursor = next
    }
}

object TrailAnalyzer {
    private val additive = setOf("km","steps","movingHours","recordedHours","nightKm","nightHours","hikes",
        "marks","found","sync","offlineKm","recoveries") + (0..7).map { "dir$it" } + ExpeditionAnalyzer.additiveKeys
    fun aggregate(parts: Collection<TrailFacts>): Map<String,Double> {
        val out=mutableMapOf<String,Double>(); val days=mutableMapOf<LocalDate,DayFacts>(); val sets=mutableMapOf<String,MutableSet<String>>()
        parts.forEach { f ->
            f.values.forEach { (k,v) -> if(v.isFinite()&&v>=0) out[k]=if(k in additive) (out[k]?:0.0)+v else max(out[k]?:0.0,v) }
            f.days.forEach { (d,v) -> days[d]=(days[d]?:DayFacts())+v }
            f.sets.forEach { (k,v) -> sets.getOrPut(k){mutableSetOf()}.addAll(v) }
        }
        out["daySteps"]=days.values.maxOfOrNull {it.steps}?:0.0
        out["dayKm"]=days.values.maxOfOrNull {it.km}?:0.0
        out["dayTempSpan"]=days.values.filter {it.seconds>=3600 && it.low.isFinite()&&it.high.isFinite()}.maxOfOrNull {it.high-it.low}?:0.0
        val active=days.filterValues { it.activeDay }.keys.sorted()
        out["activeDays"]=active.size.toDouble()
        out["months"]=active.map {it.monthValue}.toSet().size.toDouble()
        out["seasons"]=active.map {(it.monthValue%12)/3}.toSet().size.toDouble()
        var streak=0; var best=0; var last: LocalDate?=null
        active.forEach { d -> streak=if(last?.plusDays(1)==d) streak+1 else 1;best=max(best,streak);last=d }
        out["streak"]=best.toDouble()
        listOf("cells","markTypes","sunrises","sunsets").forEach {out[it]=(sets[it]?.size?:0).toDouble()}
        out["bothSun"]=(sets["sunrises"].orEmpty() intersect sets["sunsets"].orEmpty()).size.toDouble()
        out["directions"]=(0..7).count {(out["dir$it"]?:0.0)>=.1}.toDouble()
        ExpeditionAnalyzer.aggregate(out,days,sets)
        return out
    }
    fun gps(p: TrackPoint) = p.src==PositionSource.GPS && !p.spoof && !p.uncertain && p.sats>=4 && p.hdop in .1..5.0 &&
        p.lat.isFinite()&&p.lon.isFinite()&&p.lat in -90.0..90.0&&p.lon in -180.0..180.0

    /**
     * GPS can confirm a whole span at once. Check its still-uncredited seconds
     * before running the local-time, temperature and day counters for each pair.
     * Only entered from an accepted fix, so the prior fix for each consecutive
     * candidate is exactly the preceding one. No speculative samples after a gap.
     */
    private class MotionProof(private val track: List<TrackPoint>) {
        private var checkedThrough = -1
        private var confirmed = false

        fun ahead(index: Int, anchor: TrackPoint): Boolean {
            if (index <= checkedThrough) return confirmed
            checkedThrough = index
            confirmed = false
            for (j in index + 1 until track.size) {
                val a = track[j - 1]
                val p = track[j]
                val dt = (p.tsUtcMs - a.tsUtcMs) / 1000.0
                if (p.tsUtcMs - anchor.tsUtcMs > 180_000L || dt !in 1.0..180.0 ||
                    p.breakBefore || p.measurementGap || p.steps < a.steps ||
                    !gps(p) || !(p.speedKmh >= 1.5) || distanceM(a.lat, a.lon, p.lat, p.lon) > dt * 15 + 10
                ) break
                checkedThrough = j
                val span = distanceM(anchor.lat, anchor.lon, p.lat, p.lon)
                if (span > max(5.0, maxOf(anchor.hdop, a.hdop, p.hdop) * 3)) {
                    confirmed = span * 3600 >= (p.tsUtcMs - anchor.tsUtcMs) * 1.5
                    break
                }
            }
            return confirmed
        }
    }


    fun analyze(input: List<TrackPoint>, marks: List<Mark>, hikeMs: Long, zone: ZoneId, stride: Double=.75,
                nowMs: Long=System.currentTimeMillis()): TrailFacts {
        val track=input.filter {it.tsUtcMs>=hikeMs && it.tsUtcMs<=nowMs+300_000 && it.tsUtcMs>=1_577_836_800_000}
            .distinctBy {it.tsUtcMs}.sortedBy {it.tsUtcMs}
        if(track.isEmpty()) return TrailFacts()
        val v=mutableMapOf<String,Double>(); val days=mutableMapOf<LocalDate,DayFacts>();val sets=mutableMapOf<String,MutableSet<String>>()
        fun add(k:String,n:Double){v[k]=(v[k]?:0.0)+n}
        fun peak(k:String,n:Double){v[k]=max(v[k]?:0.0,n)}
        fun flag(k:String){v[k]=1.0}
        fun collect(k:String,s:String){sets.getOrPut(k){mutableSetOf()}.add(s)}
        val runs=mutableMapOf<String,Double>()
        fun run(k:String,condition:Boolean,seconds:Double){val n=if(condition) (runs[k]?:0.0)+seconds/60 else 0.0;runs[k]=n;peak(k,n)}
        fun temp(p:TrackPoint)=p.tempCorr.isFinite()&&p.tempRaw.isFinite()&&p.tempCorr in -50.0..65.0&&p.tempRaw in -50.0..85.0
        fun pressure(p:TrackPoint)=p.pressureHpa.isFinite()&&p.pressureHpa in 300.0..1100.0
        val sunCache=mutableMapOf<String,SunCalc.SunTimes>()
        val acceptedGps=mutableSetOf<Long>()
        var recordingRun=0.0; var gpsRun=0.0; var lost=0.0;var lostSteps=0.0;var firstGps:TrackPoint?=null
        var geographicAnchor:TrackPoint?=null
        val motionProof = MotionProof(track)
        var distanceAnchor: TrackPoint? = null
        var pressureStart:TrackPoint?=null;var stableStart:TrackPoint?=null;var stableLow=0.0;var stableHigh=0.0
        val stepM=stride.takeIf {it.isFinite()&&it in .3..1.5}?:.75
        val first=track.first();val firstAge=(first.tsUtcMs-hikeMs)/1000.0
        if(!first.measurementGap && firstAge in 1.0..180.0 && first.steps in 0..(firstAge*6).toInt() && first.src!=PositionSource.PAUSE) {
            add("steps",first.steps.toDouble())
            // Первая запись подтверждает шаги, но не движение на всём интервале.
            if (first.steps > 0) eachLocalHour(hikeMs, first.tsUtcMs, Instant.ofEpochMilli(first.tsUtcMs).atZone(zone)) { local, ms ->
                val day = local.toLocalDate()
                val steps = first.steps * (ms.toDouble() / (first.tsUtcMs - hikeMs))
                days[day] = (days[day] ?: DayFacts()) + DayFacts(steps = steps)
            }
        }
        track.forEachIndexed { i,p ->
            val localEnd=Instant.ofEpochMilli(p.tsUtcMs).atZone(zone)
            val date=localEnd.toLocalDate()
            if(p.src==PositionSource.PAUSE)geographicAnchor=null
            val ref=geographicAnchor
            val age=ref?.let{(p.tsUtcMs-it.tsUtcMs)/1000.0}
            val good=gps(p) && (ref==null || age==null || age>180 ||
                distanceM(ref.lat,ref.lon,p.lat,p.lon)<=age*15+10)
            var fromFirst = Double.POSITIVE_INFINITY
            if(good){
                acceptedGps+=p.tsUtcMs
                geographicAnchor=p
                if(firstGps==null) firstGps=p
                val a=firstGps!!
                fromFirst = distanceM(a.lat, a.lon, p.lat, p.lon)
                peak("excursionKm",fromFirst/1000)
                // Сетка ограничивает рост памяти; эллипсоидные клетки одинаковы по площади лишь приближённо.
                val row=floor((p.lat+90)*111.195/5).toInt()
                val bandLat=(row+.5)*5/111.195-90
                val col=floor((p.lon+180)*111.195*max(.01,cos(Math.toRadians(bandLat)))/5).toInt()
                collect("cells","$row:$col")
            }
            if(temp(p)){
                val d=days[date]?:DayFacts();days[date]=d.copy(low=min(d.low,p.tempCorr),high=max(d.high,p.tempCorr))
            }
            val a=track.getOrNull(i-1)?:return@forEachIndexed
            val dt=(p.tsUtcMs-a.tsUtcMs)/1000.0
            val paused=p.measurementGap||a.src==PositionSource.PAUSE||p.src==PositionSource.PAUSE
            val continuous=dt in 1.0..180.0 && !paused && p.steps>=a.steps
            val ds=(p.steps.toLong()-a.steps.toLong()).takeIf {!paused && dt>0 && it>=0 && it<=dt*6}?.toDouble()?:0.0
            if(!continuous){
                distanceAnchor = null
                runs.clear();recordingRun=0.0;gpsRun=0.0;lost=0.0;lostSteps=0.0;pressureStart=null;stableStart=null
                v.keys.filter {it.startsWith("run:")}.toList().forEach {v.remove(it)}
                return@forEachIndexed
            }
            add("steps",ds)
            // Пара может начаться только с принятой точки. Одних спутников
            // и HDOP недостаточно, если предыдущая позиция была скачком.
            val pair=good && a.tsUtcMs in acceptedGps && !p.breakBefore
            val d=if(pair) distanceM(a.lat,a.lon,p.lat,p.lon) else 0.0
            val validPair=pair && d<=dt*15+10
            // При частых записях каждый шаг короче погрешности GPS. Считаем
            // от последней опоры, проверяя при этом каждую соседнюю пару.
            val gpsMotion = validPair && (ds > 0 || a.speedKmh >= 1.5 || p.speedKmh >= 1.5)
            val origin = distanceAnchor ?: a
            val span = if (gpsMotion && origin !== a) distanceM(origin.lat, origin.lon, p.lat, p.lon) else d
            val noise = max(5.0, maxOf(origin.hdop, a.hdop, p.hdop) * 3)
            val gpsMeters = if (gpsMotion && span > noise) span else 0.0
            distanceAnchor = if (gpsMotion && gpsMeters == 0.0) origin else null
            // Count an interrupted short burst as steps only. It must not extend
            // confirmed GPS kilometres, directional records or a clean GPS run.
            val tail = if (distanceAnchor != null)
                stepsBeforeSignalLoss(origin, p, track.getOrNull(i + 1), stepM) else 0.0
            val km=if(validPair)(gpsMeters + tail)/1000 else ds*stepM/1000
            val moving = ds > 0 || validPair && p.speedKmh >= 1.5 &&
                (gpsMeters > 0 || a.speedKmh >= 1.5 && motionProof.ahead(i, origin))
            add("km",km);add("recordedHours",dt/3600)
            if(moving)add("movingHours",dt/3600)
            recordingRun+=dt;peak("recordingRunHours",recordingRun/3600)
            if(!pair)add("offlineKm",ds*stepM/1000)
            // GPS подтверждает путь от опоры сразу за несколько замеров.
            // Часы и шаги уже разобраны по парам, делим заново только расстояние.
            val splitDistance = (gpsMeters > 0.0 || tail > 0.0) && origin !== a &&
                Instant.ofEpochMilli(origin.tsUtcMs).atZone(zone).let { it.hour != localEnd.hour || it.toLocalDate() != date }
            eachLocalHour(a.tsUtcMs, p.tsUtcMs, localEnd) { local, ms ->
                val day = local.toLocalDate()
                val portion = ms.toDouble() / (p.tsUtcMs - a.tsUtcMs)
                val partKm = if (splitDistance) 0.0 else km * portion
                days[day] = (days[day] ?: DayFacts()) + DayFacts(ds * portion, partKm, ms / 1000.0)
                if (local.hour < 4) {
                    add("nightKm", partKm)
                    if (moving) add("nightHours", ms / 3_600_000.0)
                }
                updateCalendarFacts(v, local, ms, partKm, moving)
            }
            if (splitDistance) {
                eachLocalHour(origin.tsUtcMs, p.tsUtcMs, localEnd) { local, ms ->
                    val day = local.toLocalDate()
                    val partKm = km * (ms.toDouble() / (p.tsUtcMs - origin.tsUtcMs))
                    days[day] = (days[day] ?: DayFacts()) + DayFacts(km = partKm)
                    if (local.hour < 4) add("nightKm", partKm)
                    updateCalendarFacts(v, local, ms, partKm, moving = false)
                }
            }
            if(moving && good){
                val sunKey="$date:${(p.lat*10).roundToInt()}:${(p.lon*10).roundToInt()}"
                val sun=sunCache.getOrPut(sunKey){SunCalc.timesAtLocalNoon(date,p.lat,p.lon,zone)}
                if(sun.sunriseUtcMs?.let{abs(p.tsUtcMs-it)<=300_000}==true)collect("sunrises",date.toString())
                if(sun.sunsetUtcMs?.let{abs(p.tsUtcMs-it)<=300_000}==true)collect("sunsets",date.toString())
            }
            // Для возвращения нужен выход за пределы стартового круга.
            // Проверяем после прибавления последнего отрезка пути.
            if (fromFirst <= 100 && (v["excursionKm"] ?: 0.0) > .1 && (v["km"] ?: 0.0) >= 2.0) flag("loop")
            if(validPair){
                gpsRun+=gpsMeters/1000;peak("gpsRunKm",gpsRun)
                if(lost>=300 && lostSteps>=50)add("recoveries",1.0)
                lost=0.0;lostSteps=0.0
                if((a.lat<60 && p.lat>=60)||(a.lat>60&&p.lat<=60))flag("cross60")
                val wraps=abs(p.lon-a.lon)>180
                if(!wraps && ((a.lon<30 && p.lon>=30)||(a.lon>30&&p.lon<=30)))flag("cross30")
                if(gpsMeters>0){
                    val dy=p.lat-origin.lat
                    val deltaLon=(p.lon-origin.lon+540)%360-180
                    val dx=deltaLon*cos(Math.toRadians(p.lat))
                    val bearing=(Math.toDegrees(atan2(dx,dy))+360)%360
                    add("dir${((bearing+22.5)/45).toInt()%8}",gpsMeters/1000)
                }
            }else{gpsRun=0.0;lost+=dt;lostSteps+=ds}
            val envOk=temp(a)&&temp(p)
            run("coolMinutes",envOk&&moving&&a.tempCorr<=5&&p.tempCorr<=5,dt)
            run("frostMinutes",envOk&&moving&&a.tempCorr<=0&&p.tempCorr<=0,dt)
            run("warmMinutes",envOk&&moving&&a.tempCorr>=25&&p.tempCorr>=25,dt)
            run("dryMinutes",a.humidity in 0.0..35.0&&p.humidity in 0.0..35.0&&a.humidity<35&&p.humidity<35,dt)
            run("humidMinutes",a.humidity in 90.0..100.0&&p.humidity in 90.0..100.0,dt)
            run("lowPressureMinutes",pressure(a)&&pressure(p)&&a.pressureHpa<995&&p.pressureHpa<995,dt)
            run("highPressureMinutes",pressure(a)&&pressure(p)&&a.pressureHpa>=1025&&p.pressureHpa>=1025,dt)
            val altOk=validPair&&p.sats>=6&&a.sats>=6&&p.hdop<=2.5&&a.hdop<=2.5
            run("alt200Minutes",altOk&&(a.altGps?:-999.0)>=200&&(p.altGps?:-999.0)>=200,dt)
            run("alt500Minutes",altOk&&(a.altGps?:-999.0)>=500&&(p.altGps?:-999.0)>=500,dt)
            if(pressure(a)&&pressure(p)){
                if(pressureStart==null)pressureStart=a
                val start=pressureStart!!;val span=p.tsUtcMs-start.tsUtcMs
                if(span in 3_600_000..10_800_000){peak("pressureFall",start.pressureHpa-p.pressureHpa);peak("pressureRise",p.pressureHpa-start.pressureHpa)}
                if(span>=10_800_000)pressureStart=p
            }else pressureStart=null
            updateHiddenFacts(v,p,a,dt,moving,lost,envOk,date,localEnd.hour,good,validPair)
            if(envOk){
                if(stableStart==null){stableStart=a;stableLow=a.tempCorr;stableHigh=a.tempCorr}
                stableLow=min(stableLow,p.tempCorr);stableHigh=max(stableHigh,p.tempCorr)
                if(stableHigh-stableLow>.6){stableStart=p;stableLow=p.tempCorr;stableHigh=p.tempCorr}
                peak("xStableHours",(p.tsUtcMs-stableStart!!.tsUtcMs)/3_600_000.0)
            }else stableStart=null
        }
        val filteredMarks=marks.filter {it.tsUtcMs>=hikeMs&&it.tsUtcMs<=nowMs+300_000}.distinctBy {it.id}
        v["marks"]=filteredMarks.size.toDouble();v["hikeMarks"]=v["marks"]!!
        v["sync"]=filteredMarks.count {it.type==MarkType.SYNC}.toDouble()
        v["found"]=filteredMarks.count {it.type==MarkType.FOUND}.toDouble()
        filteredMarks.forEach {collect("markTypes",it.type.name)}
        v["hikeKm"]=v["km"]?:0.0
        v["hikes"] = if ((v["km"] ?: 0.0).reachesTrailLimit(1.0) &&
            (v["movingHours"] ?: 0.0).reachesTrailLimit(5.0 / 60)) 1.0 else 0.0
        finalizeHiddenFacts(v,track,filteredMarks,zone)
        val expedition=ExpeditionAnalyzer.analyze(track,filteredMarks,acceptedGps,days,v,zone,stepM)
        return TrailFacts(v+expedition.values,days,sets+expedition.sets)
    }
}

// Сумма дробных шагов, километров и часов может не дойти до точного
// порога из-за арифметики Double. Сами значения храним без округления.
internal fun Double.reachesTrailLimit(limit: Double): Boolean = this >= limit - 1e-10

internal val DayFacts.activeDay: Boolean
    get() = steps.reachesTrailLimit(1000.0) || km.reachesTrailLimit(1.0)
