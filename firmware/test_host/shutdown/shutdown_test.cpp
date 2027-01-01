#include "power_off.h"
#include "../../src/gps_override.h"
#include <cassert>
#include <cstdio>
#include <cstring>
#include <initializer_list>
namespace {
struct State {
  unsigned errorOn=0;
  unsigned fail=0, saves=0, pauses=0, cuts=0, polls=0, reconnects=0;
  bool pending=false;
  unsigned restarts=0, reads=0, resets=0;
  uint32_t ms=0, saveMs=0;
  bool flip=false;
  bool probing=false;
  uint32_t powerAt=0, lowFor=0;
  bool on=false, sensors=true, screen=true;
} state;
struct {
  bool recording;
  unsigned campN=1, hikeStart=100;
  struct { void interrupt() { ++state.resets; } } batteryLevel;
} P;
struct { bool gpsOn; uint32_t now; } N;
struct { bool pending() const { return state.pending; } } g_sdError;
bool g_incompleteRestore=false;
struct { unsigned id=100; uint8_t phase=hike::ACTIVE; } H;
[[maybe_unused]] uint32_t g_lastSecondMs, g_lastEnvMs;
[[maybe_unused]] uint32_t millis() { return state.ms; }
[[maybe_unused]] bool measurementsPaused() { return !P.recording; }
[[maybe_unused]] void readEnvAndPower() {
  assert(state.sensors && !P.recording && !N.gpsOn && N.now==123);
  ++state.reads;
}
namespace clockx { [[maybe_unused]] uint32_t now() { return 123; } }
bool g_sliderQuiesced,g_sliderHoldReleased;
poweroff::Slider g_sliderOff;
struct { void cancel() {} } g_archive;
struct { bool active; } g_sync,g_syncWait[2];
struct { void flush() {} void println(const char*) {} } Serial;
GpsOverride g_consoleGps;
void console() { assert(!g_consoleGps.wanted(false,false,1)); }
void delay(uint32_t ms) {
  if(state.probing) {
    state.ms+=ms;
    state.on=uint32_t(state.ms-state.powerAt)>=state.lowFor;
    assert(uint32_t(state.ms-state.powerAt)<=poweroff::Slider::DEBOUNCE_MS);
  }
}
int makeBeacon() { return 0; }
namespace compassusb { void stop() {} }
namespace powergate {
bool sliderProfile() { return true; }
bool switchOn() { return state.on; }
void restoreSliderHold() {}
bool releaseSliderHold() { if(state.on) return false;
  assert(state.pauses==0 || state.cuts || state.saves>1); ++state.cuts; return true; }
}
namespace radio {
void openWindow(int,bool) { ++state.reconnects; }
bool popCommand(uint8_t*,size_t&) { return false; }
void disconnect() {}
void shutdown() {}
}
namespace gps { void power(bool enabled) { N.gpsOn=enabled; } }
namespace sensors {
[[maybe_unused]] void begin(bool cold) {
  assert(!cold && !state.sensors);
  ++state.restarts;
  state.sensors=true;
}
[[maybe_unused]] void pauseMeasurements() { ++state.pauses; state.sensors=false; }
}
namespace ota { poweroff::OtaPhase offPhase() { return poweroff::OtaPhase::Receiving; } }
namespace ui {
bool screenActive() { return state.screen; }
void stopSound() {}
void splash(const char* line) {
  state.screen=true;
  if (state.on && !std::strcmp(line,"Ошибка сохранения")) ++state.errorOn;
}
void sleep() { state.screen=false; }
void poll(bool blocked) {
  assert(blocked);
  if (++state.polls==3000) state.screen=false;
  if (state.polls==6000) state.screen=true; // simulated press, no action
}
}
struct SliderSaveActions {
  bool abortInactive() { ++state.saves; return state.fail!=1; }
  bool saveData() { P.recording=false; gps::power(false); return state.fail!=2; }
  bool saveSession() { return state.fail!=3; }
  bool flushLogs() {
    state.ms+=state.saveMs;
    if(state.flip) state.on=true; // raw switch changes during the save
    return state.fail!=4;
  }
};
#include "slider.inc"

void firstSample(uint32_t base, uint32_t low, bool staysOff) {
  state={};
  state.ms=state.powerAt=base;
  state.probing=true;
  state.lowFor=low;
  state.on=!low;
  P.recording=N.gpsOn=true;
  g_sliderQuiesced=g_sliderHoldReleased=false;
  g_sliderOff=poweroff::Slider{};
  startSlider();
  state.probing=false;
  // ON must add no delay on normal timer wakes. The final sample must
  // still be low after a complete debounce window to latch an OFF.
  const bool confirmed=low>poweroff::Slider::DEBOUNCE_MS;
  const uint32_t elapsed=state.ms-base;
  state.on=!staysOff;
  for (unsigned t=0;t<90;++t) {
    state.ms=base+1000+t;
    serviceSliderOff(state.ms);
  }
  assert(P.recording==!confirmed);
  assert(elapsed==(confirmed?poweroff::Slider::DEBOUNCE_MS:low));
  assert(state.saves==unsigned(confirmed));
  assert(state.cuts==unsigned(staysOff));
  assert(state.reconnects==unsigned(confirmed&&!staysOff));
}

void run(unsigned fault,bool wrap) {
  const uint32_t start=wrap?UINT32_MAX-40:10;
  state=State{};
  state.fail=fault;
  g_consoleGps.set(true,0);
  P.recording=N.gpsOn=true;
  g_sliderQuiesced=g_sliderHoldReleased=false;
  g_sliderOff=poweroff::Slider{};
  g_sliderOff.begin(true,start);
  assert(!serviceSliderOff(start+1));
  assert(!serviceSliderOff(start+50));
  assert(P.recording && state.sensors && !state.pauses);
  for(unsigned i=0;i<12000;++i) {
    state.ms=start+51+5*i;
    assert(serviceSliderOff(state.ms));
    if(!fault && i<20) assert(!state.pauses && state.cuts==1);
    if(!fault && i==20) assert(state.pauses==1 && !state.sensors);
    if(i==3001) assert(!state.screen);
    if(i==6001 && fault) assert(state.screen);
  }
  assert(!P.recording && state.saves==1);
  if(fault) {
    assert(!g_sliderHoldReleased && !state.cuts && g_sliderOff.state()==poweroff::State::Failed);
    assert(state.pauses==1 && !state.sensors && !N.gpsOn && state.polls==12000);
    state.on=true;
    assert(serviceSliderOff(start+61000));
    assert(serviceSliderOff(start+61100));
    assert(!state.cuts && !state.reconnects && !P.recording && state.pauses==1);
  } else {
    assert(g_sliderHoldReleased && state.cuts==1 && state.pauses==1 && !state.sensors);
    state.on=true;
    assert(serviceSliderOff(start+61000));
    assert(!serviceSliderOff(start+61100));
    assert(state.reconnects==1 && !P.recording);
    assert(state.restarts==1 && state.sensors && state.reads==1 && state.resets==1);
  }
}

void failedReturn(bool paused,unsigned fault,bool wrap) {
  const uint32_t start=wrap?UINT32_MAX-75:10;
  state=State{};
  state.fail=fault;
  state.screen=false;
  state.sensors=P.recording=N.gpsOn=!paused;
  g_sliderQuiesced=g_sliderHoldReleased=false;
  g_sliderOff=poweroff::Slider{};
  g_sliderOff.begin(false,start);
  auto poll=[](uint32_t t){state.ms=t; return serviceSliderOff(t);};
  assert(poll(start));
  assert(state.saves==1 && !state.errorOn && !P.recording);
  state.on=true; assert(poll(start+10)); assert(poll(start+59));
  state.on=false; assert(poll(start+60)); // bounce, no stable ON
  assert(!state.errorOn);
  state.on=true;
  assert(poll(start+70)); assert(poll(start+119)); assert(!state.errorOn);
  assert(poll(start+120)==bool(fault));
  assert(state.errorOn==unsigned(bool(fault)));
  assert(poll(start+900)==bool(fault));
  assert(!P.recording && state.saves==1 && state.errorOn==unsigned(bool(fault)));
  assert(state.cuts==(fault?0u:2u)); // raw OFF after a bounce releases HOLD again
  assert(state.reconnects==(fault?0u:1u));
}

void retryAfterFailedPoint(unsigned fault,unsigned reason,bool repeatFault,bool wrap) {
  state=State{};
  state.fail=fault;
  state.pending=reason!=1;
  P.recording=N.gpsOn=true;
  P.campN=reason==2?0:1;
  H.id=reason==3?123:100;
  H.phase=reason==4?hike::RECOVERY:hike::ACTIVE;
  g_incompleteRestore=reason==5;
  g_sliderQuiesced=g_sliderHoldReleased=false;
  g_sliderOff=poweroff::Slider{};
  const uint32_t base=wrap?UINT32_MAX-249:30;
  g_sliderOff.begin(false,base);
  auto poll=[&](uint32_t t,bool on) {
    state.on=on; state.ms=base+t; return serviceSliderOff(state.ms);
  };
  assert(poll(0,false) && !state.cuts && !state.sensors);
  assert(poll(20,true) && poll(69,true) && poll(70,false)); // bounce
  assert(poll(121,false) && state.saves==1);
  assert(poll(160,true) && poll(210,true) && poll(211,true));
  assert(state.saves==1 && !P.recording && !state.cuts && !state.reconnects);
  state.fail=repeatFault?2u:0u;
  assert(poll(220,false) && poll(269,false) && state.saves==1);
  assert(poll(270,false));
  const bool eligible = fault==2 && !reason;
  assert(state.saves==(eligible?2u:1u));
  assert(poll(10000,false) && !state.reconnects && !P.recording);
  assert(state.saves==(eligible?2u:1u)); // no automatic loop
  const bool saved=eligible&&!repeatFault;
  assert(state.cuts==unsigned(saved));
  assert(poll(10001,true) && poll(10051,true)==!saved);
  assert(state.restarts==unsigned(saved) && state.reconnects==unsigned(saved));
  assert(!P.recording && state.sensors==saved);
  g_incompleteRestore=false;
  H.id=P.hikeStart;
  H.phase=hike::ACTIVE;
  P.campN=1;
}
void backfeed(bool paused,bool flip,bool bounce) {
  state=State{};
  state.flip=flip;
  state.sensors=P.recording=N.gpsOn=!paused;
  state.saveMs=1300;
  g_sliderQuiesced=g_sliderHoldReleased=false;
  g_sliderOff=poweroff::Slider{};
  g_sliderOff.begin(false,UINT32_MAX-1350);
  auto poll=[](uint32_t t) { state.ms=t; return serviceSliderOff(t); };
  assert(poll(UINT32_MAX-1350)); // large synchronous save, then 50 ms to wrap
  assert(!state.pauses && !P.recording && !N.gpsOn);
  assert(state.cuts==(flip?0u:1u));
  const uint32_t released=state.ms;
  if(bounce) {
    state.on=true;
    assert(poll(released+10));
    assert(!g_sliderHoldReleased);
    state.on=false;
    assert(poll(released+30));
    assert(g_sliderHoldReleased);
  }
  const bool longOff=!flip || bounce;
  if(longOff) {
    assert(poll(released+99) && !state.pauses);
    assert(poll(released+100) && !state.sensors);
    assert(poll(released+3600000) && !state.sensors);
    assert(state.pauses==(paused?0u:1u));
    state.on=true;
  }
  const uint32_t t=released+(longOff?3600005:5);
  assert(poll(t));
  assert(poll(t+49));
  assert(!state.restarts && !state.reads && !state.reconnects);
  assert(!poll(t+50));
  assert(g_lastEnvMs==t+50 && g_lastSecondMs==t+50);
  assert(!poll(t+200));
  assert(state.reconnects==1 && !P.recording && state.reads==1 && state.resets==1);
  assert(state.sensors && state.restarts==unsigned(paused || longOff));
}
}
int main() {
  for(uint32_t base:{0u,UINT32_MAX-23}) {
    for(uint32_t low=0;low<=300;++low) firstSample(base,low,false);
    firstSample(base,UINT32_MAX,true);
  }
  puts("PASS: 604 boot samples, ON without delay, transient OFF ignored, confirmed OFF latched");
  for(unsigned fault=1;fault<=4;++fault) for(unsigned reason=0;reason<6;++reason)
    for(bool repeat:{false,true}) for(bool wrap:{false,true})
      retryAfterFailedPoint(fault,reason,repeat,wrap);
  puts("PASS: 96 manual OFF retry cases, including no cut on persistent faults and no automatic retry");
  for(unsigned i=0;i<8;i++) backfeed(i&1,i&2,i&4);
  for(unsigned f=0;f<=4;++f) {
    for (bool paused : {false,true}) for (bool wrap : {false,true}) failedReturn(paused,f,wrap);
    run(f,false);
    run(f,true);
  }
  puts("PASS: 38 OFF sequences, including 120000 polls, USB, pause, slow save, ON bounce and millis wrap");
}
