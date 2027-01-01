#include "sensors.h"
#include "ina_restore.h"
#include <cassert>
#include <cmath>
#include <cstdio>

namespace {
using sensors::Power;
constexpr uint8_t ADDR_INA=0x40, INA219_REG_CONFIG=0, INA219_REG_SHUNTVOLTAGE=1,
                  INA219_REG_BUSVOLTAGE=2;
constexpr uint16_t INA219_CONFIG_BVOLTAGERANGE_16V=0, INA219_CONFIG_GAIN_1_40MV=0,
    INA219_CONFIG_BADCRES_12BIT=0x180, INA219_CONFIG_SADCRES_12BIT_1S_532US=0x18,
    INA219_CONFIG_SADCRES_12BIT_128S_69MS=0x78, INA219_CONFIG_MODE_SANDBVOLT_CONTINUOUS=7,
    INA219_CONFIG_MODE_SANDBVOLT_TRIGGERED=3;
constexpr unsigned BATT_RISE_STEP_S=180;
uint32_t elapsed=0;
namespace clockx { uint32_t uptimeS(){return elapsed/1000;} }
namespace HWCDC { bool host=false; bool isPlugged(){return host;} }
#define LOGW(...) ((void)0)
uint32_t millis(){return elapsed;}
void delay(unsigned n){elapsed+=n;}
bool averaging=false;
struct {bool ina=true;} g_pres;
struct {
  bool ok=true;
  unsigned attempts=0;
  bool success()const{return ok;}
  void setCalibration_16V_400mA(){++attempts;}
} ina;
struct MockBus {
  enum Fault { None, RejectRegister, Nack, Short, NoHigh, NoLow } fault=None;
  uint16_t data[3]={};
  unsigned n=0, pos=0, reads=0, writes=0, rejectAt=99, faultReg=99;
  uint8_t tx[3]={};
  bool busy=false, ignoreWrites=false, writeNack=false, late=false;
  void beginTransmission(uint8_t addr) {
    assert(!busy && addr==ADDR_INA);
    n=0;
    busy=true;
  }
  int write(uint8_t x) {
    assert(busy && n<3);
    if (n==rejectAt || (!n && fault==RejectRegister && x==faultReg)) return 0;
    tx[n++]=x;
    return 1;
  }
  int endTransmission(bool stop=true) {
    assert(busy);
    busy=false;
    if (!stop && fault==Nack && tx[0]==faultReg) return 2;
    if (n==3) {
      assert(stop && tx[0]==0);
      ++writes;
      if (writeNack) return 2;
      if (!ignoreWrites) data[0]=(uint16_t(tx[1])<<8)|tx[2];
    }
    return 0;
  }
  int requestFrom(uint8_t addr,uint8_t count) {
    assert(!busy && addr==ADDR_INA && count==2 && n==1 && tx[0]<3);
    ++reads;
    if (late && tx[0]==2 && reads==3) data[2]|=2;
    pos=0;
    return fault==Short && tx[0]==faultReg ? 1 : 2;
  }
  int read() {
    assert(!busy && pos<2);
    const bool hi=pos++==0;
    if (tx[0]==faultReg && fault==(hi ? NoHigh : NoLow)) return -1;
    return hi ? data[tx[0]]>>8 : data[tx[0]]&255;
  }
} Wire;
#include "ina.inc"

Power sample(int shunt=1000,unsigned mv=3840,unsigned flags=2) {
  Wire.data[1]=uint16_t(shunt);
  Wire.data[2]=uint16_t((mv/4)<<3)|flags;
  battery::Level level;
  const auto p=readPower(level);
  assert(!Wire.busy);
  return p;
}

void prepare(bool camp) {
  averaging=camp;
  Wire={};
  Wire.data[0]=camp?0x01ff:0x019f;
}

void nominal() {
  unsigned n=0;
  for (bool camp : {false,true}) {
    prepare(camp);
    const auto start=millis();
    for (int raw=-3999;raw<=3999;++raw) {
      for (unsigned mv : {0,1660,2000,3100,3300,3500,3620,3680,3720,3752,3792,3840,3900,3972,4052,4152,4500}) {
        const auto p=sample(raw,mv);
        // Same results as CAL=8192 and the previous Adafruit conversions.
        const float volts=float(mv*.001)+float(raw*.01)/1000.0f;
        assert(p.ok && p.voltage==volts && p.currentMa==float(2*raw)/20);
        ++n;
      }
    }
    const unsigned count=7999*17;
    assert(Wire.reads==count*3 && Wire.writes==(camp?0:count));
    assert(Wire.data[0]==(camp ? 0x01ff : 0x019b));
    assert(millis()-start==(camp?0:count*2));
  }
  std::printf("%u valid register combinations, normal and averaged\n",n);
}

void faults() {
  for (bool camp : {false,true}) {
    for (unsigned reg=0;reg<3;++reg) for (auto fault :
        {MockBus::RejectRegister,MockBus::Nack,MockBus::Short,MockBus::NoHigh,MockBus::NoLow}) {
      prepare(camp);
      Wire.faultReg=reg;
      Wire.fault=fault;
      const auto p=sample();
      assert(!p.ok && std::isnan(p.currentMa) && std::isnan(p.voltage));
      Wire.data[0]=sleep_power::Config;
      assert(std::isnan(readSleepMa()) && !Wire.busy);
      prepare(camp);
      assert(sample().ok);
    }
    for (unsigned flags : {0,1,6,7}) {
      prepare(camp);
      assert(!sample(1000,3840,flags).ok);
      Wire.data[0]=sleep_power::Config;
      assert(std::isnan(readSleepMa()));
    }
    for (int raw : {-32768,-4097,4096,32767}) {
      prepare(camp);
      assert(!sample(raw).ok);
    }
    prepare(camp);
    assert(!sample(1000,16384).ok);
    for (int raw : {-4096,-4000,4000,4095,1000}) {
      prepare(camp);
      const auto p=sample(raw,3200,raw==1000?3:2);
      assert(p.ok && p.batteryKnown() && p.pct==0 && std::isnan(p.currentMa));
      battery::DischargeAverage avg;
      assert(avg.observe(p.currentMa,1000,true,false,p.voltage,p.pct)==0);
      assert(avg.state()==battery::Forecast::Missing && avg.profile().all.durationMs()==0);
    }
  }
  for(unsigned i=0;i<4;++i) {
    prepare(false);
    if (i<3) Wire.rejectAt=i;
    else Wire.writeNack=true;
    assert(!sample().ok && !campAveraging(true) && !triggerSleepPower() && !Wire.busy);
  }
  prepare(false);
  g_pres.ina=false;
  assert(!sample().ok && !triggerSleepPower() && !Wire.reads && !Wire.writes);
  g_pres.ina=true;
  HWCDC::host=true;
  assert(sample(0,1660).usbUncertain);
  HWCDC::host=false;
  assert(!sample(0,1660).usbUncertain);
}

void transitions() {
  prepare(false);
  Wire.late=true;
  const auto before=millis();
  assert(sample(500,3840,0).ok && millis()-before==3);
  assert(Wire.writes==1 && Wire.reads==4 && Wire.data[0]==0x019b);
  assert(sample(600).currentMa==60 && Wire.writes==2); // same config must retrigger
  prepare(false);
  Wire.ignoreWrites=true; // old continuous mode, any previous voltage is stale
  assert(!sample().ok && Wire.data[0]==0x019f);
  prepare(false);
  assert(campAveraging(true) && Wire.data[0]==0x1ff);
  Wire.data[0]=0x399f;
  assert(!sample().ok && Wire.data[0]==0x1ff);
  const unsigned writes=Wire.writes;
  assert(sample().ok && Wire.writes==writes);
  ina.ok=false;
  for (unsigned i=0;i<30000;++i) {
    assert(!campAveraging(false));
    elapsed+=2;
  }
  assert(ina.attempts==240);
  ina.ok=true;
  assert(campAveraging(false));
  assert(sample().ok && Wire.data[0]==0x019b);
  assert(triggerSleepPower() && Wire.data[0]==0x01fb);
  Wire.data[1]=23;
  assert(std::abs(readSleepMa()-2.3f)<.001f);
  assert(sample().ok && Wire.data[0]==0x019b);
  assert(std::isnan(readSleepMa()));
  Wire.ignoreWrites=true;
  Wire.data[0]=0x399f;
  assert(!sample().ok);
}
} // namespace

int main(){
  nominal();
  faults();
  transitions();
  puts("PASS: incomplete, clipped, overflow, transport faults, USB, reset and sleep");
}
