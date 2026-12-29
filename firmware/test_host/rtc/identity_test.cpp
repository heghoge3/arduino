#include "clock.h"
#include "proto.h"
#include <cassert>
#include <cstdio>
bool present, synchronized;
namespace clockx {
bool rtcPresent(){return present;}
bool trusted(){return synchronized;}
}
int main() {
  for(int state=0;state<4;++state) {
    present=state&1; synchronized=state&2;
    proto::Info m{};
    auto c=m.checks;
    uint8_t n=0;
#include "branch.inc"
    assert(n==1 && c[0].id==9 && c[0].addr==0x68);
    assert(c[0].level==(!present ? 2 : synchronized ? 0 : 1));
    m.nChecks=n;
    uint8_t buf[128]{};
    auto len=proto::encodeInfo(m,buf,sizeof(buf));
    assert(len>=33 && buf[29]==9 && buf[32]==0x68);
  }
  puts("PASS: INFO RTC address, 4 states, DS3231 I2C 0x68");
}
