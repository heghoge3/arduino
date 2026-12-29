#include "fixture.h"
int main() {
  loadExample();
  boot();
  compassusb::openPage(true);
  assert(!compassusb::active());
  compassusb::openPage(false);
  assert(compassusb::active() && Wire.running());
  assert(compassusb::command("compass cal",false));
  assert(!compassusb::calibrating());
  Wire.field(3000,0,6000);
  sample();
  assert(fabsf(compassusb::heading())<.01f);
  assert(compassusb::pageView(false).state==compasspage::State::Bearing);
  sample(59960);
  assert(!compassusb::active() && !Wire.running());
  assert(compassusb::command("compass",false));
  compassusb::openPage(false);
  assert(compassusb::pageView(false).state==compasspage::State::UsbBusy);
  compassusb::closePage();
  assert(compassusb::active() && Wire.running());
  sample(20000);
  assert(!compassusb::active() && !Wire.running());
  assert(flash.writes.empty());
  puts("PASS compass ownership: pause, LCD/USB isolation, timeouts, preview without flash writes");
}
