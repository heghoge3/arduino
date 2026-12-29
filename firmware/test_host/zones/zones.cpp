#include "Arduino.h"
#include "SD.h"
#include "Preferences.h"
#include "nvs.h"
#include "setting_store.h"
#include "storage.h"
#include "blacklist_defaults.h"
#include "app.h"
#include <cassert>
#include <cstdio>

Preferences g_prefs;
Persist P;
Snapshot N;
bool g_sdError;
void ensureStorage() {}
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
#define LOGE(...) ((void)0)
#include "load.inc"

namespace {
constexpr char path[]="/blacklist.json";
constexpr proto::BlEntry known{600346000,305693000,1000};
constexpr proto::BlEntry other{-234567891,-1741212345,350};
uint8_t issue(const proto::BlEntry* items=&known,uint8_t count=1,bool current=true) {
  proto::Command c{};
  c.code=current?proto::CMD_BLACKLIST_V2:proto::CMD_BLACKLIST;
  c.blCount=count;
  for(uint8_t i=0;i<count;++i) c.bl[i]=items[i];
  uint8_t res=proto::ACK_OK;
  switch(c.code) {
#include "set.inc"
    default:assert(false);
  }
  return res;
}
bool previous() { return P.spoof.blacklisted(other.lat7/1e7,other.lon7/1e7); }
bool inner() { return P.spoof.blacklisted(60.0346,30.5693); }
bool outer() { return P.spoof.blacklisted(60.0546,30.5693); } // 2.2 km
void reboot() {
  P=Persist();
  N=Snapshot{};
  g_prefs.restart();
  loadBlacklist();
}
void start() {
  SD=FakeSD{};
  g_prefs=Preferences{};
  g_sdError=false;
  assert(storage::begin());
  assert(issue(&other,1,false)==proto::ACK_OK);
  reboot();
  assert(previous() && !inner());
  SD.mutations=SD.attempts=SD.reads=0;
  g_prefs.restart();
}
void evidence() {
  start();
  SD.shortWrite=1;
  auto ack=issue();
  bool old=previous();
  reboot();
  printf("short write: ACK=%d previous=%d cold previous=%d\n",ack,old,previous());
  start();
  SD.failCreate=1;
  ack=issue();
  printf("open failure: ACK=%d previous=%d recording blocked=%d\n",ack,previous(),g_sdError);
  start();
  g_prefs.denyWrite="blV2";
  ack=issue();
  old=previous();
  reboot();
  printf("refused format: ACK=%d previous=%d cold previous=%d outer=%d\n",ack,old,previous(),outer());
  start();
  assert(issue(nullptr,0)==proto::ACK_OK);
  reboot();
  printf("empty list after boot: defaults active=%d\n",inner());
  start();
  assert(issue()==proto::ACK_OK);
  SD.mutations=SD.attempts=0;
  g_prefs.restart();
  for(unsigned i=0;i<1000;++i) assert(issue()==proto::ACK_OK);
  printf("1000 identical commands: SD writes=%u mutations=%u NVS put=%zu\n",SD.attempts,SD.mutations,g_prefs.writes.size());
  fflush(stdout);
}
void good() {
  assert(!previous() && inner() && !outer());
}
void coldRetry() {
  reboot();
  assert(issue()==proto::ACK_OK);
  good();
  reboot();
  good();
}

constexpr char root[]="/vbgzone";
const char* const workNames[]={"/vbgzone/owner.a","/vbgzone/owner.b","/vbgzone/write.tmp",
                               "/vbgzone/old1.tmp","/vbgzone/old2.tmp"};
const char* const formerNames[]={"/vbgbl.tmp","/vbgbl1.tmp","/vbgbl2.tmp"};
const FakeSD::Bytes foreign={'n','o','t',' ','o','u','r','s',0,255};
void fresh() {
  SD=FakeSD{};
  g_prefs=Preferences{};
  g_sdError=false;
  assert(storage::begin());
  const String old="[[-23.4567891,-174.1212345,350]]";
  SD.data[path]={old.begin(),old.end()};
  for (const char* file:formerNames) SD.data[file]=foreign;
  reboot();
  assert(previous() && !inner());
  SD.mutations=SD.attempts=SD.reads=0;
}
void protectedFiles() {
  for (const char* file:formerNames) assert(SD.data.at(file)==foreign);
}
void collisions() {
  fresh();
  SD.data[root]=foreign;
  auto files=SD.data;
  assert(issue()==proto::ACK_BUSY && files==SD.data);
  // No workspace or marker is required to acknowledge a matching list.
  assert(issue(&other,1,false)==proto::ACK_OK && files==SD.data && !SD.mutations);
  for(unsigned i=0;i<5;++i) {
    for(bool marked:{false,true}) {
      fresh();
      assert(SD.mkdir(root));
      if (marked) {
        assert(issue()==proto::ACK_OK);
        assert(issue(&other,1,false)==proto::ACK_OK);
      }
      SD.data[workNames[i]]=foreign;
      files=SD.data;
      SD.mutations=0;
      assert(issue()==proto::ACK_BUSY && previous() && !inner());
      assert(files==SD.data && !SD.mutations);
      protectedFiles();
    }
    fresh();
    assert(SD.mkdir(root));
    SD.data[workNames[i]]={'[',']'}; // valid JSON but not a reserved directory
    files=SD.data;
    assert(issue()==proto::ACK_BUSY && files==SD.data);
    fresh();
    assert(SD.mkdir(root) && SD.mkdir(workNames[i]));
    files=SD.data;
    assert(issue()==proto::ACK_BUSY && files==SD.data && SD.dirs.count(workNames[i]));
  }
  // An unowned backup must not be interpreted on a card with no main file.
  fresh();
  assert(SD.mkdir(root));
  SD.data[workNames[3]]=SD.data.at(path);
  SD.data.erase(path);
  files=SD.data;
  reboot();
  assert(inner() && outer() && !previous() && files==SD.data);
  assert(issue()==proto::ACK_BUSY && files==SD.data);
  // Only a complete, readable marker may authorise work. Its mere presence
  // or a matching prefix is not sufficient with occupied temporary names.
  fresh();
  assert(SD.mkdir(root));
  SD.data[workNames[0]]={'P','O','L'};
  SD.data[workNames[2]]={'[',']'};
  files=SD.data;
  assert(issue()==proto::ACK_BUSY && files==SD.data);
  printf("PASS workspace: all 3 root names untouched, root collision, 5 work names as files and dirs, invalid and missing ownership\n");
}

void firstSetup() {
  fresh();
  assert(issue()==proto::ACK_OK);
  const unsigned total=SD.mutations;
  const auto tag=SD.data.at(workNames[0]);
  for (unsigned cut=1;cut<=total;++cut) {
    fresh();
    SD.cutAfter=cut;
    try { issue(); assert(false); } catch (const FakeSD::Cut&) {}
    SD.cutAfter=0;
    protectedFiles();
    reboot();
    if (!previous()) good();
    coldRetry();
    protectedFiles();
  }
  unsigned partial=0;
  for(unsigned marker:{0u,1u}) for (size_t size=0;size<tag.size();++size) {
    fresh();
    assert(SD.mkdir(root));
    const auto old=FakeSD::Bytes(tag.begin(),tag.begin()+size);
    SD.data[workNames[marker]]=old;
    coldRetry();
    assert(SD.data.at(workNames[marker])==old && SD.data.at(workNames[1-marker])==tag);
    protectedFiles();
    ++partial;
  }
  for(unsigned fault=0;fault<8;++fault) {
    fresh();
    switch(fault) {
      case 0: SD.failMkdir=true; break;
      case 1: SD.shortWrite=1; break;
      case 2: SD.dropOnWrite=1; break;
      case 3: SD.partial=5; break;
      case 4: SD.underreport=true; break;
      case 5: SD.shortRead=2; break;
      case 6: SD.failCreate=1; break;
      case 7: SD.refuseFurtherWrites=true; break;
    }
    assert(issue()==proto::ACK_BUSY && previous() && !inner());
    SD.failMkdir=SD.refuseFurtherWrites=false;
    coldRetry();
    protectedFiles();
  }
  printf("PASS first setup: %u power cuts, %u partial markers preserved, 8 setup failures followed by successful retry\n",total,partial);
}

void refusal() {
  for(unsigned fault=0;fault<17;++fault) {
    start();
    switch(fault) {
      case 0: SD.failCreate=1; break;
      case 1: SD.shortWrite=1; break;
      case 2: SD.shortWrite=2; break;
      case 3: SD.shortWrite=3; break;
      case 4: SD.dropOnWrite=1; break;
      case 5: SD.dropOnWrite=2; break;
      case 6: SD.dropOnWrite=3; break;
      case 7: SD.shortRead=1; break;
      case 8: SD.shortRead=2; break;
      case 9: SD.shortRead=5; break;
      case 10: SD.failRename=1; break;
      case 11: SD.failRename=2; break;
      case 12: g_prefs.denyWrite="blV2"; break;
      case 13: g_prefs.denyRead="blV2"; break;
      case 14: g_prefs.available=false; break;
      case 15: SD.underreport=true; break;
      case 16: SD.refuseFurtherWrites=true; break;
    }
    assert(issue()==proto::ACK_BUSY && previous() && !inner() && !g_sdError);
    SD.refuseFurtherWrites=false;
    reboot();
    // Only the final confirmation read can fail after full publication.
    if (fault==9) good();
    else assert(previous() && !inner());
    coldRetry();
  }
  for(auto fault:{Preferences::Refuse,Preferences::LostAck,Preferences::NoChange,Preferences::Unreadable}) {
    start();
    g_prefs.fault=fault;
    g_prefs.hit=1;
    assert(issue()==proto::ACK_BUSY && previous() && !inner() && !g_sdError);
    reboot();
    assert(previous() && !inner());
    coldRetry();
  }
  start();
  g_sdError=true;
  assert(issue()==proto::ACK_OK && g_sdError);
  SD.failCreate=1;
  assert(issue(&other)==proto::ACK_BUSY && g_sdError);
}

void roundTrip() {
  proto::BlEntry values[proto::MAX_BLACKLIST];
  for (uint8_t i=0;i<proto::MAX_BLACKLIST;++i)
    values[i]={-900000000+123*i,1800000000-121*i,uint16_t(50000-i)};
  values[0]={900000000,-1800000000,100};
  values[1]={-900000000,1800000000,50000};
  for(unsigned i=0;i<=proto::MAX_BLACKLIST;++i) {
    start();
    assert(issue(values,i)==proto::ACK_OK);
    reboot();
    assert(!previous() && !inner());
    const auto& file=SD.data.at(path);
    const String json(file.begin(),file.end());
    proto::BlEntry decoded[proto::MAX_BLACKLIST];
    uint8_t count=0;
    assert(blacklistdefaults::parse(json.c_str(),decoded,count) && count==i);
    for(unsigned j=0;j<count;++j) {
      const auto& a=decoded[j];
      const auto& b=values[j];
      assert(a.lat7==b.lat7 && a.lon7==b.lon7 && a.radiusM==b.radiusM);
    }
    SD.mutations=0;
    assert(issue(values,i)==proto::ACK_OK && !SD.mutations && g_prefs.writes.empty());
  }
  start();
  assert(issue(&known,1,false)==proto::ACK_OK);
  reboot();
  assert(inner() && outer());
  coldRetry();
  assert(issue(&known,1,false)==proto::ACK_OK);
  reboot();
  assert(inner() && outer());
  SD.data[path].assign(8193,' ');
  SD.mutations=0;
  assert(issue()==proto::ACK_BUSY && !SD.mutations);
  SD.data[path]={'[',']','\0','['};
  reboot();
  assert(inner() && outer());
  coldRetry();
}

void oldRaw(bool current) {
  start();
  const String raw="[\n  [60.0346000,30.5693000,1000]\n]";
  SD.data[path]={raw.begin(),raw.end()};
  g_prefs.putBool("blV2",current);
  reboot();
  assert(inner() && outer()!=current && !previous());
  SD.mutations=0;
}

void cuts() {
  unsigned cuts=0;
  for(bool oldVersion:{false,true}) {
    oldRaw(oldVersion);
    assert(issue(&other,1,!oldVersion)==proto::ACK_OK);
    const auto total=SD.mutations;
    for(unsigned cut=1;cut<=total+1;++cut) {
      oldRaw(oldVersion);
      if (cut<=total) SD.cutAfter=cut;
      else { g_prefs.fault=Preferences::PowerLoss; g_prefs.hit=1; }
      try { issue(&other,1,!oldVersion); assert(false); }
      catch (const FakeSD::Cut&) { assert(cut<=total); }
      catch (const Preferences::Cut&) { assert(cut>total); }
      ++cuts;
      SD.cutAfter=0;
      reboot();
      if (previous()) assert(!inner());
      else assert(inner() && outer()!=oldVersion);
      assert(issue(&other,1,!oldVersion)==proto::ACK_OK);
      reboot();
      assert(previous() && !inner());
    }
  }
  // Old firmware replaced the file after interruption. Never restore stale
  // backup contents over a primary written by a different version.
  start();
  SD.failRename=2;
  assert(issue()==proto::ACK_BUSY);
  SD.data[path]={'[',']'};
  const auto files=SD.data;
  reboot();
  assert(!inner() && !previous() && SD.data==files);
  assert(issue(nullptr,0)==proto::ACK_OK && SD.data==files);
  // A leftover backup after successful publication is harmless.
  start();
  SD.failRemove=1;
  assert(issue()==proto::ACK_OK);
  reboot();
  good();
  assert(issue(&other)==proto::ACK_OK);
  reboot();
  assert(previous());
  printf("PASS: %u cuts across SD and NVS, both legacy interpretations, older firmware and stale backup\n",cuts);
}
}
int main() {
  evidence();
  assert(!SD.mutations && g_prefs.writes.empty());
  collisions();
  firstSetup();
  refusal();
  roundTrip();
  cuts();
  puts("PASS: 21 failures with retry, preserve unrelated SD fault, 0..24 entries, both versions, 1000 repeats");
}
