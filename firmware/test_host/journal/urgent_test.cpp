#include "fixture.h"
static unsigned left;
static bool fatal;
static void producer() {
  if (--left) return;
  duringIO=nullptr;
  if (fatal) LOGE(M_BLE,"late error");
  else LOGW(M_BLE,"late warning");
}
int main() {
  dlog::begin(0);
  dlog::attachStorage();
  // A file check can also race the very first error after boot.
  left=1;
  fatal=true;
  duringIO=producer;
  assert(!dlog::flushForShutdown());
  assert(!duringIO && dlog::pending()==1 && dlog::urgent());
  assert(dlog::flushForShutdown());
  LOGI(M_SYS,"initial");
  dlog::flush(); // First batch also checks the previous daily ending.
  LOGI(M_SYS,"initial");
  const auto before=ioCalls;
  dlog::flush();
  const auto calls=ioCalls-before;
  assert(calls && !dlog::urgent());
  unsigned cases=0;
  for (bool error : {true,false}) {
    for (unsigned offset=1;offset<=calls;++offset) {
      LOGE(M_SYS,"initial error");
      assert(dlog::urgent());
      fatal=error;
      left=offset;
      duringIO=producer;
      dlog::flush();
      assert(!duringIO && dlog::pending()==1);
      assert(dlog::urgent()==error);
      dlog::flush();
      assert(!dlog::pending() && !dlog::urgent());
      cases++;
    }
  }
  for(unsigned i=1;i<=logbuf::RING_N;++i) {
    LOGW(M_SYS,"pending");
    assert(dlog::urgent()==(i>=logbuf::RING_N/2));
  }
  printf("PASS: %u concurrent events during SD calls, threshold unchanged\n",cases);
}
