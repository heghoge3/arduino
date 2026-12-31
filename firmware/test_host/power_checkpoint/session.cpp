#include "battery_forecast.h"
#include "power_off.h"
#include <cassert>
#include <cstdio>
#include <cstring>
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
using nvs_handle_t=unsigned;
constexpr int NVS_READONLY=0,ESP_OK=0,ESP_ERR_NVS_NOT_FOUND=1;
bool openFault=false;
unsigned handles=0;
int nvs_open(const char* ns,int mode,nvs_handle_t* h) {
  assert(!strcmp(ns,"vabu") && mode==NVS_READONLY);
  if(openFault) return 2;
  *h=1;
  ++handles;
  return ESP_OK;
}
void nvs_close(nvs_handle_t h){ assert(h==1 && handles==1); --handles; }
int nvs_get_blob(nvs_handle_t h,const char* key,void* dest,size_t* n) {
  assert(h==1 && handles==1);
  if(g_prefs.unreadable==key)return 3;
  if(!g_prefs.data.count(key))return ESP_ERR_NVS_NOT_FOUND;
  auto size=g_prefs.getBytes(key,dest,*n);
  if(!size)return 4;
  *n=size;
  return ESP_OK;
}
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
    assert(g_prefs.data.count("load-v2")==unsigned(remaining==5));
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
    assert(!saveSession() && !g_prefs.data.count("load-v2"));
  }
}

void readProfile() {
  for(int mode=0;mode<=9;++mode) {
    setup();
    auto current=P.dischargeAverage.profile();
    battery::LegacyLoadProfile legacy{};
    legacy.all.add(85,120000);
    if(mode==3) current.version=3;
    if(mode==5) current.all.next=24;
    if(mode==8) legacy.version=99;
    if(mode<6) g_prefs.putBytes("load-v2",&current,sizeof(current)-(mode==4));
    if(mode!=9) g_prefs.putBytes("load-v1",&legacy,sizeof(legacy));
    auto original=g_prefs.data;
    const bool allowed=mode==0 || mode==6 || mode==9;
    g_prefs.writes.clear();
    openFault=mode==1;
    if(mode==2) g_prefs.unreadable="load-v2";
    if(mode==7) g_prefs.unreadable="load-v1";
    P.dischargeAverage={};
    restoreLoadProfile();
    assert(!handles && g_prefs.writes.empty());
    assert(P.dischargeAverage.averageMa()==(mode==0?40.f:mode==6?85.f:0.f));
    for(unsigned t=0;t<3700;++t){
      P.dischargeAverage.observe(20,1000,false,false,4.0f,90);
      if(t%60==59){
        battery::DischargeAverage wake{};
        std::memcpy(&wake,&P.dischargeAverage,sizeof(wake));
        P.dischargeAverage=wake;
      }
      saveLoadProfile();
    }
    saveLoadProfile(true);
    assert(P.dischargeAverage.state()==battery::Forecast::Ready);
    if(!allowed)assert(g_prefs.data==original && g_prefs.writes.empty());
    else {
      assert(!g_prefs.writes.empty() && g_prefs.data.count("load-v2"));
      if(mode!=9)assert(g_prefs.data["load-v1"]==original["load-v1"]);
    }
    openFault=false;
  }
}

void day(bool fail) {
  setup();
  if (fail)g_prefs.deny="load-v2";
  for(unsigned t=60;t<=86400;++t) {
    if(t>60)P.dischargeAverage.observe(40+t%3,1000,true,false,3.90f,70);
    saveLoadProfile();
  }
  assert(g_prefs.writes.size()==96);
  assert(saveSession());
  assert(g_prefs.writes.size()==101 && g_prefs.writes.back()=="load-v2");
  assert(g_prefs.data.count("load-v2")==unsigned(!fail));
  assert(!P.dischargeAverage.needsSave(true));
}
} // namespace
int main(){
  mandatoryFirst();
  day(false);
  day(true);
  readProfile();
  puts("PASS: 10 power history scenarios, including 61 warm resumes and final OFF each");
  puts("PASS: OFF write priority, failed readbacks, 96 daily attempts + one final profile");
}
