#include "fixture.h"
#include "gps_override.h"
GpsOverride g_consoleGps;
#include <algorithm>
namespace sensors {
float seaLevel() { return pressure; }
bool calibrateAltitude(float alt,Env& sample) {
  pressure=1004.25f;
  sample.altBaro=alt;
  sample.pressHpa=990;
  return true;
}
}
unsigned applied,deadlines,trends;
void applySettings() { ++applied; }
void limitRecordingDeadlines() { ++deadlines; }
void updatePressureTrend() { ++trends; }
#define LOGI(...) ((void)0)
#include "altitude.inc"
using Keys=std::vector<std::string>;
struct Request {
  std::vector<uint8_t> bytes;
  Keys keys;
  bool (*applied)();
};
const Request requests[]={
  {{2,proto::CMD_SET_GPS_MODE,1,100,0},{"gp","gm"},[]{ return S.gpsMode==1 && S.gpsPulseS==100; }},
  {{2,proto::CMD_SET_INTERVALS,7,0,96,0},{"lm","lc"},[]{ return S.logMovingS==7 && S.logCampS==96; }},
  {{2,proto::CMD_PDR_SETTINGS,123,0,0x88,0xff,1},{"stride","heading","cmpflip"},
   []{ return S.strideM==1.23f && S.headingOffset==-12.0f && S.compassInverted; }},
  {{2,proto::CMD_CALIB_ALT,100,0},{"sl","bc"},
   []{ return S.seaLevelHpa==1004.25f && S.baroCalibrated && sensors::pressure==1004.25f; }}
};
uint8_t issue(const Request& request) {
  proto::Command c{};
  auto res=proto::decodeCommand(request.bytes.data(),request.bytes.size(),c);
  assert(res==proto::ACK_OK);
  switch(c.code) {
#include "group.inc"
    default: assert(false);
  }
  return res;
}
void reset() {
  g_prefs={};
  g_prefs.putUShort("bs",147);
  g_prefs.putUShort("lm",10);
  g_prefs.putUShort("lc",60);
  g_prefs.putUShort("gp",30);
  g_prefs.putUChar("gm",0);
  g_prefs.putFloat("stride",.75f);
  g_prefs.putFloat("heading",0);
  g_prefs.putBool("cmpflip",false);
  g_prefs.putFloat("sl",1013.25f);
  g_prefs.putBool("bc",false);
  reboot();
  S.beaconS=DEF_BEACON_S;  // Simulate one unrelated unreadable key on boot.
  N.env.altBaro=777;
  applied=deadlines=trends=0;
}
void liveUnchanged() {
  assert(S.gpsMode==0 && S.gpsPulseS==30 && S.logMovingS==10 && S.logCampS==60);
  assert(S.strideM==.75f && S.headingOffset==0 && !S.compassInverted);
  assert(!S.baroCalibrated && S.seaLevelHpa==1013.25f && sensors::pressure==1013.25f);
  assert(N.env.altBaro==777 && !applied && !deadlines && !trends);
}
void onlyRequestedKeys(const Request& request) {
  for (const auto& k:g_prefs.writes)
    assert(std::find(request.keys.begin(),request.keys.end(),k)!=request.keys.end());
  assert(g_prefs.getUShort("bs",0)==147);
}
void scopedOverride() {
  for(bool on:{false,true}) {
    const auto stillForced=[&]() { return g_consoleGps.wanted(!on,false,1)==on; };
    for(auto request:{requests[0],requests[1]}) {
      reset();
      const bool gps=request.bytes[1]==proto::CMD_SET_GPS_MODE;
      g_consoleGps.set(on,0);
      g_prefs.denyWrite=request.keys.back();
      assert(issue(request)==proto::ACK_BUSY && stillForced());
      g_prefs.denyWrite.clear();
      assert(issue(request)==proto::ACK_OK && stillForced()!=gps);
      g_consoleGps.set(on,0);
      assert(issue(request)==proto::ACK_OK && stillForced());
      if(gps) {
        ++request.bytes[3]; // same mode, a new pulse interval
        assert(issue(request)==proto::ACK_OK && !stillForced());
      }
    }
  }
  g_consoleGps.clear();
  puts("PASS: changed GPS settings release overrides, failed, unchanged and unrelated commands preserve them");
}
int main() {
  scopedOverride();
  for (const auto& r:requests) {
    reset();
    g_prefs.denyWrite=r.keys.back();
    const auto ack=issue(r);
    const bool live=r.applied();
    reboot();
    printf("CMD %u: refuse %s ACK=%u changed=%u fully retained=%u unrelated radio=%u\n",
           r.bytes[1],r.keys.back().c_str(),ack,live,r.applied(),S.beaconS);
    reset();
    for(unsigned i=0;i<1000;++i) assert(issue(r)==proto::ACK_OK);
    printf("CMD %u: 1000 commands, %zu put calls\n",r.bytes[1],g_prefs.writes.size());
  }
  fflush(stdout);
  for (const auto& r:requests) {
    reset();
    for(unsigned i=0;i<1000;++i) assert(issue(r)==proto::ACK_OK && r.applied());
    assert(g_prefs.writes==r.keys);
    onlyRequestedKeys(r);
    reboot();
    assert(r.applied());
    for(unsigned i=1;i<=r.keys.size();++i) {
      for(auto fault:{Preferences::Refuse,Preferences::LostAck,Preferences::NoChange,Preferences::Unreadable}) {
        reset();
        g_prefs.hit=i;
        g_prefs.fault=fault;
        assert(issue(r)==proto::ACK_BUSY);
        liveUnchanged();
        onlyRequestedKeys(r);
        g_prefs.restart();
        if (fault!=Preferences::Unreadable) { reboot(); liveUnchanged(); }
        assert(issue(r)==proto::ACK_OK && r.applied());
        onlyRequestedKeys(r);
        reboot();
        assert(r.applied());
      }
      reset();
      g_prefs.fault=Preferences::PowerLoss;
      g_prefs.hit=i;
      try { issue(r); assert(false); } catch (const Preferences::Cut&) {}
      reboot();
      assert(S.beaconS==147);
      // A retry after cold restart completes only the missing keys.
      assert(issue(r)==proto::ACK_OK && r.applied());
      assert(g_prefs.writes.size()==r.keys.size()-i);
      reboot();
      assert(r.applied());
    }
  }
  puts("PASS: 4 grouped commands, 36 write/readback faults, 9 cuts with explicit retry and 4000 repeated commands");
}
