#include "fixture.h"
namespace {
void parked() {
  assert(!compassusb::active() && !Wire.running() && !sensors::compassStandbyPending);
  const auto traffic=Wire.writes+Wire.reads;
  for (int i=0;i<60000;++i) {
    sample(1);
    compassusb::stop();
  }
  assert(traffic==Wire.writes+Wire.reads);
}
void retry(unsigned read,unsigned write,bool paused) {
  compassusb::openPage(false);
  assert(Wire.running());
  nowMs=UINT32_MAX-120;
  Wire.failRead=Wire.reads+read;
  Wire.failWrite=Wire.writes+write;
  compassusb::closePage();
  assert(!compassusb::active() && sensors::compassStandbyPending);
  assert(!isfinite(compassusb::heading()));
  const auto reads=Wire.reads;
  for (int i=1;i<=249;++i) {
    ++nowMs;
    if (paused) compassusb::stop();
    else compassusb::poll(0,false);
  }
  assert(reads==Wire.reads);
  ++nowMs;
  if (paused) compassusb::stop();
  else compassusb::poll(0,false);
  parked();
}
}
int main() {
  // A paused wake does not reinitialize any sensor. RTC retained the
  // previous failed stop while ordinary session state was cleared.
  sensors::compassStandbyPending=true;
  Wire.regs[10]=qmc::Normal50Hz;
  compassusb::stop();
  parked();
  boot();
  for (bool paused:{true,false}) {
    for (unsigned fail:{1,2,3}) retry(fail,0,paused);
    retry(0,1,paused);
  }
  // An unrelated chip at the same address must receive no writes.
  compassusb::openPage(false);
  Wire.regs[0]=0x81;
  compassusb::stop();
  const auto start=Wire.reads;
  for (int i=0;i<60000;++i) sample(1);
  assert(Wire.reads-start==4 && !Wire.unauthorized);
  Wire.regs[0]=qmc::ChipId;
  sample(30000);
  parked();

  // Disconnect immediately after setting 50 Hz, before config readback.
  Wire.dropAt=Wire.reads+4;
  compassusb::openPage(false);
  assert(!compassusb::active() && Wire.running() && Wire.offline);
  Wire.offline=false;
  sample(250);
  parked();

  // A new USB session owns the chip and cancels pending shutdown.
  compassusb::openPage(false);
  Wire.offline=true;
  compassusb::stop();
  Wire.offline=false;
  assert(compassusb::command("compass",false));
  Wire.field(3000,0,6000);
  sample(500);
  assert(compassusb::active() && Wire.running() && !sensors::compassStandbyPending);
  compassusb::stop();
  parked();

  // An unreadable mode at boot is retried once the bus is back.
  Wire.regs[10]=qmc::Normal50Hz;
  Wire.offline=true;
  boot();
  Wire.offline=false;
  sample(250);
  parked();
  puts("PASS compass standby: paused wake, 8 lost transactions, rollover, wrong ID, restart, no idle traffic");
}
