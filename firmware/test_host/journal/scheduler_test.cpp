#include "schedule_fixture.h"
namespace {
SyncJob g_sync, g_syncWait[3];
uint32_t g_lastAccelMs=0,g_lastSecondMs=0;
bool held=false, paused=false, off=false, archive=false, updating=false;
bool inputsReleased() { return !held; }
bool measurementsPaused() { return paused; }
struct { bool busy() const { return off; } } g_sliderOff;
struct {
  bool active() const { return archive; }
  bool belongsTo(uint32_t) const { return true; }
  void cancel() { archive=false; }
} g_archive;
namespace ota { bool exclusive() { return updating; } }
namespace radio {
uint32_t epoch=42;
bool connected=true;
uint32_t clientEpoch() { return epoch; }
bool secured() { return connected; }
}
#include "rotation.inc"
SyncJob page(uint32_t after) {
  SyncJob j;
  j.what=proto::CMD_SYNC_LOG;
  j.idx=dlog::syncStart(after);
  j.end=dlog::syncEnd();
  j.epoch=radio::epoch;
  j.active=true;
  return j;
}
unsigned step(unsigned accelAge=0,unsigned tickAge=0) {
  awakeUs+=42000;
  g_lastAccelMs=millis()-accelAge;
  g_lastSecondMs=millis()-tickAge;
  ioCalls=0;
  serviceLogRotation();
  return ioCalls;
}
void hold(bool& blocker) {
  blocker=true;
  assert(!step());
  blocker=false;
}
}
int main() {
  prepareJournal();
  awakeUs=(int64_t(UINT32_MAX)-550)*1000;
  ioUs=2000;
  g_sync=page(21000);
  assert(sequence(g_sync.idx)==21001);
  LOGI(M_PWR,"cross boundary");
  ioCalls=0;
  dlog::flush();
  const unsigned work=ioCalls;
  assert(dlog::rotationPending() && !SD.removes && !SD.renames);
  assert(!step() && sequence(g_sync.idx)==21001);
  g_syncWait[2]=page(99);
  g_sync.active=false;
  assert(!step() && sequence(g_syncWait[2].idx)==100);
  radio::connected=false;
  discardStaleTransfers();
  assert(!g_syncWait[2].active);
  radio::connected=true;
  g_sync=page(102);
  g_syncWait[2]=page(100);
  ++radio::epoch;
  discardStaleTransfers();
  assert(!g_sync.active && !g_syncWait[2].active);
  hold(archive);
  hold(held);
  hold(off);
  hold(updating);
  assert(!step(10,0) && !step(0,900));
  // An OFF flush verifies the current binary without doing maintenance.
  off=true;
  assert(dlog::flushForShutdown());
  assert(!step() && !SD.removes && !SD.renames);
  off=false;
  // Recheck after a delay and before the destructive step. An unrelated
  // previous file with the same length must not be retired on stale data.
  assert(step() && !SD.removes);
  awakeUs+=1500000;
  assert(step() && !SD.removes);
  SD.records["/logs/old.bin"][0]^=0xFF;
  assert(step() && !SD.removes && !SD.renames && !dlog::rotationPending());
  SD.records["/logs/old.bin"][0]^=0xFF;
  LOGI(M_PWR,"new batch");
  dlog::flush();
  assert(step() && !SD.removes);
  LOGI(M_PWR,"interrupted batch");
  partial=18;
  dlog::flush();
  assert(!step() && dlog::pending()==1 && !SD.removes);
  dlog::flush();
  assert(dlog::rotationPending());
  unsigned worst=0;
  for(unsigned i=0;i<3;i++) {
    const auto cost=step();
    assert(cost && cost<=12);
    worst=std::max(worst,cost);
    if (i==0) assert(!SD.removes && !SD.renames);
    if (i==1) assert(SD.removes==1 && !SD.renames);
    // A shutdown between any phases can still verify the current generation.
    assert(dlog::flushForShutdown());
    assert(sequence(dlog::syncEnd()-1)==103+rows);
    if (i<2) {
      hold(off);
      hold(held);
    }
  }
  assert(!dlog::rotationPending() && SD.removes==1 && SD.renames==1);
  assert(sequence(0)==101 && sequence(dlog::syncEnd()-1)==103+rows);
  assert(work+worst<34);
  printf("after: flush %u modeled operations, worst maintenance phase %u, %u ms at 2 ms/call, snapshot 21001 preserved\n",
         work,worst,worst*2);
  puts("PASS: active/queued LOG, BLE disconnect and epoch, OFF at every stage, deadlines and rollover");
}
