#include "Arduino.h"
#include "SD.h"
#include "sd_health.h"
#include <cassert>
#include <cstdio>

int main() {
  using namespace storage;
  assert(begin());
  const uint64_t mb=1024ull*1024;
  SdHealth health;
  SD.volume=15116*mb;
  SD.occupied=5*mb;
  for(unsigned fault=1;fault<=4;++fault) {
    SD.totalCalls=SD.usedCalls=0;
    SD.failAt=fault;
    uint32_t total=111,free=222;
    health.check(false,false,&free,&total);
    assert(free==222 && total==111 && !SD.totalCalls && !SD.usedCalls);
    const auto check=health.check(true,false,&free,&total);
    assert(SD.totalCalls==1 && SD.usedCalls==(fault!=1));
    assert(check.code==(fault<3?9:0) && health.ok(false)==(fault>=3));
    assert(free==(fault<3?0:15111) && total==(fault<3?0:15116));
  }
  SD.failAt=0;
  // Include non-integer MiB capacities, the exact full-card case and
  // a capacity larger than 4 GiB. Never round before subtracting.
  for (uint64_t volume : {127*mb+511,4097*mb,15116*mb+2000,65536*mb}) {
    SD.volume=volume;
    for(uint64_t used : {uint64_t(0),uint64_t(1),mb-1,mb,volume-1,volume,volume+1}){
      SD.occupied=used;
      uint32_t total=999,free=111;
      const bool valid=used && used<=volume;
      assert(readCapacityMb(total,free)==valid);
      assert(total==(valid?volume/mb:0));
      assert(free==(valid?(volume-used)/mb:0));
      uint32_t only=111;
      assert(readFreeMb(only)==valid && only==free);
    }
  }
  puts("PASS: 4 SD access faults/controls, 28 sizes, no duplicate total read");
}
