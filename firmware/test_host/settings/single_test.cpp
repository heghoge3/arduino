#include "fixture.h"
#include <ctime>

namespace clockx {
bool trusted() { return true; }
uint32_t now() { return 1790000000; }
void setFromPhone(uint32_t time) { assert(time==now()); }
}
void onClockJump(int32_t) { assert(false); }
unsigned envReads,deadlines;
void readEnvAndPower() { ++envReads; }
void limitRecordingDeadlines() { ++deadlines; }
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
#define LOGD(...) ((void)0)
#include "save.inc"

struct Change {
  const char* key;
  std::vector<uint8_t> bytes;
  bool (*applied)();
};
const Change changes[]={
  {"bs",{2,proto::CMD_SET_RADIO,100,0},[]{return S.beaconS==100;}},
  {"dbg",{2,proto::CMD_SET_DEBUG,0},[]{return !S.debug && !dlog::verbose;}},
  {"tempOff",{2,proto::CMD_TEMP_OFFSET,0x71,0xfd},[]{return S.tempOffset100==-655 && sensors::temperature==-655;}},
  {"tz",{2,proto::CMD_SET_TIME,0x80,0x3b,0xb1,0x6a,0x4a,0x01},[]{return S.tzMin==330;}}
};
uint8_t issue(const Change& change) {
  proto::Command c{};
  auto res=proto::decodeCommand(change.bytes.data(),change.bytes.size(),c);
  assert(res==proto::ACK_OK);
  switch (c.code) {
#include "single.inc"
    default: assert(false);
  }
  return res;
}
void reset() {
  g_prefs={};
  g_prefs.putUChar("gm",logic::GPS_PULSE);
  reboot();
  // Another key could not be read at startup. A command must not overwrite it.
  S.gpsMode=logic::GPS_ALWAYS;
  envReads=deadlines=0;
}

int main() {
  for (const auto& change:changes) {
    reset();
    g_prefs.denyWrite=change.key;
    const auto ack=issue(change);
    printf("%s: write refused, ACK=%u changed=%u put calls=%zu\n",change.key,ack,
           change.applied(),g_prefs.writes.size());
    reset();
    for(unsigned i=0;i<1000;++i) assert(issue(change)==proto::ACK_OK);
    assert(envReads==(change.bytes[1]==proto::CMD_TEMP_OFFSET?1u:0u));
    assert(deadlines==(change.bytes[1]==proto::CMD_SET_RADIO?1u:0u));
    assert(g_prefs.writes.size()==1);
    printf("%s: 1000 commands, put calls=%zu stored GPS mode=%u\n",change.key,
           g_prefs.writes.size(),g_prefs.getUChar("gm",255));
  }
  fflush(stdout);
  for (const auto& change:changes) {
    for (auto fault:{Preferences::Refuse,Preferences::LostAck,Preferences::NoChange,Preferences::Unreadable}) {
      reset();
      assert(!change.applied());
      g_prefs.fault=fault;
      g_prefs.hit=1;
      assert(issue(change)==proto::ACK_BUSY && !change.applied() && !envReads && !deadlines);
      assert(g_prefs.writes.size()==1 && g_prefs.writes.front()==change.key);
      g_prefs.restart();
      assert(issue(change)==proto::ACK_OK && change.applied());
      const bool stored=fault==Preferences::LostAck || fault==Preferences::Unreadable;
      assert(g_prefs.writes.size()==(stored?0u:1u));
      assert(g_prefs.getUChar("gm",255)==logic::GPS_PULSE);
      g_prefs.writes.clear();
      for (unsigned i=0;i<1000;++i) assert(issue(change)==proto::ACK_OK);
      assert(g_prefs.writes.empty());
      reboot();
      assert(change.applied() && S.gpsMode==logic::GPS_PULSE);
    }
    reset();
    g_prefs.available=false;
    assert(issue(change)==proto::ACK_BUSY && !change.applied());
    reset();
    g_prefs.fault=Preferences::PowerLoss;
    g_prefs.hit=1;
    try { issue(change); assert(false); } catch(const Preferences::Cut&) {}
    reboot();
    assert(change.applied() && S.gpsMode==logic::GPS_PULSE);
    assert(issue(change)==proto::ACK_OK && g_prefs.writes.empty());
  }
  puts("PASS: 4 settings, write refusal, lost ACK, false success, failed readback, unavailable NVS, simulated reboot");
}
