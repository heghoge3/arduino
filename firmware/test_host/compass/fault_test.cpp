#include "fixture.h"
namespace {
void lostAccelerometer(bool usb) {
  nowMs=UINT32_MAX-400;
  if (usb) assert(compassusb::command("compass cal",false));
  else compassusb::openPage(false);
  assert(compassusb::active());
  Wire.field(3000,0,6000);
  sensors::accelOk=false;
  const auto start=millis();
  while (compassusb::active() && millis()-start<1800) sample(1);
  assert(millis()-start>=1500 && millis()-start<1700);
  assert(!compassusb::active() && !Wire.running());
  assert(compassusb::pageView(false).state==compasspage::State::NoAccel);
  assert(!isfinite(compassusb::heading()));
  sensors::accelOk=true;
}
void busOutage(unsigned timeout) {
  compassusb::openPage(false);
  Wire.field(3000,0,6000);
  sample();
  assert(isfinite(compassusb::navigationHeading()));
  Wire.offline=true;
  Wire.timeoutMs=timeout;
  const auto reads=Wire.reads, start=millis();
  sample();
  assert(!isfinite(compassusb::navigationHeading()));
  while (compassusb::active() && millis()-start<2000) sample(1);
  assert(!compassusb::active());
  const auto elapsed=millis()-start;
  assert(elapsed>=1500 && elapsed<1750);
  const auto tries=Wire.reads-reads;
  assert(tries<=15);
  printf("QMC timeout %u ms: attempts=%u, blocked=%u ms, stopped after %u ms\n",
         timeout,tries,tries*timeout,elapsed);
  Wire.offline=false;
  boot();  // A normal wake restores standby after reconnection.
  assert(!Wire.running());
}
}
int main() {
  loadExample();
  boot();
  lostAccelerometer(true);
  lostAccelerometer(false);
  busOutage(0);
  busOutage(50);
  // A transient failure invalidates stale guidance immediately.
  compassusb::openPage(false);
  sample();
  Wire.failRead=Wire.reads+2;
  sample();
  assert(!isfinite(compassusb::heading()) && compassusb::active());
  sample(119);
  assert(!isfinite(compassusb::heading()));
  sample(1);
  assert(isfinite(compassusb::heading()));
  const auto reads=Wire.reads;
  for (int i=0;i<1000;++i) sample(1);
  assert(Wire.reads-reads==50);
  compassusb::closePage();
  sensors::present.mpu=sensors::accelOk=false;
  assert(compassusb::command("compass",false));
  for (int i=0;i<19999;++i) sample(1);
  assert(compassusb::active() && Wire.running() && !isfinite(compassusb::heading()));
  sample(1);
  assert(!compassusb::active() && !Wire.running());
  puts("PASS compass faults: USB and LCD, abort impossible calibration, raw preview and healthy 25 Hz preserved");
}
