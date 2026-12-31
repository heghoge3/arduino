#include "app.h"
#include "rtc_snapshot.h"
#include <cassert>
#include <cstdio>

Persist P;
namespace {
uint8_t g_rtcBlob[sizeof(P)];
uint32_t g_rtcStateCrc;
unsigned passes=0;
bool reset, inspected, inspectedCold;

// ESP ROM CRC32 (little-endian), checked against the standard test vector.
uint32_t esp_rom_crc32_le(uint32_t seed, const uint8_t* bytes, uint32_t length) {
  ++passes;
  uint32_t x=~seed;
  for (uint32_t i=0;i<length;++i) {
    x^=bytes[i];
    for (unsigned j=0;j<8;++j) x=(x>>1)^((x&1)?0xedb88320u:0);
  }
  return ~x;
}
namespace guardedboot {
void inspect(bool cold) {
  inspected=true;
  inspectedCold=cold;
  assert(cold==reset && P.magic==PERSIST_MAGIC && P.campN<=CAMP_BUF);
}
}
void initPersist() {
  reset=true;
  P=Persist();
  P.magic=PERSIST_MAGIC;
}
void store() {
#include "save.inc"
}
void resume(bool cold,bool reject) {
  const auto before=passes;
  const bool powerOn=cold;
  inspected=inspectedCold=reset=false;
#include "resume.inc"
  assert(inspected && inspectedCold==(powerOn||reject) && badSnapshot==reject);
  assert(passes==before+(powerOn?0:1));
  if (reset) assert(!P.campN && !P.recording);
}
}
int main() {
  assert(esp_rom_crc32_le(0,(const uint8_t*)"123456789",9)==0xcbf43926);
  resume(true,false);
  resume(false,true); // old or empty memory
  for (unsigned n=0;n<=CAMP_BUF;++n) {
    P.recording=true;
    P.campN=n;
    for (unsigned i=0;i<n;++i) {
      memset(P.campBuf[i],int(i+1),sizeof(P.campBuf[i]));
      P.campCsv[i]={20.0f+i,10.5f+i};
    }
    const auto before=passes;
    store();
    assert(passes==before+1);
    P=Persist();
    resume(false,false);
    assert(P.recording && P.campN==n && !memcmp(g_rtcBlob,&P,sizeof(P)));
  }
  const auto tag=g_rtcStateCrc;
  for (size_t byte=0;byte<sizeof(g_rtcBlob);++byte) {
    for (unsigned mask=1;mask<256;mask<<=1) {
      g_rtcBlob[byte]^=mask;
      resume(false,true);
      g_rtcBlob[byte]^=mask;
    }
  }
  for(unsigned bit=0;bit<32;++bit) {
    g_rtcStateCrc=tag^(1u<<bit);
    resume(false,true);
  }
  g_rtcStateCrc=tag;
  resume(false,false);
  assert(P.campN==CAMP_BUF && P.campCsv[CAMP_BUF-1].battMa==24.5f);
  // A logical error is possible even with a correctly stored CRC.
  for (unsigned n=CAMP_BUF+1;n<=255;++n) {
    P.campN=n;
    store();
    resume(false,true);
  }
  P.magic=PERSIST_MAGIC-1;
  store();
  resume(false,true);
  P.recording=true;
  store();
  resume(true,false); // never resume on a genuine power-on
  printf("PASS %zu snapshot bits, 32 check bits, %u queue counts, version and cold reset, size %zu\n",
         sizeof(P)*8,256u,sizeof(P));
}
