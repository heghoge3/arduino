#include "schedule_fixture.h"
namespace {
SyncJob g_sync, g_syncWait[3];
struct { bool altitudeEnabled=true; } P;
struct { uint32_t id=0; } H;
struct Archive {
  bool active() const { return false; }
  bool belongsTo(uint32_t) const { return true; }
  template<class State,class Send> void pump(State,Send) { assert(false); }
} g_archive;
void ensureStorage() { assert(false); }
void delay(uint32_t ms) { awakeUs+=int64_t(ms)*1000; }
namespace storage {
bool readPoint(uint32_t,proto::Point& p) { p=proto::Point{}; p.time=1790000000; return true; }
bool readMark(uint32_t,proto::Mark& m) { m=proto::Mark{}; m.id=1; m.time=1790000000; return true; }
}
namespace radio {
bool blocked=true;
unsigned attempts=0,accepted=0;
uint32_t epoch=42;
uint32_t clientEpoch() { return epoch; }
bool altitudePackets() { return true; }
bool sendEvent(const uint8_t* bytes,size_t n) {
  ++attempts;
  if (blocked) {
    // radio.cpp makes up to five notification attempts with 10 ms gaps.
    delay(50);
    return false;
  }
  proto::LogLine row{};
  if (proto::decodeLog(bytes,n,row)) assert(row.seq==21001+accepted++);
  return true;
}
}
#include "pump.inc"
void page() {
  g_sync=SyncJob{};
  g_sync.active=true;
  g_sync.what=proto::CMD_SYNC_LOG;
  g_sync.idx=dlog::syncStart(21000);
  g_sync.end=dlog::syncEnd();
  g_sync.epoch=radio::epoch;
  g_sync.logLimit=4;
  radio::attempts=radio::accepted=0;
  radio::blocked=true;
}
void congestion(bool wrap,bool terminal) {
  awakeUs=wrap?(int64_t(UINT32_MAX)-600)*1000:0;
  page();
  if (terminal) g_sync.idx=g_sync.end;
  const auto initial=g_sync.idx;
  ioCalls=0;
  const auto started=millis();
  while (uint32_t(millis()-started)<60000) {
    pumpSync();
    delay(2);
  }
  const unsigned work=ioCalls;
  printf("blocked for 60 s wrap=%u terminal=%u notifications=%u SD calls=%u\n",
         wrap,terminal,radio::attempts,work);
  fflush(stdout);
  assert(g_sync.active && !g_sync.failed && g_sync.idx==initial && !g_sync.sent);
  assert(radio::attempts>=130 && radio::attempts<=140);
  assert(work==(terminal?0:4*radio::attempts));
  radio::blocked=false;
  const auto resumed=millis();
  while (g_sync.active && uint32_t(millis()-resumed)<500) { pumpSync(); delay(2); }
  assert(!g_sync.active && radio::accepted==(terminal?0u:4u));
}

void normal(uint8_t kind) {
  page();
  g_sync.what=kind;
  g_sync.idx=0;
  g_sync.end=1;
  pumpSync();
  assert(radio::attempts==1 && g_sync.idx==0);
  radio::blocked=false;
  pumpSync();
  assert(!g_sync.active && g_sync.sent==1 && radio::attempts==3);
}
}
int main() {
  prepareJournal();
  for(bool wrap : {false,true}) for(bool terminal : {false,true}) congestion(wrap,terminal);
  normal(proto::CMD_SYNC_TRACK);
  normal(proto::CMD_SYNC_MARKS);
  page();
  pumpSync();
  ++radio::epoch;
  page();
  radio::blocked=false;
  pumpSync();
  assert(!g_sync.active && radio::accepted==4);
  puts("PASS: retries without index loss, unchanged track and marks, new epoch resumes immediately");
}
