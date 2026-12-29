#include "fixture.h"
#include <algorithm>
#include <sys/wait.h>
#include <unistd.h>
#define LOGW(...) ((void)0)
bool g_incompleteRestore=false;
#include "checkpoint.inc"
void movingPoint() {
#include "record.inc"
}
namespace {
enum Failure { Healthy, MissingWrite, MissingRead };
unsigned calls(const char* key) {
  return unsigned(std::count(g_prefs.writes.begin(),g_prefs.writes.end(),key));
}
bool day(unsigned period,bool moving,Failure fault) {
  P.hikeStart=1790000000;
  P.altitudeEnabled=true;
  assert(P.altitudeFilter.restore({1008.0f,0,NAN}));
  if (fault==MissingWrite) g_prefs.denyWrite="last";
  if (fault==MissingRead) g_prefs.denyRead="last";
  unsigned points=0,queued=0,flushed=0,expected=0;
  // Exactly one day awake. Keep the pressure anchor fixed and the
  // simulated load variable. The checkpoint code is from main.cpp.
  for(unsigned t=1;t<=86400;++t) {
    P.usedMah+=P.dischargeAverage.observe(20+(t/600)%8,1000,moving,false,3.8f,70);
    saveLoadProfile();
    if (t%period) continue;
    ++points;
    P.lastPointTime=P.hikeStart+t;
    if (moving) {
      movingPoint();
      if ((points-1)%30==0) ++expected;
    } else if (++queued==CAMP_BUF || t-flushed>=SD_FLUSH_S) {
      ++expected;
      queued=0;
      flushed=t;
      saveRecordCheckpoint();
    }
  }
  printf("day mode=%s period=%u fault=%d points=%u reads=%u last=%u energy=%u altitude=%u profile=%u changed=%u/%u/%u/%u\n",
         moving?"moving":"camp",period,int(fault),points,g_prefs.reads,calls("last"),calls("energy"),
         calls("altitude"),calls("load-v1"),g_prefs.changes["last"],g_prefs.changes["energy"],
         g_prefs.changes["altitude"],g_prefs.changes["load-v1"]);
  fflush(stdout);
  assert(calls("load-v1")==96 && g_prefs.changes["altitude"]==1);
  return g_prefs.reads<=(moving?1u:0u) && calls("last")==expected && calls("energy")==expected &&
         calls("altitude")==expected && g_prefs.changes["energy"]==expected;
}
}
int main() {
  unsigned failed=0;
  for(unsigned period:{1u,10u,60u,600u}) for(bool moving:{false,true})
    for(auto fault:{Healthy,MissingWrite,MissingRead}) {
      if (!moving && fault!=Healthy) continue;
      const auto child=fork();
      assert(child>=0);
      if(!child) _exit(day(period,moving,fault)?0:1);
      int status=0;
      assert(waitpid(child,&status,0)==child && WIFEXITED(status));
      failed+=WEXITSTATUS(status);
    }
  // An old nonzero marker means an already running hike. Deep wake
  // must not force another immediate write. A new hike resets the policy.
  P.hikeStart=1790000000;
  g_prefs.putULong("last",P.hikeStart);
  g_prefs.restart();
  for(unsigned i=0;i<29;++i) { ++P.lastPointTime; movingPoint(); }
  assert(!calls("last"));
  ++P.lastPointTime;
  movingPoint();
  assert(calls("last")==1);
  ++P.hikeStart;
  g_prefs.putULong("last",0);
  g_prefs.restart();
  movingPoint();
  assert(calls("last")==1);
  printf("%u of 16 daily checkpoint scenarios pass\n",16-failed);
  return failed?1:0;
}
