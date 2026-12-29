#include "config.h"
#include "schedule_fixture.h"
#include <sys/wait.h>
#include <unistd.h>

// The complete request / sender / maintenance path uses functions extracted
// from main.cpp. Only time, storage, hardware controls and the radio are fake.
namespace {
SyncJob g_sync, g_syncWait[3];
uint32_t g_lastAccelMs=0,g_lastSecondMs=0;
bool g_incompleteRestore=false,g_sdError=false;
struct { bool altitudeEnabled=false; unsigned campN=0,hikeStart=0; } P;
struct { uint32_t id=0; } H;
bool inputsReleased() { return true; }
bool measurementsPaused() { return false; }
struct { bool busy() const { return false; } } g_sliderOff;
struct {
  bool active() const { return false; }
  bool belongsTo(uint32_t) const { return true; }
  void cancel() {}
  template<class State,class Send> void pump(State,Send) { assert(false); }
} g_archive;
namespace ota { bool exclusive() { return false; } }
void delay(uint32_t ms) { awakeUs+=int64_t(ms)*1000; }
void ensureStorage() {}
void flushCamp() { assert(false); }
namespace storage {
bool readPoint(uint32_t,proto::Point&) { assert(false); return false; }
bool readMark(uint32_t,proto::Mark&) { assert(false); return false; }
bool verifyClosedCheckpoint() { assert(false); return false; }
unsigned firstPointSince(unsigned) { assert(false); return 0; }
unsigned firstMarkSince(unsigned) { assert(false); return 0; }
unsigned pointCount() { assert(false); return 0; }
unsigned markCount() { assert(false); return 0; }
}
namespace radio {
uint32_t epoch=42;
bool connected=true;
uint32_t clientEpoch() { return epoch; }
bool secured() { return connected; }
bool altitudePackets() { return false; }
std::vector<uint32_t> accepted,done;
unsigned permits=0;
bool sendEvent(const uint8_t* bytes,size_t n) {
  assert(connected && g_sync.epoch==epoch);
  if (!permits) { delay(50); return false; }
  --permits;
  proto::LogLine row{};
  if (proto::decodeLog(bytes,n,row)) accepted.push_back(row.seq);
  else {
    assert(n==7 && bytes[0]==proto::VERSION && bytes[1]==proto::MSG_SYNC_DONE);
    assert(bytes[2]==proto::CMD_SYNC_LOG);
    done.push_back(bytes[3] | uint32_t(bytes[4])<<8 | uint32_t(bytes[5])<<16 | uint32_t(bytes[6])<<24);
  }
  return true;
}
}
#include "start.inc"
#include "rotation.inc"
#include "pump.inc"

void runFor(unsigned duration) {
  const uint32_t at=millis();
  while (uint32_t(millis()-at)<duration) {
    discardStaleTransfers();
    if (millis()-g_lastAccelMs>=40) g_lastAccelMs=millis();
    if (millis()-g_lastSecondMs>=1000) g_lastSecondMs=millis();
    pumpSync();
    serviceLogRotation();
    delay(2);
  }
}

enum Mode { Recent, Expired, Partial, Detach, BeforeDone, LastOldSent, NoMore };
void exercise(Mode mode,bool wrap,unsigned latency) {
  if (wrap) awakeUs=(int64_t(UINT32_MAX)-13789)*1000;
  prepareJournal();
  const bool old=mode==Expired || mode==LastOldSent;
  startSync(proto::CMD_SYNC_LOG,old?98:21000,4);
  startSync(proto::CMD_SYNC_LOG,21011,2);
  assert(g_sync.active && g_syncWait[2].active);
  LOGI(M_PWR,"cross boundary");
  dlog::flush();
  assert(dlog::rotationPending());
  ioUs=latency;
  radio::permits=mode==Partial || mode==LastOldSent ? 2 : (mode==BeforeDone?4:0);
  runFor(59000);
  assert(!SD.removes && !SD.renames && g_sync.active && g_syncWait[2].active);
  if (mode==Detach) {
    radio::connected=false;
    ++radio::epoch;
  }
  runFor(3000);
  assert(!dlog::rotationPending() && SD.removes==1 && SD.renames==1);
  assert(sequence(0)==101 && sequence(dlog::syncEnd()-1)==101+rows);
  if (mode==Detach) {
    assert(!g_sync.active && !g_syncWait[2].active);
    radio::connected=true;
    startSync(proto::CMD_SYNC_LOG,21021,3);
  }
  radio::permits=20;
  runFor(1200);
  assert(!g_sync.active && !g_syncWait[2].active);
  using List=std::vector<uint32_t>;
  if (mode==Detach) {
    assert(radio::accepted==List({21022,21023,21024}) && radio::done==List({3}));
  } else if (mode==Expired) {
    assert(radio::accepted==List({21012,21013}) && radio::done==List({UINT32_MAX,2}));
  } else {
    const List expected=mode==LastOldSent ? List{99,100,101,102,21012,21013} :
                                            List{21001,21002,21003,21004,21012,21013};
    assert(radio::accepted==expected && radio::done==List({4,2}));
  }
}
}
int main() {
  for(unsigned i=0;i<NoMore;++i) for(bool wrap : {false,true}) for(unsigned latency : {0u,8000u}) {
    const auto child=fork();
    assert(child>=0);
    if(!child) { exercise(Mode(i),wrap,latency); _exit(0); }
    int status=0;
    assert(waitpid(child,&status,0)==child);
    if (!WIFEXITED(status) || WEXITSTATUS(status)) {
      fprintf(stderr,"mode=%u wrap=%u latency=%u\n",i,wrap,latency);
      return 1;
    }
  }
  puts("PASS: 24 complete SYNC_LOG runs, emitted sequences and SYNC_DONE after rotation, stalls and disconnect");
}
