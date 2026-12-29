#include "fixture.h"
namespace backlight {
bool on(){ return false; }
int settleRemainingMs(){ return 0; }
}
namespace sensors {
const uint8_t ADDR_QMC_P=qmc::Address;
Presence& g_pres=present;
Presence found{};
bool g_softDisplay=false;
struct { bool ready(){ return false; } } g_accel72;
struct { void reset(){} } bme;
unsigned starts=0,mpuStarts=0;
void detect() { g_pres=found; }
void mpuInit() { ++mpuStarts; }
void begin(bool) { ++starts; compassusb::begin(); }
bool probeDisplay() { assert(false); }
#include "rescan.inc"
}
int main() {
  using namespace sensors;
  loadExample();
  present.mpu=present.ina=true;
  compassusb::begin();
  assert(compassusb::checkCode()==1);
  found=present;
  found.compass=true;
  found.compassAddr=ADDR_QMC_P;
  Wire.regs[10]=qmc::Normal50Hz;
  flash.available=false;
  rescan();
  assert(!Wire.running() && compassusb::checkCode()==3);
  assert(!starts && !mpuStarts);
  flash.available=true;
  compassusb::openPage(false);
  assert(compassusb::checkCode()==0);
  Wire.field(3000,0,6000);
  sample();
  assert(isfinite(compassusb::heading()));
  auto reads=Wire.reads;
  for (int i=0;i<60;++i) rescan();
  assert(Wire.reads==reads && Wire.running() && compassusb::active());
  compassusb::closePage();
  found.compassAddr=0x0d;
  rescan();
  assert(compassusb::checkCode()==18);
  found.compassAddr=ADDR_QMC_P;
  loadExample(1200);
  rescan();
  compassusb::openPage(false);
  Wire.field(1200,3000,6000);
  sample();
  assert(fabsf(compassusb::heading()-90)<.01f);
  compassusb::closePage();
  // Simultaneous INA recovery runs begin(false), which includes the compass.
  present.ina=present.compass=false;
  reads=Wire.reads;
  rescan();
  assert(starts==1 && !mpuStarts && Wire.reads==reads+2);
  assert(flash.writes.empty());
  puts("PASS compass rescan: late QMC and NVS, legacy part, INA return, no writes or restarts during active use");
}
