#pragma once
#include "camp_sleep.h"
#include "rtc_snapshot.h"
#include "logic.h"
#include "proto.h"
#include "sleep_power.h"
#include "power_off.h"
#include "charge_counter.h"
#include <cassert>
#include <initializer_list>
#include <cstdio>
#include <cstring>

// ESP, LCD and I2C doubles. The planner, selected wake events and order
// of hardware calls are observed here. No clocks or GPIO are touched.
enum class Fault { None, Hold, Timer, Ext1, Domain, UpA, DownA, UpB, DownB, UpOff, DownOff };
struct Machine {
  Fault fault=Fault::None;
  uint32_t ms=10000, utc=1790000000, sdMs=0, logMs=0;
  bool on=true, button=false, pressOnFlush=false, offOnFlush=false;
  bool paused=false, motion=true, pollOnly=false, cardBad=false;
  bool visible=false, connected=false, started=false, low=false;
  bool walking=false, usb=false, tone=false, held=false, compass=false, ota=false;
  bool gps=false,economy=false;
  bool cardFailsOnFlush=false, linkPending=false, linkOnFlush=false;
  bool timer=false, ext1=false, ext0=false;
  uint64_t timerUs=0, ext1Mask=0;
  unsigned lostPoints=0, lostMarks=0;
  unsigned attempts=0, sleeps=0, shutdowns=0, errors=0, triggers=0;
} board;
struct Motion {
  enum Fault { None,Arm,Init,Direction,PullUp,PullDown,Stuck,Movement,Ext0 } fault=None;
  bool press=false,off=false,connect=false,pending=false;
  unsigned attempts=0,stops=0,suspended=0;
  uint32_t setupMs=0;
} motion;
using gpio_num_t=int;
using esp_err_t=int;
constexpr int PIN_BTN_A=1,PIN_BTN_B=2,PIN_POWER_SWITCH=3,PIN_MPU_INT=4;
constexpr int ESP_OK=0, ESP_EXT1_WAKEUP_ANY_LOW=1, ESP_PD_DOMAIN_RTC_PERIPH=2;
constexpr int ESP_PD_OPTION_ON=3, ESP_SLEEP_WAKEUP_TIMER=4;
constexpr int ESP_SLEEP_WAKEUP_EXT1=5, ESP_SLEEP_WAKEUP_EXT0=6;
constexpr int RTC_GPIO_MODE_INPUT_ONLY=1, INPUT_PULLDOWN=2;
constexpr bool POWER_SLIDER=true, POWER_SLIDER_BENCH=false;
constexpr unsigned SD_FLUSH_S=600;
#define LOGE(...) (++board.errors)
#define LOGW(...) (++board.errors)
#define LOGD(...) ((void)0)
#define LOGI(...) ((void)0)
struct { void flush() {} } Serial;
uint32_t millis() { return board.ms; }
uint64_t esp_rtc_get_time_us() { return uint64_t(board.ms)*1000; }
int digitalRead(int) { return !board.button; }
void pinMode(int,int) {}
int rtc_gpio_init(int) { return motion.fault==Motion::Init; }
int rtc_gpio_set_direction(int,int) { return motion.fault==Motion::Direction; }
int rtc_gpio_get_level(int) { return motion.fault==Motion::Stuck || motion.fault==Motion::Movement; }
void rtc_gpio_deinit(int) {}
int rtc_gpio_pullup_dis(int) { return motion.fault==Motion::PullUp; }
int rtc_gpio_pulldown_en(int) { return motion.fault==Motion::PullDown; }
int rtc_gpio_pullup_en(int pin) {
  return board.fault==(pin==PIN_BTN_A?Fault::UpA:pin==PIN_BTN_B?Fault::UpB:Fault::UpOff);
}
int rtc_gpio_pulldown_dis(int pin) {
  return board.fault==(pin==PIN_BTN_A?Fault::DownA:pin==PIN_BTN_B?Fault::DownB:Fault::DownOff);
}
int esp_sleep_enable_timer_wakeup(uint64_t us) {
  board.timerUs=us;
  board.timer=board.fault!=Fault::Timer;
  return !board.timer;
}
int esp_sleep_enable_ext1_wakeup(uint64_t mask,int level) {
  assert(level==ESP_EXT1_WAKEUP_ANY_LOW);
  board.ext1Mask=mask;
  board.ext1=board.fault!=Fault::Ext1;
  return !board.ext1;
}
int esp_sleep_enable_ext0_wakeup(int pin,int level) {
  assert(pin==PIN_MPU_INT && level==1);
  if (motion.fault==Motion::Ext0) return -1;
  board.ext0=true;
  return ESP_OK;
}
int esp_sleep_pd_config(int,int) { return board.fault==Fault::Domain; }
void esp_sleep_disable_wakeup_source(int source) {
  if (source==ESP_SLEEP_WAKEUP_TIMER) board.timer=false;
  if (source==ESP_SLEEP_WAKEUP_EXT1) board.ext1=false;
  if (source==ESP_SLEEP_WAKEUP_EXT0) board.ext0=false;
}
void esp_deep_sleep_start() {
  assert(board.timer && board.ext1 && board.ext1Mask==14);
  ++board.sleeps;
}

struct Persist {
  struct {
    logic::Power state() const { return board.low ? logic::CRITICAL : board.economy ?
        logic::ECONOMY : board.walking ? logic::MOVING : logic::CAMP; }
    bool low() const { return board.low || board.economy; }
    bool critical() const { return board.low; }
    bool moving() const { return board.walking; }
    uint16_t beaconIntervalS(uint16_t s) const { return s; }
  } power;
  logic::Alerts alerts;
  struct { bool recentPeak(uint32_t) const { return false; } } stepDet;
  struct { float observe(float,uint32_t,bool,bool,float,int) const { return 0; } } dischargeAverage;
  unsigned campN=0;
  bool measurementGapPending=false, gpsBreakPending=false;
  struct { bool broken=false; void breakGeometry() { broken=true; } } distance;
  uint8_t campBuf[1][1]{};
  uint32_t lastFlushAt=0,hikeStart=123,nextLogAt=0,nextBeaconAt=0,sleptS=0;
  bool recording=true,altitudeQuietSleep=false;
  float usedMah=0;
} P;
uint8_t g_rtcBlob[sizeof(P)];
uint32_t g_rtcStateCrc=0;
// The dedicated snapshot suite checks the CRC. Here we verify sleep ordering.
inline uint32_t esp_rom_crc32_le(uint32_t, const uint8_t*, uint32_t size) {
  assert(size==sizeof(P)); return 1;
}
battery::ChargeCounter g_charge{};
struct { uint32_t now; struct {
  bool batteryKnown() const { return true; }
  float voltage=3.8f,currentMa=10; uint8_t pct=60;
} pwr; logic::PowerLogic::Rest rest; } N;
struct { uint16_t beaconS=60; uint8_t gpsMode=logic::GPS_ALWAYS; } S;
hike::State H;
poweroff::Slider g_sliderOff;
bool g_lightFailed=false,keyTest=false,g_parkingRadio=false;
bool g_firstPowerTick=true,g_sampleWithRadio=false;
campsleep::AwakeTimer g_awake,g_motionGrace;
bool g_motionRetried=false;
campsleep::Motion g_campMotion;
campsleep::Cadence g_cadence;
campsleep::Stats g_campStats{};
campsleep::Parked g_parkedMotion{};
sleep_power::Cycle g_deepCycle{};
uint64_t g_parkSampleUs=0;
uint8_t g_parkedWalk=0;
uint32_t g_lastAccelMs=0,g_lastSecondMs=0;
struct Sync { bool active=false; } g_sync,g_syncWait[2];
struct { bool active() const { return false; } } g_archive;
namespace motionprobe { enum class Result { None }; constexpr int SleepSeconds=12; }
namespace sensors {
struct Test {
  bool sleeping() const { return false; }
  bool ready() const { return board.pollOnly; }
  bool needsPolling(bool,bool) const { return board.pollOnly; }
  bool mpu=true;
};
Test trial() { return {}; }
Test presence() { return {}; }
Test accel72() { return {}; }
bool armMotion(bool sensitive) {
  assert(sensitive && !board.pollOnly);
  ++motion.attempts;
  board.ms+=motion.setupMs;
  if (motion.press) board.button=true;
  if (motion.off) board.on=false;
  if (motion.connect) board.connected=true;
  if (motion.pending) board.linkPending=true;
  return board.motion && motion.fault!=Motion::Arm;
}
bool clearMotion() { ++motion.stops; return motion.fault==Motion::Movement; }
void prepareSleep() { ++motion.suspended; }
bool trialPrepareSleep(uint64_t) { return true; }
bool triggerSleepPower() { ++board.triggers; return true; }
}
namespace radio {
enum class State { OFF, ACTIVE };
State state() { return board.connected?State::ACTIVE:State::OFF; }
bool started() { return board.started; }
bool idleForSleep() { return state()==State::OFF && !board.linkPending; }
bool settledForSleep(uint32_t) { return idleForSleep(); }
void shutdown() { ++board.shutdowns; }
}
namespace ui {
bool busy() { return board.tone; }
bool screenActive() { return board.visible; }
bool anyHeld() { return board.held; }
void sleep() {}
}
namespace gps { bool isOn() { return board.gps; } void power(bool on) { board.gps=on; } }
namespace compassusb { bool active() { return board.compass; } }
namespace clockx { uint32_t now() { return board.utc; } }
namespace ota { bool exclusive() { return board.ota; } }
namespace powergate {
bool switchOn() { return board.on; }
bool sliderProfile() { return true; }
uint64_t sliderWakeMask() { return 1ULL<<PIN_POWER_SWITCH; }
bool retainForSleep() { ++board.attempts; return board.fault!=Fault::Hold; }
}
namespace HWCDC { bool isPlugged() { return board.usb; } }
namespace backlight { bool on() { return false; } }
namespace logbuf { constexpr unsigned RING_N=40; }
namespace dlog { unsigned pending() { return board.logMs?32:0; } void beforeSleep() {} }
bool g_storageReady=false;
namespace storage {
uint32_t hikeStart() { return 123; }
struct Tail { uint32_t points, marks; };
Tail volatileTail(const uint8_t*) { return {board.lostPoints,board.lostMarks}; }
}
bool sdFault() { return board.cardBad; }
bool measurementsPaused() { return board.paused; }
bool altitudeMpuQuiet(uint32_t) { return true; }
motionprobe::Result probeAllowed() { return motionprobe::Result::None; }
void flushCamp() {
  P.campN=0;
  board.cardBad|=board.cardFailsOnFlush;
  board.ms+=board.sdMs;
  board.button=board.pressOnFlush;
  board.on=!board.offOnFlush;
}
void flushLog() { board.linkPending|=board.linkOnFlush; board.cardBad|=board.cardFailsOnFlush; board.ms+=board.logMs; }
#include "handlers.inc"

void reset() {
  board=Machine{};
  motion=Motion{};
  g_motionRetried=false;
  g_motionGrace={};
  H.phase=hike::ACTIVE;
  P=Persist{};
  P.nextLogAt=board.utc+15;
  P.nextBeaconAt=board.utc+60;
  S.beaconS=60;
  S.gpsMode=logic::GPS_ALWAYS;
  g_awake={};
  g_lightFailed=false;
  g_campStats={};
  g_deepCycle={};
  g_campMotion={};
  g_cadence={};
  g_sliderOff=poweroff::Slider{};
}
