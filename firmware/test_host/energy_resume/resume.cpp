#include <initializer_list>
#include <cassert>
#include <cstdint>
#include <cstring>
#include <cmath>
#include <cstdio>
using std::isfinite;
#include "state.inc"

struct {uint32_t id=1790000000;} H;
struct {float usedMah;} P;
struct {
  EnergyCheckpoint disk;
  size_t bytes;
  bool ioError;
  auto& optionalBlobs() { return *this; }
  size_t getBytesLength(const char*) { return sizeof(disk); }
  size_t getBytes(const char* key,void* dst,size_t cap) {
    assert(!strcmp("energy",key) && cap==sizeof(disk));
    memcpy(dst,&disk,bytes);
    return ioError?0:bytes;
  }
} g_prefs;

void restore() {
#include "restore.inc"
}
int main() {
  unsigned wrong=0, total=0;
  for(float initial:{0.f,11.f}) for(unsigned other=0;other<2;other++) for(int fail=0;fail<2;fail++)
    for (size_t n=0;n<=sizeof(EnergyCheckpoint);n++) {
      for(float value:{0.f,35.75f,1500.f,-1.f,NAN,INFINITY}) {
        P.usedMah=initial;
        g_prefs={{H.id+other,value},n,bool(fail)};
        restore();
        bool valid=!other&&!fail&&n==sizeof(EnergyCheckpoint)&&isfinite(value)&&value>=0;
        wrong+=(P.usedMah!=(valid?value:initial));
        total++;
      }
    }
  fprintf(stderr,"Energy resume: %u cases, %u unexpected assignments\n",total,wrong);
  assert(!wrong);
}
