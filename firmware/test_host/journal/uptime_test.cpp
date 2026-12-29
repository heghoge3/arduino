#include "fixture.h"
int main() {
  sleep_power::Cycle radio{1000000,0,false};
  assert(radio.logElapsedMs(1130000,true)==130);
  assert(!radio.elapsedMs(1130000) && !radio.logElapsedMs(1130000,false));
  assert(!radio.logElapsedMs(999999,true) && !radio.logElapsedMs(12000000,true));
  sleep_power::Cycle timed{1000000,60000,true};
  assert(timed.logElapsedMs(61123000,false)==60123);
  assert(timed.elapsedMs(61123000)==60000);
  assert(!timed.logElapsedMs(72000000,false));
  dlog::begin(0);
  awakeUs=3400000;
  dlog::beforeSleep();
  why=ESP_RST_DEEPSLEEP;
  awakeUs=300000;
  sleep_power::Cycle sleep{10000000,3600000,false};
  dlog::begin(sleep.logElapsedMs(12300000,false));
  printf("After 3.4 s awake, 2.3 s of a 1 h sleep and 0.3 s awake: %u s\n",dlog::uptimeS());
  assert(dlog::uptimeS()==6);
  uint64_t expectedUs=5700000;
  for(unsigned i=0;i<100000;++i) {
    awakeUs=100000+i%500000;
    expectedUs+=awakeUs;
    assert(dlog::uptimeS()==expectedUs/1000000);
    dlog::beforeSleep();
    const auto ms=sleep.elapsedMs(10000000+uint64_t(i%60001)*1000);
    expectedUs+=uint64_t(ms)*1000;
    awakeUs=0;
    dlog::begin(ms);
    assert(dlog::uptimeS()==expectedUs/1000000);
  }
  // Micros from esp_timer are wider than Arduino millis().
  awakeUs=(int64_t(UINT32_MAX)+1500)*1000;
  assert(dlog::uptimeS()==(expectedUs+awakeUs)/1000000);
  // An unrelated reset never credits a timer that was only planned.
  why=ESP_RST_POWERON;
  awakeUs=1000;
  dlog::begin(3600000);
  assert(!dlog::uptimeS());
  puts("PASS: actual sleep, 100000 early wake cycles, millis wrap and power reset");
}
