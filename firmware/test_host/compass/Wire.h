#pragma once
#include <cassert>
#include <cstdint>
#include "Arduino.h"
#include "qmc5883p.h"

// The P part remains in its last mode through an I2C failure.
struct TestWire {
  uint8_t regs[16]={qmc::ChipId}, reg=0, value=0, len=0, left=0;
  bool offline=false;
  uint16_t timeoutMs=0;
  unsigned reads=0,writes=0,failRead=0,failWrite=0,dropAt=0,unauthorized=0;
  void beginTransmission(uint8_t addr) { assert(addr==qmc::Address); len=0; }
  size_t write(uint8_t v) {
    assert(len<2);
    (len ? value:reg)=v;
    ++len;
    return 1;
  }
  unsigned endTransmission(bool stop=true) {
    if (!stop) { assert(len==1); return 0; }
    assert(len==2 && (reg==10 || reg==11));
    if (regs[0]!=qmc::ChipId) ++unauthorized;
    ++writes;
    if (offline || writes==failWrite) return 4;
    regs[reg]=value;
    return 0;
  }
  uint8_t requestFrom(uint8_t addr,uint8_t n) {
    assert(addr==qmc::Address && reg+n<=sizeof(regs));
    ++reads;
    if (reads==dropAt) offline=true;
    left=offline || reads==failRead ? 0:n;
    if (!left) nowMs+=timeoutMs;
    return left;
  }
  int read() {
    assert(left);
    --left;
    return regs[reg++];
  }
  void field(int16_t x,int16_t y,int16_t z) {
    const int16_t values[]={x,y,z};
    for (int i=0;i<3;++i) {
      regs[1+2*i]=uint8_t(values[i]);
      regs[2+2*i]=uint8_t(uint16_t(values[i])>>8);
    }
    regs[9]=1;
  }
  bool running() const { return (regs[10]&3)!=0; }
};
inline TestWire Wire;
