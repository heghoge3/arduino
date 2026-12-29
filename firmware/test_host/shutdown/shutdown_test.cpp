#include "power_off.h"
#include <cassert>
#include <cstdio>
namespace {
struct State {
  unsigned fail=0, saves=0, pauses=0, cuts=0, polls=0, reconnects=0;
  bool on=false, sensors=true, screen=true;
} state;
struct { bool recording; } P;
struct { bool gpsOn; } N;
bool g_sliderQuiesced,g_sliderHoldReleased;
poweroff::Slider g_sliderOff;
struct { void cancel() {} } g_archive;
struct { bool active; } g_sync,g_syncWait[2];
struct { void flush() {} void println(const char*) {} } Serial;
void console() {}
void delay(uint32_t) {}
int makeBeacon() { return 0; }
namespace compassusb { void stop() {} }
namespace powergate {
bool sliderProfile() { return true; }
bool switchOn() { return state.on; }
void restoreSliderHold() {}
bool releaseSliderHold() { ++state.cuts; return true; }
}
namespace radio {
void openWindow(int,bool) { ++state.reconnects; }
bool popCommand(uint8_t*,size_t&) { return false; }
void disconnect() {}
void shutdown() {}
}
namespace gps { void power(bool enabled) { N.gpsOn=enabled; } }
namespace sensors {
[[maybe_unused]] void pauseMeasurements() { ++state.pauses; state.sensors=false; }
}
namespace ota { poweroff::OtaPhase offPhase() { return poweroff::OtaPhase::Receiving; } }
namespace ui {
bool screenActive() { return state.screen; }
void stopSound() {}
void splash(const char*) { state.screen=true; }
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
  bool flushLogs() { return state.fail!=4; }
};
#include "slider.inc"

void run(unsigned fault,bool wrap) {
  const uint32_t start=wrap?UINT32_MAX-40:10;
  state=State{};
  state.fail=fault;
  P.recording=N.gpsOn=true;
  g_sliderQuiesced=g_sliderHoldReleased=false;
  g_sliderOff=poweroff::Slider{};
  g_sliderOff.begin(true,start);
  assert(!serviceSliderOff(start+1));
  assert(!serviceSliderOff(start+50));
  assert(P.recording && state.sensors && !state.pauses);
  for(unsigned i=0;i<12000;++i) {
    assert(serviceSliderOff(start+51+5*i));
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
    assert(g_sliderHoldReleased && state.cuts==1 && !state.pauses);
    state.on=true;
    assert(serviceSliderOff(start+61000));
    assert(!serviceSliderOff(start+61100));
    assert(state.reconnects==1 && !P.recording);
  }
}
}
int main() {
  for(unsigned f=0;f<=4;++f) {
    run(f,false);
    run(f,true);
  }
  puts("PASS: 10 OFF sequences, 120000 service calls including failure, wake and millis wrap");
}
