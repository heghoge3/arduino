#include "mpu_accel.h"
#include "steps.h"
#include "logic.h"

#include <cassert>
#include <cstdio>
#include <initializer_list>

namespace {
constexpr uint8_t ADDR_MPU = mpu::Address;
void delay(int) {}
struct {
  bool mpu = true;
} g_pres;
struct {
  bool active = false;
  bool ready() const { return active; }
  float scale() const { return 8192; }
} g_accel72;
struct {
  int data[6] = {};
  bool address = true, readFull = true, start = false;
  int index = 0;
  void beginTransmission(uint8_t addr) {
    assert(!start && addr == ADDR_MPU);
    start = true;
    index = 0;
  }
  int write(uint8_t reg) { assert(start && reg == 0x3b); return address ? 1 : 0; }
  int endTransmission(bool = true) { assert(start); start = false; return 0; }
  int requestFrom(uint8_t addr, uint8_t n) {
    assert(addr == ADDR_MPU && !start && n == 6);
    return readFull ? n : n - 1;
  }
  int read() { assert(index < 6); return data[index++]; }
} Wire;
struct {
#include "axes.inc"
} mpuBus;
#include "accel.inc"

void still(int filler) {
  logic::PowerLogic power;
  steps::Detector detector;
  unsigned rejected = 0;
  for (unsigned i = 0; i < 3000; ++i) {
    // One minute still, then another minute still with a failed frame
    // followed by 12 valid frames. Do not start moving GPS from retries.
    const bool bad = i >= 1500 && (i - 1500) % 13 == 0;
    for (int& v : Wire.data) v = bad ? filler : 0;
    if (!bad) Wire.data[4] = g_accel72.ready() ? 32 : 64;
    float x,y,z;
    if (readAccel(x,y,z)) detector.feed(x,y,z,i*40);
    else ++rejected;
    if (i % 25 == 0) power.update(100000+i/25,90,detector.count());
  }
  std::printf("0x72=%d filler=%d rejected=%u steps=%u moving=%d\n",
              g_accel72.ready(),filler,rejected,detector.count(),power.moving());
  std::fflush(stdout);
  assert(rejected==116 && detector.count()==0 && !power.moving());
}

void errors() {
  float x=8,y=8,z=8;
  for (int& v : Wire.data) v = 1;
  for (int& v : Wire.data) {
    v = -1;
    assert(!readAccel(x,y,z));
    v = 1;
  }
  Wire.address=false;
  assert(!readAccel(x,y,z) && !Wire.start);
  Wire.address=true;
  Wire.readFull=false;
  assert(!readAccel(x,y,z));
  Wire.readFull=true;
  assert(x==8 && y==8 && z==8);
  Wire.data[0]=0xc0; Wire.data[1]=0;
  Wire.data[2]=0; Wire.data[3]=0x01;
  Wire.data[4]=0x20; Wire.data[5]=0;
  const float scale = g_accel72.ready() ? 8192 : 16384;
  assert(readAccel(x,y,z));
  assert(x==-16384/scale && y==1/scale && z==8192/scale);
  // Only uniformly empty frames are excluded. A small legitimate value
  // with five of six bytes equal to zero still passes.
  for (int& v : Wire.data) v=0;
  Wire.data[3]=1;
  assert(readAccel(x,y,z) && y==1/scale);
}
}  // namespace

int main() {
  for (bool candidate : {false,true}) {
    g_accel72.active=candidate;
    still(0);
    still(255);
    errors();
  }
}
