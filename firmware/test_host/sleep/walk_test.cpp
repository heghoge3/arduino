#include "machine.h"

using campsleep::Action;
constexpr int ESP_BT_CONTROLLER_STATUS_IDLE=0, GPIO_INTR_LOW_LEVEL=1;
constexpr int ESP_SLEEP_WAKEUP_GPIO=7, ESP_ERR_SLEEP_REJECT=8, ESP_ERR_SLEEP_TOO_SHORT_SLEEP_DURATION=9;
bool gpioWake=false, lateInput=false;
unsigned gpioMask=0, overrun=0, interruptAt=0;
int hwController=0, errorCode=0;
int esp_bt_controller_get_status() { return hwController; }
namespace backlight { bool sleep() { return true; } }
int gpio_wakeup_enable(int pin,int level) {
  assert(level==GPIO_INTR_LOW_LEVEL);
  gpioMask|=1u<<pin;
  return 0;
}
int gpio_wakeup_disable(int pin) {
  gpioMask&=~(1u<<pin);
  return 0;
}
int esp_sleep_enable_gpio_wakeup() {
  gpioWake=true;
  if (lateInput) board.button=true;
  return 0;
}
int64_t esp_timer_get_time() { return uint64_t(board.ms)*1000; }
int esp_light_sleep_start() {
  assert(!board.started && !board.gps && board.on && !board.button && !board.connected);
  assert(gpioMask==14 && board.timer && gpioWake && board.timerUs<=38000);
  assert(board.timerUs/1000+2+uint32_t(board.ms-g_lastAccelMs)<=40);
  assert(board.timerUs/1000+2+uint32_t(board.ms-g_lastSecondMs)<=1000);
  if (!errorCode) board.ms+=interruptAt ? interruptAt : board.timerUs/1000+overrun;
  return errorCode;
}
#include "nap.inc"

static void prepare() {
  reset();
  gpioMask=overrun=interruptAt=hwController=errorCode=0;
  lateInput=false;
  board.walking=true;
  S.gpsMode=logic::GPS_PULSE;
  g_lastSecondMs=g_lastAccelMs=board.ms;
  g_campMotion.sample(board.ms,0,0,1,false);
  assert(sleepAction(board.ms)==Action::WalkLight);
}

static void vetoes() {
  prepare();
  for (bool* veto : {&board.gps,&board.started,&board.connected,&board.usb,&board.button,
        &board.tone,&board.visible,&board.held,&board.ota,&board.compass,&board.cardBad,
        &g_sync.active,&g_syncWait[0].active,&g_syncWait[1].active,&keyTest,&g_lightFailed}) {
    *veto=true;
    assert(sleepAction(board.ms)==Action::Awake);
    *veto=false;
    assert(sleepAction(board.ms)==Action::WalkLight);
  }
  S.gpsMode=logic::GPS_ALWAYS;
  assert(sleepAction(board.ms)==Action::Awake);
  board.economy=true;
  assert(sleepAction(board.ms)==Action::WalkLight);
  board.gps=true;
  assert(sleepAction(board.ms)==Action::Awake);
  board.gps=false;
  board.on=false;
  assert(sleepAction(board.ms)==Action::Awake);
  board.on=true;
  g_campMotion.reset();
  assert(sleepAction(board.ms)==Action::Awake);
  assert(!board.shutdowns && !board.sleeps);
}

static void model(uint32_t start) {
  prepare();
  // 10 s of GPS per 30 s. No controller initialization, no SD latency.
  // Simulate one millisecond of work per sample. GPIO and timer calls are mocks.
  board.ms=g_lastAccelMs=g_lastSecondMs=start;
  g_campMotion.reset();
  unsigned samples=0, seconds=0;
  while (uint32_t(board.ms-start)<3600000) {
    auto offset=board.ms-start;
    board.gps=offset%30000<10000;
    if (offset%1000==0) { g_lastSecondMs=board.ms; ++seconds; }
    if (offset%40==0) {
      g_lastAccelMs=board.ms;
      g_campMotion.sample(board.ms,0,0,1,(offset%480)==0);
      ++samples;
      ++board.ms;
    }
    const auto action=sleepAction(board.ms);
    g_cadence.select(action,g_campMotion);
    assert(g_cadence.period==40);
    if (board.gps) {
      assert(action==Action::Awake);
      board.ms+=backgroundWaitMs();
    } else {
      assert(action==Action::WalkLight);
      if (!shortNap(true)) board.ms+=2;
      assert(!gpioMask && !board.timer);
    }
  }
  assert(samples==90000 && seconds==3600 && !g_campStats.walkLate);
  assert(!g_campStats.naps && !g_campStats.lightS && g_campStats.walkNaps==60000);
  assert(P.sleptS==2220 && g_campStats.walkS==2220 && !board.sleeps && !board.shutdowns);
  printf("PASS moving model: %u samples, %u ticks, GPS 1200s, light=%us (%u naps)\n",
         samples,seconds,P.sleptS,g_campStats.walkNaps);
}

static void campRecheck() {
  prepare();
  board.walking=false;
  board.pollOnly=true;
  const campsleep::Parked rest={campsleep::LongAfterMs,0,0,1};
  for (unsigned restart=0;restart<60;++restart) {
    g_campMotion.resume(rest,1525);
    assert(sleepAction(board.ms)==Action::Awake); // no post-wake vector yet
    for (unsigned i=0;i<75;++i) {
      if (!(i%25)) g_lastSecondMs=board.ms;
      g_lastAccelMs=board.ms;
      g_campMotion.sample(board.ms,0,0,1,false);
      ++board.ms;
      const auto action=sleepAction(board.ms);
      g_cadence.select(action,g_campMotion);
      assert(action==Action::Light && g_cadence.period==40);
      assert(shortNap(false));
      board.ms+=2;
      assert(board.ms-g_lastAccelMs==40);
    }
    g_campMotion.sample(board.ms,0,0,1,false);
    g_cadence.select(sleepAction(board.ms),g_campMotion);
    assert(g_cadence.period==500);
  }
  assert(g_campStats.recheckNaps==4500 && !g_campStats.walkNaps &&
         g_campStats.lightS==166 && g_campStats.remainderUs==500000);
  for(unsigned scenario=0;scenario<8;++scenario) {
    prepare();
    board.walking=false;
    board.pollOnly=true;
    g_campMotion.resume(rest,scenario==0?5001:1525);
    g_campMotion.sample(board.ms,scenario==1?.10f:0,0,1,scenario==2);
    if (scenario==3) board.started=true;
    if (scenario==4) board.button=true;
    if (scenario==5) board.cardBad=true;
    if (scenario==6) g_campMotion.reset();
    if (scenario==7) {
      overrun=7;
      assert(shortNap(false) && g_campStats.recheckLate==1 && !g_campStats.walkLate);
      g_campMotion.sample(board.ms,0,0,1,false);
    }
    assert(sleepAction(board.ms)==Action::Awake);
  }
  puts("PASS camp model: 60 restarts, 4500 checks at 40ms, 166.5s in short naps and 8 vetoes");
}

int main() {
  campRecheck();
  vetoes();
  model(0);
  // millis wraps; the timer on chip is 64 bit, simulate wrap during a GPS-on interval.
  model(UINT32_MAX-4999);
  prepare();
  lateInput=true;
  assert(!shortNap(true) && !board.timer && !gpioMask && !g_campStats.walkNaps);
  prepare();
  interruptAt=4;
  assert(shortNap(true) && g_campStats.walkRemainderUs==4000 && !g_campStats.walkLate);
  prepare();
  overrun=5;
  assert(shortNap(true) && g_campStats.walkLate==1);
  g_campMotion.sample(board.ms,0,0,1,true);
  assert(sleepAction(board.ms)==Action::Awake);
  prepare();
  hwController=1;
  assert(!shortNap(true) && g_lightFailed);
  prepare();
  errorCode=ESP_ERR_SLEEP_REJECT;
  assert(!shortNap(true) && !g_lightFailed && !board.timer && !gpioMask);
  errorCode=42;
  assert(!shortNap(true) && g_lightFailed && !g_campStats.walkNaps);
  puts("PASS early wake, late button, controller, overrun, error and vetoes");
}
