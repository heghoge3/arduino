#include <array>
#include <cassert>
#include <cstdint>
#include <cstdio>

constexpr uint8_t ADDR_MPU=0x69;
struct { bool mpu=true; } g_pres;
struct { bool poll=false; bool ready() const { return poll; } } g_accel72;
bool g_gyroRunning=true;
unsigned elapsed;
void delay(unsigned ms) { elapsed+=ms; }

struct WireMock {
  enum Fault { None,Register,Value,Nack,Short,Missing,Wrong } fault=None;
  unsigned hit=0,n=0,bytes=0,writes=0,reads=0;
  std::array<uint8_t,256> regs{};
  std::array<uint8_t,32> targets{};
  std::array<bool,32> isWrite{};
  uint8_t reg=0,value=0;
  bool busy=false, ignore=false;
  bool bad(Fault f) const { return hit==n && fault==f; }
  void beginTransmission(uint8_t addr) {
    assert(!busy && addr==ADDR_MPU);
    bytes=0;
    busy=true;
    ++n;
    assert(n<targets.size());
  }
  unsigned write(uint8_t data) {
    assert(busy && bytes<2);
    if ((!bytes && bad(Register)) || (bytes==1 && bad(Value))) return 0;
    if (!bytes) reg=data;
    else value=data;
    ++bytes;
    return 1;
  }
  int endTransmission(bool stop=true) {
    assert(busy);
    busy=false;
    targets[n]=reg;
    if (bad(Nack) || !bytes) return 1;
    if (bytes==2) {
      assert(stop);
      ++writes;
      isWrite[n]=true;
      if (!ignore) regs[reg]=value;
    }
    return 0;
  }
  unsigned requestFrom(uint8_t addr,uint8_t count) {
    assert(!busy && addr==ADDR_MPU && count==1);
    ++reads;
    return !bad(Short);
  }
  int read() {
    if (bad(Missing)) return -1;
    return bad(Wrong) ? regs[reg]^0x40 : regs[reg];
  }
} Wire;
struct MpuBus {
#include "read.inc"
} mpuBus;
#include "arm.inc"

unsigned exercise(bool sensitive) {
  Wire={};
  elapsed=0;
  assert(armMotion(sensitive));
  assert(!Wire.busy && !g_gyroRunning && elapsed==205);
  assert(Wire.regs[0x38]==0x40 && Wire.regs[0x37]==0x20 && Wire.regs[0x6C]==7);
  assert(Wire.regs[0x1F]==(sensitive ? 1:20) && Wire.regs[0x20]==Wire.regs[0x1F]);
  const WireMock clean=Wire;
  printf("sensitive=%u writes=%u reads=%u delay=%u ms\n",sensitive,Wire.writes,Wire.reads,elapsed);
  fflush(stdout);
  unsigned cases=0;
  for(unsigned i=1;i<=clean.n;++i) {
    for(auto f:{WireMock::Register,WireMock::Value,WireMock::Nack,WireMock::Short,
                WireMock::Missing,WireMock::Wrong}) {
      if(f==WireMock::Value && !clean.isWrite[i]) continue;
      if(f>=WireMock::Short && clean.isWrite[i]) continue;
      if(f==WireMock::Wrong && clean.targets[i]==0x3a) continue; // read-to-clear
      Wire={};
      Wire.fault=f;
      Wire.hit=i;
      Wire.regs[0x38]=0x40; // an older configuration may still be armed
      assert(!armMotion(sensitive) && !Wire.busy);
      assert(Wire.regs[0x38]!=0x40);
      Wire.fault=WireMock::None;
      Wire.n=0;
      assert(armMotion(sensitive) && !Wire.busy && Wire.regs[0x38]==0x40);
      ++cases;
    }
  }
  return cases;
}
int main() {
  g_pres.mpu=false;
  assert(!armMotion(true) && !Wire.n);
  g_pres.mpu=true;
  g_accel72.poll=true;
  assert(!armMotion(true) && !Wire.n);
  g_accel72.poll=false;
  Wire.ignore=true;
  assert(!armMotion(true) && !Wire.busy); // acknowledgements without writes
  const auto ordinary=exercise(false);
  const auto sensitive=exercise(true);
  printf("PASS: %u motion bus faults with a successful retry, missing sensor and 0x72 untouched\n",
         ordinary+sensitive);
}
