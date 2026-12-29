#include "battery_forecast.h"
#include "power_off.h"
#include <cassert>
#include <cstdio>
#include <map>
#include <string>
#include <vector>

namespace {
#define LOGW(...) ((void)0)
hike::State H;
struct {
  uint32_t hikeStart=1790000000, lastPointTime=hikeStart+123;
  float usedMah=5.75f;
  bool recording=false;
  battery::DischargeAverage dischargeAverage;
} P;
struct Preferences {
  std::map<std::string,std::vector<uint8_t>> data;
  std::vector<std::string> writes;
  std::string deny, unreadable;
  unsigned remaining=UINT32_MAX;
  size_t putBytes(const char* key,const void* source,size_t size) {
    writes.push_back(key);
    if (!remaining || deny==key) return 0;
    --remaining;
    const auto* p=static_cast<const uint8_t*>(source);
    data[key]=std::vector<uint8_t>(p,p+size);
    return size;
  }
  size_t getBytes(const char* key,void* out,size_t cap) {
    auto entry=data.find(key);
    if (entry==data.end() || unreadable==key || entry->second.size()>cap) return 0;
    memcpy(out,entry->second.data(),entry->second.size());
    return entry->second.size();
  }
  size_t putBool(const char* key,bool value){return putBytes(key,&value,1);}
  size_t putULong(const char* key,uint32_t value){return putBytes(key,&value,sizeof(value));}
  bool getBool(const char* key,bool value){getBytes(key,&value,1);return value;}
  uint32_t getULong(const char* key,uint32_t value){getBytes(key,&value,sizeof(value));return value;}
} g_prefs;
#include "session.inc"

void setup() {
  g_prefs={};
  H={};
  H.phase=hike::ACTIVE;
  H.id=P.hikeStart;
  hike::seal(H);
  P.dischargeAverage={};
  for(unsigned i=0;i<60;++i)P.dischargeAverage.observe(40,1000,true,false,3.90f,70);
}

void mandatoryFirst() {
  // A finite number of writes can succeed before a persistent failure.
  // This is a fault model, not an estimate of actual NVS page capacity.
  for(unsigned remaining=0;remaining<=5;++remaining){
    setup();
    g_prefs.remaining=remaining;
    const bool saved=saveSession();
    assert(saved==(remaining>=4));
    assert(g_prefs.writes.size()<=5);
    assert(g_prefs.data.count("load-v1")==unsigned(remaining==5));
    if(!saved)continue;
    assert(H.phase==hike::RECOVERY && H.id==P.hikeStart && hike::valid(H));
    assert(g_prefs.getULong("last",0)==P.lastPointTime && !g_prefs.getBool("rec",true));
    EnergyCheckpoint energy{};
    assert(g_prefs.getBytes("energy",&energy,sizeof(energy))==sizeof(energy));
    assert(energy.hike==P.hikeStart && energy.used==P.usedMah);
  }
  for(const char* key : {"life","last","energy","rec"}) for(bool read : {false,true}) {
    setup();
    (read?g_prefs.unreadable:g_prefs.deny)=key;
    assert(!saveSession() && !g_prefs.data.count("load-v1"));
  }
}

void day(bool fail) {
  setup();
  if (fail)g_prefs.deny="load-v1";
  for(unsigned t=60;t<=86400;++t) {
    if(t>60)P.dischargeAverage.observe(40+t%3,1000,true,false,3.90f,70);
    saveLoadProfile();
  }
  assert(g_prefs.writes.size()==96);
  assert(saveSession());
  assert(g_prefs.writes.size()==101 && g_prefs.writes.back()=="load-v1");
  assert(g_prefs.data.count("load-v1")==unsigned(!fail));
  assert(!P.dischargeAverage.needsSave(true));
}
} // namespace
int main(){
  mandatoryFirst();
  day(false);
  day(true);
  puts("PASS: OFF write priority, failed readbacks, 96 daily attempts + one final profile");
}
