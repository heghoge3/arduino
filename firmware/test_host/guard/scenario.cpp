#include <cassert>
#include "camp_csv.h"
#include <cstdio>
#include <cstdarg>
#include "config.h"
#include <cstring>
#include <new>
#include <initializer_list>
#include "pins.h"
#define RTC_NOINIT_ATTR
#include "start_guard.h"
using startguard::Phase;
namespace {
enum class Event { Deadline, Reset, Cut, CommitFailed };
enum class Input { None, Held, Short, Retry, Off, Chord, OffInCommit, BackOn, Wake, Info, Back, RetryAfter, TooShort, HoldA, Late, LostInfo, LostDisplay, RetryFailed };
struct State {
  Input input=Input::None;
  int phase=-1, pending=-1;
  int cut=0, failed=0, opens=0, writes=0, releases=0, sleeps=0, frames=0, details=0;
  uint32_t ms=0,limit=38000;
  bool failWire=false, failLcd=false, on=true, lit=false, radioStopped=false, disconnected=false;
  unsigned reads=0, attachCalls=0;
  int interruptAt=-1;
  uint32_t swd=0;
  uint8_t reason=1,rom=1;
  unsigned reports=0;
  // P0 can be provoked by the LCD gate itself. Simulate full losses of
  // power (no surviving RTC marker) and a separate first key gesture.
  unsigned panelCalls=0,wireCalls=0;
  int cutAtPanel=0;
  uint32_t firstPress=0,pressWidth=0;
  int pressMask=0;
  bool offDuringWait=false;
  bool gateFault=false,cycleSlider=false;
  int darkKeys=0;
  bool earlyPanel=false,failOpen=false,failRead=false;
  uint32_t firstPanelAt=0,monitorAt=0;
  unsigned received=0;
  char line[65]={};
  Phase shown=Phase::Clear;
} b;
}
using nvs_handle_t=unsigned;
using esp_err_t=int;
constexpr int ESP_FAIL=-1, ESP_ERR_NVS_NO_FREE_PAGES=0x110d, ESP_ERR_NVS_NEW_VERSION_FOUND=0x1110;
static int nvsResult;
extern "C" esp_err_t __real_nvs_flash_init(){return nvsResult;}

constexpr int ESP_PARTITION_TYPE_DATA=1,ESP_PARTITION_SUBTYPE_DATA_NVS=2;
struct esp_partition_t {int type,subtype; const char* label;};
static constexpr esp_partition_t diagPart{1,2,"nvs"};
static int readResult=0, hiddenError=0, forwarded=0;
static unsigned char scratch;
extern "C" esp_err_t __real_esp_partition_read(const esp_partition_t*,size_t off,void* dst,size_t len){
  assert(off==64 && len==1 && dst==&scratch);
  ++forwarded;
  return readResult;
}
extern "C" esp_err_t __real_esp_partition_read_raw(const esp_partition_t*,size_t off,void* dst,size_t len){
  assert(off==32 && len==1 && dst==&scratch);
  ++forwarded;
  return readResult;
}
extern "C" esp_err_t __wrap_esp_partition_read(const esp_partition_t*,size_t,void*,size_t);
extern "C" esp_err_t __wrap_esp_partition_read_raw(const esp_partition_t*,size_t,void*,size_t);
void failOnce(){
  readResult=-1;
  assert(__wrap_esp_partition_read(&diagPart,64,&scratch,1)==readResult);
  readResult=0;
}
using gpio_num_t=int;
constexpr int ESP_OK=0, ESP_ERR_NVS_NOT_FOUND=1, NVS_READONLY=0,NVS_READWRITE=1;
constexpr int ESP_PD_DOMAIN_RTC_PERIPH=0, ESP_PD_OPTION_ON=1;
constexpr int GPIO_INTR_LOW_LEVEL=0, ESP_SLEEP_WAKEUP_GPIO=1;
constexpr int LOW=0,HIGH=1,INPUT_PULLUP=2,OUTPUT=3;
constexpr uint32_t RTC_CNTL_SWD_CONF_REG=0x600080b4u, RTC_CNTL_SWD_RESET_FLAG=1u;
uint32_t REG_READ(uint32_t addr) {
  assert(addr==RTC_CNTL_SWD_CONF_REG && b.reads==0 && !b.lit);
  ++b.reads;
  return b.swd;
}
int esp_reset_reason(){return b.reason;}
int esp_rom_get_reset_reason(int cpu){assert(cpu==0);return b.rom;}
int64_t esp_timer_get_time(){return int64_t(b.ms)*1000;}
uint32_t millis(){return b.ms;}
void delay(unsigned ms){
  b.ms+=ms;
  if (b.input==Input::Off && b.ms>2500) b.on=false;
  if (b.input==Input::BackOn && b.ms>=4200) b.on=true;
  if (b.offDuringWait && b.ms>=160) b.on=false;
  if (b.cycleSlider) b.on=b.ms<520 || b.ms>=1020;
  if (b.ms>=b.limit) throw Event::Deadline;
}
void pinMode(int pin,int){
  assert(pin==PIN_GPS_EN || pin==PIN_BUZZER || pin==PIN_BTN_A || pin==PIN_BTN_B);
}
void digitalWrite(int pin,int n){
  assert((pin==PIN_GPS_EN && n==HIGH) || (pin==PIN_BUZZER && n==LOW));
}
int digitalRead(int pin){
  assert(pin==PIN_BTN_A || pin==PIN_BTN_B);
  // Explicit early B request, then play the original test's key history.
  if (b.earlyPanel && b.ms<400) return pin==PIN_BTN_B && b.ms>=200 ? LOW:HIGH;
  if (b.darkKeys) {
    const bool upper=(b.ms>=300 && b.ms<550) || (b.ms>=2000 && b.ms<2420);
    const bool lower=b.darkKeys==2 && b.ms>=4200 && b.ms<7700;
    return (pin==PIN_BTN_A?upper:lower) ? LOW : HIGH;
  }
  if (b.pressMask && !b.panelCalls) {
    const bool pressed=b.ms>=b.firstPress && b.ms-b.firstPress<b.pressWidth;
    return pressed && (b.pressMask & (pin==PIN_BTN_A ? 1:2)) ? LOW:HIGH;
  }
  if(b.input==Input::RetryFailed && pin==PIN_BTN_A) return b.ms>=4000 && b.ms<4300 ? LOW : HIGH;
  if(b.input==Input::HoldA) return pin==PIN_BTN_A ? LOW : HIGH;
  // The late code request follows an explicit B wake on a protected
  // panel. A GPIO wake by itself is never permission to power the LCD.
  if(b.input==Input::Late && b.phase==int(Phase::Prepare) && pin==PIN_BTN_B)
    return b.ms>=316500 && b.ms<317200 ? LOW : HIGH;
  if(b.input==Input::Late) return pin==PIN_BTN_A && b.ms>=318000 && b.ms<318600 ? LOW : HIGH;
  if(b.input==Input::TooShort) return pin==PIN_BTN_A && b.ms>=900 && b.ms<950 ? LOW : HIGH;
  if(b.input==Input::Info || b.input==Input::LostInfo ||
     b.input==Input::Back || b.input==Input::RetryAfter) {
    if(pin==PIN_BTN_A) return (b.ms>=900 && b.ms<1250) ||
        (b.input!=Input::Info && b.ms>=5100 && b.ms<5450) ? LOW : HIGH;
    return (b.ms>=1300 && b.ms<4500) ||
        (b.input==Input::RetryAfter && b.ms>=6100 && b.ms<8300) ? LOW : HIGH;
  }
  if (pin==PIN_BTN_A) return b.input==Input::Chord && b.ms>=1800 && b.ms<2200 ? LOW:HIGH;
  if (b.input==Input::Held) return LOW;
  if (b.input==Input::None) return HIGH;
  if (b.input==Input::Short) return b.ms>=900 && b.ms<1100 ? LOW:HIGH;
  if (b.input==Input::Wake) return b.ms>=16000 && b.ms<19500 ? LOW:HIGH;
  return b.ms>=900 && b.ms<3100 ? LOW:HIGH;
}
int nvs_open(const char* name,int mode,unsigned* h){
  assert(!strcmp(name,"diag"));
  ++b.opens;
  if(hiddenError==3){failOnce();return ESP_ERR_NVS_NOT_FOUND;}
  if(hiddenError==5 && mode==NVS_READWRITE)failOnce();
  if(b.failOpen) return ESP_FAIL;
  *h=7;
  if(b.phase<0 && mode==NVS_READONLY) return ESP_ERR_NVS_NOT_FOUND;
  return ESP_OK;
}
void nvs_close(unsigned h){ assert(h==7); }
int nvs_get_u8(unsigned h,const char* key,uint8_t* result){
  assert(h==7 && !strcmp(key,"startV1"));
  if(b.phase<0) return ESP_ERR_NVS_NOT_FOUND;
  if(hiddenError==4){failOnce();return ESP_ERR_NVS_NOT_FOUND;}
  if(b.failRead) return ESP_FAIL;
  *result=uint8_t(b.phase);
  return ESP_OK;
}
int nvs_set_u8(unsigned h,const char* key,uint8_t value){
  assert(h==7 && !strcmp(key,"startV1"));
  b.pending=value;
  return ESP_OK;
}
int nvs_commit(unsigned h){
  assert(h==7 && b.pending>=0);
  ++b.writes;
  if (b.failed==b.writes) return 2;
  b.phase=b.pending;
  b.pending=-1;
  if (b.input==Input::OffInCommit || b.input==Input::BackOn) b.on=false;
  if (b.cut==b.writes) throw Event::Cut;
  return ESP_OK;
}
int esp_sleep_pd_config(int,int){return ESP_OK;}
int gpio_wakeup_enable(int,int){return ESP_OK;}
int esp_sleep_enable_gpio_wakeup(){return ESP_OK;}
int esp_sleep_disable_wakeup_source(int){return ESP_OK;}
int gpio_wakeup_disable(int){return ESP_OK;}
int esp_light_sleep_start(){
  assert(!b.lit);
  if(b.earlyPanel && b.ms<200) { delay(200-b.ms);return ESP_OK; }
  if(b.darkKeys && b.ms<300) { delay(300-b.ms);return ESP_OK; }
  if(b.pressMask && !b.panelCalls && b.firstPress>b.ms){
    delay(b.firstPress-b.ms);
    return ESP_OK;
  }
  ++b.sleeps;
  if (b.input==Input::Late && b.sleeps==1) delay(301000);
  else delay(b.input==Input::Wake && b.sleeps==1 ? 600:30000);
  return ESP_OK;
}
struct {
  bool begin(int,int,int){
    ++b.wireCalls;
    if(b.cutAtPanel==2) throw Event::Cut;
    return !b.failWire;
  }
  void setTimeOut(int){}
} Wire;
struct {
  void printf(const char* fmt,...) {
    char text[128];
    va_list ap;
    va_start(ap,fmt);
    int n=vsnprintf(text,sizeof(text),fmt,ap);
    va_end(ap);
    assert(n>0 && n<=64 && text[n-1]=='\n');
    assert(strstr(text,"reset=") && strstr(text,"ROM=") && strstr(text,"SWD="));
    if(b.reports && b.input==Input::RetryFailed) {
      assert(strstr(b.line,"GUARD S1 ") && strstr(text,"GUARD NVS "));
      assert(!strcmp(strstr(b.line,"reset="),strstr(text,"reset=")));
    } else if(b.reports) assert(!strcmp(text,b.line));
    strcpy(b.line,text);
    ++b.reports;
    if (b.ms>=b.monitorAt) ++b.received;
  }
} Serial;
struct { [[noreturn]] void restart(){ throw Event::Reset; } } ESP;
struct spi_t { unsigned routed=0; };
static void route(spi_t* spi, int8_t pin, int expected, Phase phase) {
  assert(pin==expected);
  // A cut after commit and before the pin changes leaves the matching code.
  if(b.writes) assert(b.phase==int(phase));
  ++b.attachCalls;
  if (b.interruptAt==pin) throw Event::Cut;
  ++spi->routed;
}
extern "C" void __real_spiAttachSCK(spi_t* spi,int8_t pin){route(spi,pin,PIN_SD_SCK,Phase::Clock);}
extern "C" void __real_spiAttachMISO(spi_t* spi,int8_t pin){route(spi,pin,PIN_SD_MISO,Phase::Input);}
extern "C" void __real_spiAttachMOSI(spi_t* spi,int8_t pin){route(spi,pin,PIN_SD_MOSI,Phase::Output);}
#include "guard.inc"
namespace radio {
void shutdown(){ b.radioStopped=true; }
void disconnect(){ if(!b.radioStopped) b.disconnected=true; }
}
namespace powergate {
bool switchOn(){return b.on;}
bool retainForSleep(){return true;}
bool releaseSliderHold(){assert(!b.on && !b.lit); ++b.releases; return true;}
void restoreSliderHold(){assert(b.on);}
}
namespace backlight {
bool set(bool on){
  if(on) {
    if (!b.panelCalls) b.firstPanelAt=b.ms;
    ++b.panelCalls;
    if (b.gateFault) return false;
    if(b.cutAtPanel==1) throw Event::Cut;
  }
  b.lit=on; return true;
}
uint32_t settleRemainingMs(){return 500;}
bool begin(){return true;}
bool sleep(){b.lit=false; return !b.gateFault;}
}
namespace ui {
bool guardNotice(Phase p,const startguard::Info* info){
  assert(b.lit && b.on);
  ++b.frames;
  if (b.cutAtPanel==3) throw Event::Cut;
  b.shown=p;
  if (info) {
    ++b.details;
    assert(b.reads==1 && info->swdFlag==bool(b.swd & 1u));
    assert(info->rom==b.rom && info->reason==b.reason && info->seconds==b.ms/1000);
    if(b.input==Input::Late) assert(info->seconds>=318);
    if(b.input==Input::LostInfo) return false;
  }
  return !b.failLcd && b.input!=Input::LostDisplay;
}
void guardOff(){b.lit=false;}
}
namespace live {
bool g_storageReady=false,bootPaused=false;
unsigned g_tick=1;
struct {
  struct { unsigned beaconIntervalS(unsigned){return 60;} } power;
  uint32_t nextBeaconAt=0,lastFlushAt=0;
  unsigned campN=0;
  uint8_t campBuf[2][1]={};
  storage::CsvExtra campCsv[2]={};
} P;
struct { uint32_t now=10; bool gpsOn=false; } N;
struct { uint16_t beaconS=30; } S;
Phase cut=Phase::Clear;
unsigned calls=0;
void observe(Phase phase){
  ++calls;
  assert(guardedboot::trace.get()==phase);
  if(cut==phase)throw Event::Cut;
}
void ensureStorage(){
  if(!g_storageReady)observe(Phase::Reopen);
  g_storageReady=true;
}
namespace dlog {
unsigned pending(){return 12;}
void flush(){observe(guardedboot::trace.get()==Phase::Camp ? Phase::Camp : Phase::Log);}
}
void readEnvAndPower(){observe(Phase::Recover);}
void recoverColdBoot(){observe(Phase::Recover);}
int makeBeacon(){return 0;}
namespace radio {
enum class State {OFF,WINDOW};
State state(){return State::OFF;}
void openWindow(int,bool){observe(Phase::Window);}
void beacon(int){observe(Phase::Beacon);}
void updateBeacon(int){assert(false);}
bool wantsStatus(){return false;}
bool live(){return false;}
}
void sendCurrentStatus(){assert(false);}
void sendSats(){assert(false);}
namespace proto { constexpr int POINT_ALT_SIZE=1; }
bool g_sdError=false;
namespace storage {
using ::storage::consumeCamp;
bool sdOk(){return true;}
int archivePressure(){observe(Phase::Reserve);return 2;}
bool ensureArchiveReserve(){observe(Phase::Reserve);return true;}
uint8_t appendCamp(uint8_t (*)[1],const ::storage::CsvExtra*,unsigned n,bool&){observe(Phase::Camp);return n;}
}
void saveRecordCheckpoint(){observe(Phase::Camp);}
#define LOGW(...) assert(false)
#include "runtime.inc"
#undef LOGW
void run(Phase interruption){
  cut=interruption;
  calls=0;
  P.nextBeaconAt=0;
  g_storageReady=false;
  try {
    recovery();
    assert(guardedboot::trace.get()==Phase::Clear);
    window();
    assert(guardedboot::trace.get()==Phase::Clear);
    publishReadings();
    assert(guardedboot::trace.get()==Phase::Clear);
    flushLog();
    assert(guardedboot::trace.get()==Phase::Clear);
    flushLog();
    assert(guardedboot::trace.get()==Phase::Clear && calls==7);
    reserve();
    assert(guardedboot::trace.get()==Phase::Clear && calls==9);
    guardedboot::mark(Phase::Recover);
    P.campN=0;
    flushCamp();
    assert(guardedboot::trace.get()==Phase::Recover && calls==9);
    P.campN=1;
    flushCamp();
    assert(guardedboot::trace.get()==Phase::Recover && calls==12 && cut==Phase::Clear);
    guardedboot::mark(Phase::Clear);
  } catch (Event e) {
    assert(e==Event::Cut && cut!=Phase::Clear && guardedboot::trace.get()==cut);
  }
}
}
static void resetLogic(){
  nvsReadFault=0;
  new (&guardedboot::guard) startguard::Guard<guardedboot::Store>(guardedboot::store);
}
static void throughPins(){
  guardedboot::enter(Phase::Bus);
  spi_t spi;
  __wrap_spiAttachSCK(&spi,PIN_SD_SCK);
  __wrap_spiAttachMISO(&spi,PIN_SD_MISO);
  __wrap_spiAttachMOSI(&spi,PIN_SD_MOSI);
  assert(spi.routed==3);
  for(auto p:{Phase::Mount,Phase::Files,Phase::Track,Phase::Resume,Phase::Clear}) guardedboot::enter(p);
}
static void boot(){
  guardedboot::inspect(true);
  throughPins();
}
static Event attempt(){
  try {boot();} catch (Event e) {return e;}
  assert(false && "unexpected normal startup");
  return Event::CommitFailed;
}
int main(){
  // The storage layer can return NOT_FOUND after one physical read error.
  for (int stage=1;stage<=5;++stage) for(int phase=-1;phase<=0x38;++phase) {
    if (phase>0 && phase<0x30) continue;
    b={};resetLogic();guardedboot::trace.mark(Phase::Clear);
    firstNvsInit=ESP_OK;
    b.phase=phase;
    if(stage==1)failOnce();
    if(stage==2){
      readResult=0x107;
      assert(__wrap_esp_partition_read_raw(&diagPart,32,&scratch,1)==readResult);
      readResult=0;
    }
    if(stage==4 && phase<0)continue; // no key lookup without namespace
    if(stage==5 && phase>0)continue; // only a fresh boot opens for writing
    hiddenError=stage;
    if(stage<=2)assert(__wrap_esp_partition_read(&diagPart,64,&scratch,1)==ESP_OK);
    assert(attempt()==Event::Deadline);
    assert(strstr(b.line,"GUARD NVS ") && !b.panelCalls && !b.attachCalls);
    assert(!b.writes && b.pending==-1 && b.phase==phase);
    assert(strstr(b.line," init=0 ") && strstr(b.line," rd=ERR\n"));
    hiddenError=0;
  }
  // A late USB reader gets the complete error even if init failed too.
  b={};resetLogic();guardedboot::trace.mark(Phase::Clear);
  firstNvsInit=ESP_FAIL;
  b.reason=b.rom=255;b.swd=1;b.darkKeys=1;b.monitorAt=1500;
  failOnce();
  assert(attempt()==Event::Deadline);
  assert(b.reports==3 && b.received==1 && strlen(b.line)<=64);
  assert(strstr(b.line," init=FFFFFFFF ") && strstr(b.line," rd=ERR\n"));
  printf("Simulated: %s",b.line);
  // A genuine first use or an unrelated partition error is not a fault.
  for(auto part:{esp_partition_t{0,2,"nvs"},esp_partition_t{1,3,"nvs"},esp_partition_t{1,2,"other"}}) {
    b={};resetLogic();guardedboot::trace.mark(Phase::Clear);
    firstNvsInit=ESP_OK; readResult=ESP_FAIL;
    int before=forwarded;
    assert(__wrap_esp_partition_read(&part,64,&scratch,1)==readResult);
    assert(__wrap_esp_partition_read_raw(&part,32,&scratch,1)==readResult);
    assert(forwarded==before+2);
    readResult=0;
    boot();
    assert(b.phase==0 && b.writes==10 && b.attachCalls==3);
  }
  printf("PASS: hidden NVS read faults, sticky failures, ordinary and raw forwarding, unrelated partitions\n");

  // An unreadable P0, an unknown marker and a failed first marker commit
  // must not re-energize a potentially faulty panel on the next boot.
  for(int failure=0;failure<6;++failure) for(int cut=1;cut<=3;++cut) {
    for(int keys=0;keys<=2;++keys) {
      b={};resetLogic();guardedboot::trace.mark(Phase::Clear);
      firstNvsInit=failure==0 ? ESP_ERR_NVS_NO_FREE_PAGES : ESP_OK;
      b.phase=failure==3 ? 0xfe : failure==4 ? 0 : int(Phase::Prepare);
      b.failOpen=failure==1;
      b.failRead=failure==2;
      b.failed=failure==4 ? 1 : 0;
      if(failure==5) firstNvsInit=NotStarted;
      b.monitorAt=1500;
      b.cutAtPanel=cut;
      b.darkKeys=keys;
      const auto outcome=attempt();
      assert(outcome==(keys==2 ? Event::Cut : Event::Deadline));
      assert(b.panelCalls==(keys==2 ? 1u:0u));
      assert(!b.attachCalls && b.writes==(failure==4 ? 1:0));
      assert(strstr(b.line,"GUARD NVS ") && b.received==(keys ? 1u:0u));
      assert(!strstr(b.line," rd="));
      if(keys==2) assert(b.firstPanelAt>=4200);
      else assert(!b.wireCalls && !b.frames);
    }
  }
  puts("PASS: 54 early NVS fault and panel cuts, no automatic retry");
  unsigned invalid=0;
  for (unsigned value=0;value<=255;++value) {
    if (startguard::decode(uint8_t(value))!=Phase::Fault) continue;
    ++invalid;
    for (auto input:{Input::Held,Input::HoldA,Input::None,Input::Off}) {
      b={};resetLogic();firstNvsInit=ESP_OK;
      b.input=input;
      b.phase=int(value);
      assert(attempt()==Event::Deadline);
      assert(!b.writes && !b.attachCalls && !b.panelCalls && !b.wireCalls);
      assert(b.phase==int(value) && b.reports==1 && strstr(b.line,"GUARD NVS "));
      if (input==Input::Off) assert(b.releases==1);
    }
  }
  assert(invalid==246);
  puts("PASS: 246 unknown persistent values x 4 startup states, no automatic LCD or NVS change");

  for (bool cold:{false,true}) for(int fault:{NotStarted,ESP_ERR_NVS_NO_FREE_PAGES,
                                             ESP_ERR_NVS_NEW_VERSION_FOUND,0x1101,ESP_FAIL}) {
    b={};resetLogic();
    firstNvsInit=NotStarted;
    if(fault!=NotStarted) {
      nvsResult=fault;
      assert(__wrap_nvs_flash_init()==(fault==0x1101 ? fault : ESP_FAIL));
      nvsResult=0;
      assert(__wrap_nvs_flash_init()==ESP_OK && firstNvsInit==fault);
    }
    b.input=Input::Retry;
    b.earlyPanel=true;
    try{guardedboot::inspect(cold);assert(false);}
    catch(Event e){assert(e==Event::Deadline && b.shown==Phase::Fault && !b.opens && !b.writes);}
    char expected[65];
    snprintf(expected,sizeof(expected),"GUARD NVS reset=1 ROM=01 SWD=0 init=%X v%u.%u.%u\n",
             unsigned(fault),unsigned(FW_MAJOR),unsigned(FW_MINOR),unsigned(FW_PATCH));
    assert(b.reports==1 && !strcmp(expected,b.line));
  }
  // Neither a dead display, a dead bus nor a locked NVS screen may
  // authorize a retry. The upper key can still repeat the USB record.
  for (int fault=0;fault<3;++fault) {
    for (auto key:{Input::Info,Input::RetryAfter,Input::TooShort,Input::HoldA,Input::Held,Input::Chord,Input::Retry,Input::None}) {
      b={}; resetLogic();
      b.input=key;
      b.phase=int(Phase::Clock);
      b.failWire=fault==0;
      b.failLcd=fault==1;
      b.earlyPanel=fault==2;
      firstNvsInit=fault==2 ? ESP_FAIL : ESP_OK;
      assert(attempt()==Event::Deadline);
      assert(b.reports==(key==Input::Info?2u:key==Input::RetryAfter?3u:1u));
      assert(!b.details && !b.writes && !b.attachCalls && b.reads==1 && !b.lit);
      assert(b.frames==(b.failWire?0:1));
      assert(strstr(b.line,fault==2?"GUARD NVS ":"GUARD S1 "));
      assert(b.phase==int(Phase::Clock));
    }
  }
  puts("PASS: 24 guarded USB cases without LCD, without I2C or with failed NVS, no blind retry");
  b={}; resetLogic();
  firstNvsInit=ESP_OK;
  b.phase=int(Phase::Clock);
  b.input=Input::RetryFailed;
  b.failed=1;
  assert(attempt()==Event::Deadline);
  assert(b.reports==2 && b.reads==1 && b.writes==1 && b.shown==Phase::Fault && b.phase==int(Phase::Clock));
  puts("PASS: failed manual release reports NVS on request, retaining reset codes");
  b={};
  firstNvsInit=NotStarted; nvsResult=0;
  assert(__wrap_nvs_flash_init()==ESP_OK);
  for(unsigned rom=0;rom<256;rom++) {
    b={}; resetLogic(); b.phase=int(Phase::Clock);
    b.rom=uint8_t(rom);
    b.reason=b.rom==0x15?0:255;
    b.swd=rom&1u;
    b.input=Input::Info;
    assert(attempt()==Event::Deadline);
    char expected[65];
    snprintf(expected,sizeof(expected),"GUARD S1 reset=%u ROM=%02X SWD=%u init=0 v%u.%u.%u\n",
             unsigned(b.reason),rom,b.swd,unsigned(FW_MAJOR),unsigned(FW_MINOR),unsigned(FW_PATCH));
    assert(!strcmp(b.line,expected) && b.reports==2 && b.details==1 && !b.writes && b.reads==1);
    if(rom==0x15) std::printf("Simulated: %s",b.line);
  }
  b={}; resetLogic();
  boot();
  assert(!b.reports);
  assert(b.phase==0 && b.writes==10 && !b.radioStopped && !b.reads);
  resetLogic();
  b={};
  guardedboot::inspect(false);
  throughPins();
  assert(!b.opens && !b.writes && !b.reads && b.attachCalls==3);
  // On P0 the first report may have preceded USB enumeration. An upper
  // key press must not even attempt to energize the suspect panel.
  for(int code=0;code<256;++code) for(int keys:{1,2}) {
    b={};resetLogic();b.phase=int(Phase::Prepare);
    b.darkKeys=keys;b.monitorAt=1500;b.rom=code;b.swd=code&1;
    assert(attempt()==Event::Deadline);
    assert(b.received==1 && b.reports==3 && b.reads==1);
    assert(strstr(b.line,"GUARD P0 ") && !b.writes && !b.attachCalls);
    assert(b.panelCalls==unsigned(keys==2) && b.frames==int(keys==2));
    assert(!b.panelCalls || b.firstPanelAt>=4260);
    assert(!b.lit && b.phase==int(Phase::Prepare));
  }
  for(auto phase:{Phase::Clock,Phase::Mount,Phase::Files,Phase::Prepare}) {
    b={}; resetLogic();b.phase=int(phase);b.gateFault=true;b.monitorAt=1500;
    b.darkKeys=2;
    assert(attempt()==Event::Deadline);
    assert(b.reports==3 && b.received==1 && b.reads==1 && !b.writes);
    assert(!b.wireCalls && !b.frames && !b.attachCalls && !b.lit);
    assert(b.panelCalls==(phase==Phase::Prepare?1u:2u));
  }
  b={};resetLogic();b.phase=int(Phase::Prepare);
  b.firstPress=250;b.pressMask=2;b.pressWidth=200;b.cycleSlider=true;
  assert(attempt()==Event::Deadline && b.releases==1 && !b.writes);
  assert(b.panelCalls==1 && !b.wireCalls && !b.frames);
  puts("PASS: 512 P0 delayed USB cases, 4 failed LCD gates and OFF/ON during settle");
  // In P0 the first guard frame itself would reproduce these failures.
  // Model four more boots after every cut with RTC and RAM cleared.
  for(int at:{1,2,3}) for(int key:{2}){
    for (int cycle=0;cycle<5;++cycle) {
      b={};resetLogic();guardedboot::trace.mark(Phase::Clear);
      b.phase=int(Phase::Prepare);
      b.cutAtPanel=at;
      if(!cycle) {
        b.pressMask=key;b.firstPress=250;b.pressWidth=400;
      }
      const auto event=attempt();
      assert(!b.writes && !b.attachCalls && b.phase==int(Phase::Prepare));
      assert(strstr(b.line,"GUARD P0 "));
      if(!cycle) assert(event==Event::Cut && b.panelCalls==1 && b.ms>=310);
      else assert(event==Event::Deadline && !b.panelCalls && !b.wireCalls && !b.frames && b.sleeps);
    }
  }
  // Stuck keys across reset, two keys, rejected sleep wakeups, and
  // short pulses must not energize the panel. OFF must still release HOLD.
  for(int key:{1,2,3}) for(unsigned width:{10u,40u,60u,200u,4000u}) for(unsigned start:{0u,250u}) {
    b={};resetLogic();
    b.phase=int(Phase::Prepare);
    b.pressMask=key;b.firstPress=start;b.pressWidth=width;
    assert(attempt()==Event::Deadline);
    const bool expected=start==250 && width>=200 && key==2;
    assert((b.panelCalls!=0)==expected && (b.frames!=0)==expected);
    assert(!b.writes && !b.attachCalls && b.phase==int(Phase::Prepare));
    assert(b.reports==(start==250 && width>=200 && key==1 ? 2u:1u));
  }
  b={};resetLogic();b.phase=int(Phase::Prepare);
  b.firstPress=150;b.pressMask=2;b.pressWidth=400;b.offDuringWait=true;
  assert(attempt()==Event::Deadline && b.releases==1 && !b.writes && !b.panelCalls);
  puts("PASS: P0 safe startup, 15 power loss attempts, 30 key histories and OFF");
  unsigned calls=0;
  for(int pin:{PIN_SD_SCK,PIN_SD_MISO,PIN_SD_MOSI}){
    b={};
    resetLogic();
    b.interruptAt=pin;
    ++calls;
    assert(attempt()==Event::Cut && b.attachCalls==calls);
    const auto phase=pin==PIN_SD_SCK ? Phase::Clock : pin==PIN_SD_MISO ? Phase::Input : Phase::Output;
    assert(b.phase==int(phase));
    const auto persisted=b.phase;
    b={};
    b.phase=persisted;
    resetLogic();
    guardedboot::trace.mark(Phase::Clear);
    assert(attempt()==Event::Deadline && b.shown==phase && !b.attachCalls && !b.writes);
  }
  for(int n=1;n<=9;++n){
    b={};
    resetLogic();
    b.cut=n;
    assert(attempt()==Event::Cut);
    int persistent=b.phase;
    for(auto input:{Input::None,Input::Held,Input::Short,Input::Off,Input::Chord,
                    Input::Wake,Input::LostDisplay,Input::Retry,Input::OffInCommit,Input::BackOn,
                    Input::Info,Input::Back,Input::RetryAfter,Input::TooShort,Input::HoldA,Input::Late,Input::LostInfo}){
      b={};
      resetLogic();
      b.phase=persistent;
      if (persistent==int(Phase::Prepare)) {
        b.pressMask=2;b.firstPress=150;b.pressWidth=150;
      }
      b.input=input;
      // Other bits including SWD auto-feed must not affect the flag.
      b.swd=n==1 ? 0u : n==2 ? 1u : n==3 ? 0xfffffffeu : 0xffffffffu;
      if(input==Input::Late) b.limit=350000;
      const auto outcome=attempt();
      assert(b.reads==1);
      if(input==Input::Info || input==Input::Back || input==Input::RetryAfter ||
         input==Input::Late || input==Input::LostInfo) assert(b.details==1);
      else assert(!b.details);
      assert(b.reports==1u+unsigned(b.details)+unsigned(input==Input::LostInfo));
      if(input==Input::Info || input==Input::LostInfo) assert(b.frames==2);
      if(input==Input::Back || input==Input::RetryAfter || input==Input::Late) assert(b.frames==3);
      if(input==Input::Retry || input==Input::RetryAfter) {
        assert(outcome==Event::Reset && b.writes==1 && b.phase==0 && !b.lit);
      } else if(input==Input::OffInCommit || input==Input::BackOn) {
        assert(b.writes==1 && b.phase==0);
        if(input==Input::BackOn) assert(b.frames==(persistent==int(Phase::Prepare)?1:2));
        assert(outcome==Event::Deadline && b.releases==1 && !b.lit);
      } else {
        assert(outcome==Event::Deadline && b.writes==0 && b.phase==persistent);
        assert(b.shown==Phase(persistent) && !b.lit);
        if (input==Input::Off) assert(b.releases==1);
        if (input==Input::Wake) assert(b.frames==2);
      }
    }
  }
  for(int n=1;n<=10;++n) {
    b={};
    resetLogic();
    b.failed=n;
    b.earlyPanel=n==1;
    b.input=Input::Retry;
    assert(attempt()==Event::Deadline && b.shown==Phase::Fault && b.writes==n);
    assert(b.disconnected==(n==10) && b.radioStopped==(n==10));
  }
  for(auto phase:{Phase::Recover,Phase::Window,Phase::Camp,Phase::Log,Phase::Clear}){
    for(auto input:{Input::None,Input::Retry,Input::RetryAfter}) {
      b={};resetLogic();
      b.phase=int(Phase::Resume);
      b.input=input;
      guardedboot::mark(phase);
      const auto outcome=attempt();
      const bool nested=phase==Phase::Recover || phase==Phase::Window || phase==Phase::Camp;
      assert(b.shown==(nested ? phase : Phase::Resume));
      if(input==Input::None) {
        assert(outcome==Event::Deadline && !b.writes && b.phase==int(Phase::Resume));
      } else {
        assert(outcome==Event::Reset && b.writes==1 && b.phase==0 &&
               guardedboot::trace.get()==Phase::Clear);
      }
    }
  }
  live::run(Phase::Clear);
  for(auto phase:{Phase::Recover,Phase::Window,Phase::Beacon,Phase::Reopen,Phase::Log,Phase::Reserve,Phase::Camp}){
    for(auto input:{Input::None,Input::Held,Input::Off,Input::Wake,Input::Info,
                    Input::LostDisplay,Input::Retry,Input::RetryAfter}) {
      b={};
      resetLogic();
      guardedboot::inspect(false);
      live::run(phase);
      assert(!b.opens && !b.writes && !b.reads);
      resetLogic();
      b.input=input;
      const auto outcome=attempt();
      assert(b.reads==1 && !b.writes && b.opens==1 && b.shown==phase);
      if(input==Input::Retry || input==Input::RetryAfter) {
        assert(outcome==Event::Reset && guardedboot::trace.get()==Phase::Clear);
      } else {
        assert(outcome==Event::Deadline && guardedboot::trace.get()==phase);
      }
    }
    // A real deep-sleep wake must not be mistaken for an interrupted operation.
    guardedboot::mark(phase);
    resetLogic();
    b={};
    guardedboot::inspect(false);
    assert(!b.opens && !b.writes && guardedboot::trace.get()==Phase::Clear);
    // Persistent evidence takes priority even when RTC is intact.
    guardedboot::mark(phase);
    resetLogic();
    b={};
    b.phase=int(Phase::Mount);
    b.input=Input::Retry;
    assert(attempt()==Event::Reset && b.shown==Phase::Mount);
    assert(b.writes==1 && b.phase==0 && guardedboot::trace.get()==Phase::Clear);
    // A record from a different namespace can never authorize an NVS write.
    guardedboot::mark(phase);
    resetLogic();
    b={};
    b.phase=int(phase);
    b.earlyPanel=true;
    b.input=Input::Retry;
    assert(attempt()==Event::Deadline && b.shown==Phase::Fault && !b.writes);
  }
  puts("PASS cold/warm startup, 9 cuts, 3 SPI pin interruptions, 153 input and power cases, 10 failed commits, 77 RTC cases and 15 nested records, 10 NVS startup faults");
}
