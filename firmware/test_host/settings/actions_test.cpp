#include "fixture.h"
#include "gps_override.h"
GpsOverride g_consoleGps;
#include "current_sync.h"
#include "camp_sleep.h"
#include "nvs.h"
#include <algorithm>
using std::max;
using hike::TargetRecord;

bool g_storageReady=true,g_hikeUntrusted=false,g_sdError=false,g_fixAnnounced=false,g_incompleteRestore=false;
uint32_t g_lastEnvMs,g_shiftFromPoint,g_shiftFromMark,g_altitudeGpsTime;
constexpr unsigned NO_SHIFT=UINT32_MAX;
unsigned prepare,gaps,paused,resumed;
uint32_t preparedId;
bool readRecovers=false;
SyncJob g_sync,g_syncWait[3];
campsleep::Motion g_campMotion;
campsleep::Cadence g_cadence;
namespace sensors {
void begin(bool) {}
void pauseMeasurements() { ++paused; }
}
namespace storage {
bool altitudeTrack() { return false; }
bool ensureArchiveReserve() { return true; }
bool saveCompletion(uint32_t,const void*,size_t) { return true; }
bool prepareHike(uint32_t id,const char**) {
  ++prepare;
  preparedId=id;
  if (readRecovers) g_prefs.denyRead.clear();
  return true;
}
void openHike(uint32_t) {}
bool sdOk() { return true; }
bool verifyClosedCheckpoint() { return true; }
}
namespace clockx {
bool trusted() { return true; }
uint32_t now() { return 1790000000; }
}
namespace gps { void power(bool) {} }
uint32_t millis() { return 0; }
void ensureStorage() {}
void flushCamp() {}
void readEnvAndPower() {}
void updateAltitude(uint32_t) {}
void logPoint(bool gap=false) { if (gap) ++gaps; }
void resumeRecording(bool enabled) { ++resumed; P.recording=enabled; }
void applySettings() {}
void limitRecordingDeadlines() {}
bool restoreSavedTrack(bool) { return true; }
bool saveAltitudeCheckpoint() { return true; }
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
#include "life.inc"
#include "actions.inc"

constexpr unsigned id=1789000000, revision=17, operation=332;
void reset(uint8_t action) {
  g_prefs={};
  P=Persist();
  N.now=clockx::now();
  prepare=gaps=paused=resumed=0;
  H=hike::State{};
  H.phase=action==hike::START?hike::ENDED:hike::RECOVERY;
  H.id=id;
  H.revision=revision;
  hike::seal(H);
  g_prefs.putBytes("life",&H,sizeof(H));
  g_prefs.putULong("hike",id);
  g_prefs.putBool("rec",false);
  g_prefs.restart();
}
uint8_t issue(uint8_t action) {
  bool card=false;
  return commitHike(action,id,revision,operation,card);
}
void restart() {
  P=Persist();
  g_prefs.restart();
  loadLifecycle();
}
void previousIdFailure() {
  reset(hike::START);
  const uint32_t previous=clockx::now()+500;
  g_prefs.putULong("hike",previous);
  g_prefs.restart();
  readRecovers=true;
  g_prefs.denyRead="hike";
  const auto status=issue(hike::START);
  printf("unreadable previous hike: ACK=%u prepared=%u committed=%u active=%u\n",
         status,preparedId,H.id,P.hikeStart);
  fflush(stdout);
  assert(status==proto::ACK_BUSY && prepare==0 && !P.recording && g_prefs.writes.empty());
  assert(H.id==id && H.phase==hike::ENDED);
  g_prefs.restart();
  readRecovers=false;
  assert(issue(hike::START)==proto::ACK_OK);
  assert(H.id==previous+1 && H.id==P.hikeStart && H.id==preparedId && prepare==1);
  assert(g_prefs.getULong("hike",0)==H.id);
  reset(hike::START);
  g_prefs.putULong("hike",UINT32_MAX);
  assert(issue(hike::START)==proto::ACK_BUSY && !prepare);
  reset(hike::START);
  g_prefs.putUChar("hike",1);
  assert(issue(hike::START)==proto::ACK_BUSY && !prepare);
  assert(opens==closes);
}
void scopedOverride() {
  for(bool on:{false,true}) {
    const auto stillForced=[&]() { return g_consoleGps.wanted(!on,false,1)==on; };
    for(auto action:{hike::START,hike::RESUME,hike::FINISH}) {
      reset(action);
      g_consoleGps.set(on,0);
      g_sdError=true;
      assert(issue(action)==proto::ACK_BUSY && stillForced());
      g_sdError=false;
      assert(issue(action)==proto::ACK_OK && !stillForced());
      g_consoleGps.set(on,0);
      assert(issue(action)==proto::ACK_OK && stillForced()); // replay
    }
    reset(hike::RESUME);
    assert(issue(hike::RESUME)==proto::ACK_OK);
    for(bool recording:{false,true}) {
      g_consoleGps.set(on,0);
      g_prefs.denyWrite="rec";
      assert(commitMeasurementRecording(recording)==proto::ACK_BUSY && stillForced());
      g_prefs.denyWrite.clear();
      assert(commitMeasurementRecording(recording)==proto::ACK_OK && !stillForced());
      g_consoleGps.set(on,0);
      assert(commitMeasurementRecording(recording)==proto::ACK_OK && stillForced());
    }
  }
  g_consoleGps.clear();
  puts("PASS: GPS override lifecycle, both directions, refusals and replays");
}
int main() {
  scopedOverride();
  previousIdFailure();
  for (auto action:{hike::START,hike::RESUME}) {
    reset(action);
    g_prefs.denyWrite="rec";
    const auto ack=issue(action);
    const auto active=P.recording;
    restart();
    printf("action=%u rec refused: ACK=%u recording=%u cold phase=%u cold record=%u\n",
           action,ack,active,H.phase,g_prefs.getBool("rec",true));
    reset(action);
    g_prefs.hit=1;
    g_prefs.fault=Preferences::PowerLoss;
    try { issue(action); assert(false); } catch(const Preferences::Cut&) {}
    restart();
    printf("action=%u cut after first write: phase=%u rec=%u\n",action,H.phase,g_prefs.getBool("rec",true));
  }
  fflush(stdout);
  for (auto action:{hike::START,hike::RESUME}) {
    for(auto fault:{Preferences::Refuse,Preferences::LostAck,Preferences::Unreadable,Preferences::NoChange}) {
      reset(action);
      g_prefs.fault=fault;
      g_prefs.hit=1;
      assert(issue(action)==proto::ACK_BUSY && !P.recording && !prepare && !gaps && !resumed);
      restart();
      assert(H.phase!=hike::ACTIVE && H.id==id && H.revision==revision);
      assert(issue(action)==proto::ACK_OK && P.recording && H.phase==hike::ACTIVE);
      assert(P.hikeStart==H.id || action==hike::RESUME);
      assert(g_prefs.getBool("rec",false));
      assert(commitMeasurementRecording(false)==proto::ACK_OK && paused==1 && !P.recording);
      g_prefs.writes.clear();
      assert(issue(action)==proto::ACK_OK && !P.recording && g_prefs.writes.empty());
      assert(commitMeasurementRecording(false)==proto::ACK_OK && paused==1 && g_prefs.writes.empty());
      assert(!g_prefs.getBool("rec",true));
    }
    for(unsigned cut=1;cut<=(action==hike::START?4u:2u);++cut) {
      reset(action);
      g_prefs.fault=Preferences::PowerLoss;
      g_prefs.hit=cut;
      try { issue(action); assert(false); } catch(const Preferences::Cut&) {}
      restart();
      assert(H.phase==(cut==1?(action==hike::START?hike::ENDED:hike::RECOVERY):hike::ACTIVE));
      assert(g_prefs.getBool("rec",false));
      assert(issue(action)==proto::ACK_OK && H.phase==hike::ACTIVE && H.revision==revision+1);
      if (cut>1) assert(g_prefs.writes.empty());
    }
  }
  for(bool recording : {false,true}) {
    for(auto fault:{Preferences::Refuse,Preferences::LostAck,Preferences::Unreadable,Preferences::NoChange}) {
      reset(hike::RESUME);
      assert(issue(hike::RESUME)==proto::ACK_OK);
      if (recording) assert(commitMeasurementRecording(false)==proto::ACK_OK);
      g_prefs.restart();
      g_prefs.fault=fault;
      g_prefs.hit=1;
      assert(commitMeasurementRecording(recording)==proto::ACK_BUSY);
      assert(P.recording!=recording);
      g_prefs.restart();
      assert(commitMeasurementRecording(recording)==proto::ACK_OK && P.recording==recording);
      assert(g_prefs.getBool("rec",!recording)==recording);
      g_prefs.writes.clear();
      for (unsigned i=0;i<1000;++i) assert(commitMeasurementRecording(recording)==proto::ACK_OK);
      assert(g_prefs.writes.empty());
    }
  }
  puts("PASS: START/RESUME and RECORD, 6 power cuts, 16 I/O errors, replay after pause, 8000 repeat commands");
}
