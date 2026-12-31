#include "fixture.h"
#include <cstdio>

constexpr const char* bin = "/logs/all.bin";
static void another() {
  duringIO=nullptr;
  LOGE(M_BLE,"late arrival");
}
static void frozen(uint32_t first, bool denyOpen, bool full) {
  awakeUs=int64_t(first)*1000;
  if (full) for (unsigned i=0;i<logbuf::RING_N/2;++i) LOGW(M_PWR,"queued");
  else LOGE(M_PWR,"first error");
  if (denyOpen) refuseOpen=bin;
  else refuseWrite=true;
  const auto failures=dlog::counters().sdFail;
  const auto initial=dlog::pending();
  unsigned tries=0;
  for (unsigned t=0;t<60;++t) {
    if (dlog::urgent()) {
      dlog::flush();
      ++tries;
    }
    awakeUs+=1000000;
  }
  printf("60 s, %s, queue %u, t0=%u, attempts %u\n",denyOpen?"open":"write",initial,first,tries);
  fflush(stdout);
  assert(tries==10 && dlog::counters().sdFail==failures+tries);
  assert(!dlog::urgent() && dlog::pending()==initial);
  // New entries break the wait, including one arriving inside an open.
  LOGE(M_SYS,"new error");
  assert(dlog::urgent());
  duringIO=another;
  dlog::flush();
  assert(!duringIO && dlog::urgent());
  dlog::flush();
  assert(dlog::urgent()); // first retry without slowdown
  dlog::flush();
  assert(!dlog::urgent());
  awakeUs+=1999999;
  assert(!dlog::urgent());
  awakeUs+=1;
  assert(dlog::urgent());
  dlog::flush();
  assert(!dlog::urgent());
  refuseOpen.clear();
  refuseWrite=false;
  // OFF and an explicit flush never wait for the periodic deadline.
  if (denyOpen) assert(dlog::flushForShutdown());
  else dlog::flush();
  assert(!dlog::pending() && !dlog::urgent());
  LOGE(M_SYS,"new batch");
  assert(dlog::urgent());
  assert(dlog::flushForShutdown());
}
int main() {
  dlog::begin(0);
  dlog::attachStorage();
  for (auto first : {0u,UINT32_MAX-2000u})
    for (bool deny : {false,true})
      for (bool full : {false,true}) frozen(first,deny,full);
  // Even a single row of progress reinstates urgency for the remaining error.
  LOGI(M_SYS,"first");
  LOGE(M_SYS,"second");
  refuseOpen=bin;
  dlog::flush();
  dlog::flush();
  assert(!dlog::urgent());
  refuseOpen.clear();
  static const auto previous=SD.records[bin].size();
  duringIO=[] {
    if (SD.records[bin].size()==previous+100) {
      refuseWrite=true;
      duringIO=nullptr;
    }
  };
  dlog::flush();
  assert(!duringIO && dlog::pending()==1 && dlog::urgent());
  refuseWrite=false;
  assert(dlog::flushForShutdown());
  assert(!dlog::pending());
  assert(dlog::counters().dropped==0);
}
