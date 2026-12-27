package com.vabugeode.app.ota

import com.vabugeode.app.protocol.*
import com.vabugeode.app.protocol.OtaWire.hex
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.SecureRandom

interface OtaJournal {fun read(device:String):String?;fun write(device:String,value:String?)}
internal const val OTA_WAITING = "Ожидаем проверку обновления"
data class OtaUi(
 val busy:Boolean=false,val progress:Int=0,val text:String=OTA_WAITING,
 val caps:OtaStatus?=null,val canUpdate:Boolean=false,val target:String?=null,
 val offer:Boolean=false,val awaitingBoot:Boolean=false,
)
class OtaClient(private val scope:CoroutineScope,private val send:suspend(ByteArray)->Boolean,
 private val connected:()->Boolean,private val ready:()->Boolean){
 val state=MutableStateFlow(OtaUi())
 var bundle:OtaBundle?=null
 var bundleError:String?=null
 var journal:OtaJournal?=null
 private var device="";private var pending:String?=null
 private var job:Job?=null
 // INFO приходит периодически, в том числе при восстановлении STATUS.
 // Проверяем возможности один раз за соединение и повторяем после готовности,
 // если первый ответ пришёл до свежих показаний или во время синхронизации.
 private var checkedReady:Boolean?=null
 private var waiter:Triple<Long,(OtaStatus)->Boolean,CompletableDeferred<OtaStatus>>?=null
 private var sequence=SecureRandom().nextInt().toLong() and 0xffffffffL
 val busy get()=state.value.busy
 private fun id():Long {sequence=(sequence+1) and 0xffffffffL;return sequence.takeIf{it!=0L}?:id()}
 fun deviceChanged(key:String){interrupt();device=key;pending=journal?.read(key);state.value=OtaUi(target=bundle?.version)}
 fun receive(p:OtaStatus){val w=waiter;if(w!=null&&w.first==p.request&&(p.result!=0||w.second(p)))w.third.complete(p)}
 fun unsupported(){waiter?.third?.completeExceptionally(IllegalStateException("Нужна однократная подготовка прибора по USB"))}
 fun connection(on:Boolean){
  if(on)return
  checkedReady=null
  if(state.value.awaitingBoot){
   // An expected reset ends this GATT session. Let the usual reconnect + INFO/QUERY
   // path verify the journal without blocking the next connection's history sync.
   job?.cancel()
   state.value=state.value.copy(busy=false,caps=null,canUpdate=false,offer=false,
    text="Прибор перезапускается. Ожидаем подключения для проверки версии")
   return
  }
  if(busy)interrupt() else job?.cancel()
  val old=state.value
  state.value=old.copy(caps=null,canUpdate=false,offer=false,
   text=if(old.caps!=null && pending==null) OTA_WAITING else old.text)
 }
 fun background(){if(busy)interrupt()}
 fun interrupt(){checkedReady=null;job?.cancel();waiter?.third?.cancel();state.value=state.value.copy(busy=false,canUpdate=false,offer=false,awaitingBoot=false,text="Передача прервана. Проверьте результат после восстановления связи")}
 private fun remember(value:String?){journal?.write(device,value);pending=value}
 private fun failure(result:Int)=when(result){
  1->"Прибор отклонил формат обновления"
  2->"Прибор занят. Завершите поход или дождитесь проверки предыдущего обновления"
  3->"Подпись прошивки не прошла проверку на приборе"
  4->"Прошивка не подходит прибору или её версия уже устарела"
  5->"Ошибка записи памяти прибора. Обновление не подтверждено"
  6->"Питание не подходит для обновления. Зарядите прибор и оставьте ползунок в ON"
  7->"Операция прервана. Подключитесь и проверьте результат"
  8->"Нарушен порядок передачи. Повторите обновление с начала"
  9->"Записанная прошивка не прошла проверку. Повторите передачу с начала"
  10->"Прибор не получил данные вовремя. Повторите передачу с начала"
  else->"Обновление прервано. Подключитесь и проверьте результат"
 }
 private suspend fun rpc(packet:ByteArray,predicate:(OtaStatus)->Boolean={true}):OtaStatus {
  val request=OtaWire.u32(packet,2)
  repeat(3){
   val d=CompletableDeferred<OtaStatus>();waiter=Triple(request,predicate,d)
   try {
    if(!connected()||!send(packet))throw IllegalStateException("Нет связи с прибором")
    val reply=withTimeoutOrNull(5000){d.await()}
    if(reply!=null){check(reply.result==0){failure(reply.result)};return reply}
   }finally{if(waiter?.third===d)waiter=null}
   delay(200L*(it+1))
  }
  throw IllegalStateException("Прибор не подтвердил запись. Повторите с начала после проверки")
 }
 fun checkIfNeeded(){
  if(checkedReady==null || (checkedReady==false && ready()))check()
 }
 fun check(){
  if(busy||!connected()||job?.isCompleted==false)return
  job=scope.launch {
   try{
    checkedReady=ready()
    val end=System.nanoTime()+60_000_000_000L
    do{
     val reply=rpc(OtaWire.packet(OtaWire.QUERY,id()))
     currentCoroutineContext().ensureActive()
     checkedReady=ready()
     inspect(reply)
     if(pending==null||state.value.caps?.phase !in listOf(2,3)||System.nanoTime()>=end)break
     delay(1500)
    }while(connected())
   }
   catch(e:CancellationException){throw e}
   catch(e:Exception){state.value=state.value.copy(text=e.message?:"Проверка недоступна",canUpdate=false,offer=false,awaitingBoot=false)}
  }
 }
 // Одна и та же проверка для кнопки, повтора после отката и свежего QUERY перед BEGIN.
 private fun blockReason(c:OtaStatus,b:OtaBundle?):String? = when {
  !c.supported || !c.commissioned -> "Нужна однократная подготовка V2 по USB"
  c.phase==1 -> "Прибор уже принимает прошивку. Дождитесь окончания передачи"
  c.phase==2 -> "Образ записан. Перезапустите прибор и проверьте результат"
  c.phase==3 -> "Прибор проверяет первый запуск новой прошивки"
  b==null -> bundleError ?: "В APK нет образа прошивки"
  !c.compatible(b) -> "Образ APK не подходит этому прибору"
  c.release==b.release && !c.imageHash.contentEquals(b.hash) ->
   "Версия ${c.version} совпадает, но образ отличается. Повторная установка этой версии запрещена"
  c.release>=b.release -> "Установлена версия ${c.version}. Обновление не требуется"
  c.release<b.minimumRelease -> "Версия ${c.version} слишком старая для прямого обновления до ${b.version}"
  !c.confirmed -> "Дождитесь подтверждения запуска прибора и повторите проверку"
  !ready() -> { checkedReady=false; OTA_WAITING }
  !c.eligible -> "Прибор пока не готов. Проверьте питание (от 50%, 3,8 В) и повторите проверку"
  else -> null
 }

 private fun inspect(c:OtaStatus){
  val b=bundle;val record=pending?:journal?.read(device)
  val parts=record?.split('|')
  if(parts!=null&&parts.size==5){
   check(c.deviceId==parts[3]){"Подключён другой прибор; результат обновления не подтверждён"}
   if(c.confirmed&&c.release==parts[2].toLong()&&c.imageHash.hex()==parts[1]){
    remember(null);state.value=OtaUi(text="Обновление подтверждено прибором: ${c.version}",caps=c,target=b?.version);return
   }
   if(c.phase==2&&c.operation==parts[0].toLong()){
    state.value=OtaUi(text="Образ записан. Выполните перезапуск прибора и проверьте результат",caps=c,target=b?.version);return
   }
   if(c.phase==3){state.value=OtaUi(text="Прибор проверяет первый запуск. Повторите проверку",caps=c,target=b?.version);return}
   if(parts[4]=="selected"&&c.phase!=2){
    val retry=blockReason(c,b)==null
    if(c.confirmed&&c.release!=parts[2].toLong())remember(null)
    state.value=OtaUi(text="Новая версия не подтверждена. Фактически загружена ${c.version}; возможен откат",caps=c,target=b?.version,canUpdate=retry);return
   }
  }
  val reason=blockReason(c,b)
  state.value=OtaUi(text=reason ?: "Доступна прошивка ${b?.version}. Установлена ${c.version}",
   caps=c,canUpdate=reason==null,target=b?.version,offer=reason==null&&record==null&&c.phase!=5)
 }
 fun start(approved:OtaUi=state.value){
  val b=bundle?:return;val c=state.value.caps?:return
  if(busy||!state.value.canUpdate||!approved.canUpdate||approved.caps?.deviceId!=c.deviceId||
     approved.caps.release!=c.release||approved.target!=b.version)return
  if(!connected()||!ready()||state.value.target!=b.version){
   checkedReady=false
   state.value=state.value.copy(canUpdate=false,text="Условия изменились. Повторите проверку обновления")
   return
  }
  job?.cancel()
  val expectedDevice=device
  state.value=state.value.copy(busy=true,progress=0,canUpdate=false,offer=false,awaitingBoot=false,text="Подготовка обновления")
  job=scope.launch {
   val op=id()
   var abortOnFailure=false
   try{
    val fresh=rpc(OtaWire.packet(OtaWire.QUERY,id()))
    currentCoroutineContext().ensureActive()
    check(device==expectedDevice&&fresh.deviceId==c.deviceId&&connected()&&bundle===b){"Условия обновления изменились"}
    val reason=blockReason(fresh,b)
    if(reason!=null){
     state.value=state.value.copy(caps=fresh,text=reason)
     return@launch
    }
    check(fresh.release==c.release){"Версия на приборе изменилась. Повторите проверку обновления"}
    // До принятия решения не меняем журнал предыдущей операции и не посылаем ABORT.
    remember("$op|${b.hash.hex()}|${b.release}|${c.deviceId}|receiving")
    abortOnFailure=true
    rpc(OtaWire.packet(OtaWire.BEGIN,op,b.manifest)){it.operation==op&&it.phase==1&&it.offset==0L}
    var offset=0
    while(offset<b.image.size){
     // Fresh lifecycle/STATUS is required before BEGIN. During flash erase/write,
     // OTA ACKs are authoritative; foreground loss cancels this job via background().
     currentCoroutineContext().ensureActive()
     check(connected()){"Связь потеряна. Повторите передачу с начала"}
     val end=minOf(offset+OtaWire.CHUNK,b.image.size)
     rpc(OtaWire.data(op,offset,b.image.copyOfRange(offset,end))){it.operation==op&&it.phase==1&&it.offset==end.toLong()}
     offset=end;state.value=state.value.copy(progress=(offset.toLong()*100/b.image.size).toInt(),text="Передача прошивки")
    }
    state.value=state.value.copy(text="Проверка образа на приборе")
    // FINISH may select the slot even if its answer is lost. Persist intent before sending.
    remember("$op|${b.hash.hex()}|${b.release}|${c.deviceId}|selected");abortOnFailure=false
    rpc(OtaWire.packet(OtaWire.FINISH,op)){it.operation==op&&it.phase==2&&it.pendingHash.contentEquals(b.hash)}
    state.value=state.value.copy(awaitingBoot=true,text="Перезапуск. Ожидаем подтверждение прибора")
    rpc(OtaWire.packet(OtaWire.REBOOT,op)){it.operation==op&&it.phase==2}
    // Reconnect is owned by the existing LinkManager; no second GATT client.
    withTimeout(60000){
     while(true){delay(1500);if(!connected())continue
      val status=try{rpc(OtaWire.packet(OtaWire.QUERY,id()))}catch(e:CancellationException){throw e}catch(_:Exception){continue}
      if(status.deviceId!=c.deviceId)throw IllegalStateException("Подключён другой прибор")
      if(status.confirmed&&status.release==b.release&&status.imageHash.contentEquals(b.hash)){inspect(status);break}
      if(status.phase==5)throw IllegalStateException("Прибор сообщил о неудачной проверке. Загружена ${status.version}")
     }
    }
   }catch(e:CancellationException){
    if(device==expectedDevice&&!state.value.awaitingBoot)state.value=state.value.copy(text="Результат не подтверждён. Включите прибор, подключитесь и проверьте")
    throw e
   }catch(e:Exception){if(device==expectedDevice)state.value=state.value.copy(awaitingBoot=false,text=e.message?:"Обновление не подтверждено")}
   finally{
    if(abortOnFailure&&connected()&&device==expectedDevice)withContext(NonCancellable){
     withTimeoutOrNull(2000){runCatching { send(OtaWire.packet(OtaWire.ABORT,op)) }}
    }
    if(device==expectedDevice)state.value=state.value.copy(busy=false,canUpdate=false)
   }
  }
 }
}
