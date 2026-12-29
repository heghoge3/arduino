#include "fixture.h"
#include "nvs.h"
#include "life.inc"
void error() {
  P.recording=true;
  const auto writes=g_prefs.writes.size();
  loadLifecycle();
  assert(g_prefs.writes.size()==writes);
  assert(H.phase==hike::ERROR && !P.recording && opens==closes);
}
int main() {
  hike::State live{};
  live.id=1790000000;
  live.revision=87;
  live.phase=hike::ACTIVE;
  hike::seal(live);
  g_prefs.putBytes("life",&live,sizeof(live));
  g_prefs.putULong("hike",live.id-1);
  g_prefs.restart();
  g_prefs.denyRead="life";
  loadLifecycle();
  const auto writes=g_prefs.writes.size();
  const auto failure=H.phase;
  g_prefs.restart();
  loadLifecycle();
  printf("read failure: phase=%u writes=%zu after restart id=%u revision=%u state=%u\n",
         failure,writes,H.id,H.revision,H.phase);
  fflush(stdout);
  assert(!writes && failure==hike::ERROR && !memcmp(&H,&live,sizeof(live)));
  // A transient failure must never replace a real state with a legacy migration.
  for (const auto phase:{hike::ACTIVE,hike::ENDED,hike::RECOVERY}) {
    live.phase=phase;
    hike::seal(live);
    g_prefs.putBytes("life",&live,sizeof(live));
    g_prefs.denyRead="life";
    error();
    g_prefs.restart();
    loadLifecycle();
    assert(!memcmp(&H,&live,sizeof(live)) && g_prefs.writes.empty());
  }
  g_prefs={};
  g_prefs.available=false;
  error();
  g_prefs={};
  openFailed=true;
  error();
  openFailed=false;
  g_prefs.putULong("hike",live.id);
  g_prefs.denyRead="hike";
  error();
  g_prefs.restart();
  loadLifecycle();
  assert(H.phase==hike::RECOVERY && H.id==live.id && g_prefs.writes.size()==1);
  g_prefs={};
  g_prefs.putUShort("hike",1);
  error();
  g_prefs={};
  g_prefs.putUChar("life",1);
  error();
  uint8_t bytes[sizeof(live)+1]={};
  for(size_t n=1;n<=sizeof(bytes);++n) {
    g_prefs={};
    g_prefs.putBytes("life",bytes,n);
    error();
  }
  g_prefs={};
  loadLifecycle();
  assert(H.phase==hike::IDLE && H.id==0 && g_prefs.writes.size()==1 && opens==closes);
  for(unsigned i=0;i<10000;++i) loadLifecycle();
  assert(H.phase==hike::IDLE && g_prefs.writes.size()==1 && opens==closes);
  puts("PASS: transient reads, all corrupt sizes, missing vs unreadable legacy id, 10000 wakes without reinitializing");
}
