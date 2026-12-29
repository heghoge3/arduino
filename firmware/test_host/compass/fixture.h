#pragma once
#include "Arduino.h"
#include "Preferences.h"
#include "Wire.h"
#include "sensors.h"
#include "compass_usb.h"

namespace sensors {
Presence present{};
bool compassStandbyPending=false;
bool accelOk=true;
float g[3]={0,0,1};
const Presence& presence() { return present; }
bool readAccel(float& ax,float& ay,float& az) {
  ax=g[0]; ay=g[1]; az=g[2];
  return accelOk;
}
}
inline void boot() {
  sensors::present.mpu=sensors::present.compass=true;
  sensors::present.compassAddr=qmc::Address;
  compassusb::begin();
}
inline void sample(uint32_t ms=40,float offset=0,bool inverted=false) {
  nowMs+=ms;
  compassusb::poll(offset,inverted);
}
inline compass::Calibration example(float bias=0) {
  compass::Calibration c;
  c.magic=0x434d5031;
  c.field=6700;
  c.gravity[2]=1;
  c.offset[0]=bias;
  for (auto& s:c.scale) s=1;
  assert(compass::valid(c));
  return c;
}
inline void loadExample(float bias=0) {
  const auto c=example(bias);
  flash.putBytes("calA",&c,sizeof(c));
  flash.putUChar("active",1);
  flash.restart();
}
inline void calibrate(int bias=0) {
  assert(compassusb::command("compass cal",false));
  assert(compassusb::calibrating());
  for (unsigned i=1;i<=500;++i) {
    int m[3]={bias,0,0};
    const int axis=i%3,sign=i%6<3 ? 1:-1;
    m[axis]+=sign*6700;
    for (int k=0;k<3;++k) sensors::g[k]=k==axis ? sign:0;
    Wire.field(m[0],m[1],m[2]);
    sample();
  }
  sensors::g[0]=sensors::g[1]=0;
  sensors::g[2]=1;
  Wire.field(3000+bias,0,6000);
  for (int i=0;i<12;++i) sample();
  assert(compassusb::calibrating());
}
inline bool saveCalibration() {
  assert(compassusb::command("compass save",false));
  return !compassusb::calibrating();
}
