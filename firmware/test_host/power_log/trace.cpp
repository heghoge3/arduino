#include "app.h"
#include "camp_sleep.h"
#include "dlog.h"
#include "gps.h"
#include "radio.h"
#include <cassert>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <string>

#define RTC_DATA_ATTR
Persist P;
Snapshot N;
hike::State H;
campsleep::Stats g_campStats{};
uint32_t g_maxParkGapMs=0;
bool g_storageReady=true;
struct {
  uint32_t getFreeHeap(){return 0;}
  uint32_t getMinFreeHeap(){return 0;}
  uint32_t getFreePsram(){return 0;}
} ESP;
namespace storage {
bool mounted=true;
bool sdOk(){ return mounted; }
uint32_t freeMb(){ return 100; }
bool canRead=true;
uint32_t capacity=100, calls=0;
bool readFreeMb(uint32_t& result){ ++calls; result=capacity; return canRead; }
}
namespace radio {
State state(){ return State::OFF; }
bool secured(){ return false; }
}
namespace gps {
const nmea::Parser& parser(){ static nmea::Parser p; return p; }
bool alive(){ return false; }
uint32_t onSeconds(){ return 0; }
}
namespace clockx { bool trusted(){ return true; } }
namespace sensors {
const Presence& presence(){ static Presence pr{}; return pr; }
}
struct {
  std::string text;
  void printf(const char* fmt,...){
    char buf[192];
    va_list args;
    va_start(args,fmt);
    vsnprintf(buf,sizeof(buf),fmt,args);
    va_end(args);
    text=buf;
  }
} Serial;
namespace dlog {
std::string logText;
bool debug(){ return true; }
uint32_t uptimeS(){ return N.now; }
Counters& counters(){ static Counters c{}; return c; }
void log(uint8_t,uint8_t,const char* fmt,...){
  char buf[192];
  va_list args;
  va_start(args,fmt);
  vsnprintf(buf,sizeof(buf),fmt,args);
  va_end(args);
  logText+=std::string(buf)+"\n";
}
}
#include "watch.inc"
void status(){
#include "status.inc"
}
void mode(logic::Power before){
#include "mode.inc"
}
bool has(const std::string& line,const std::string& part){
  return line.find(part)!=std::string::npos;
}
void messages(sensors::Power power,const std::string& expected){
  dlog::logText.clear();
  N.pwr=power;
  heartbeat();
  status();
  if(!has(dlog::logText," "+expected+" mAh="))
    std::fprintf(stderr,"expected %s, got %s%s",expected.c_str(),dlog::logText.c_str(),Serial.text.c_str());
  assert(has(dlog::logText," ENV ") || has(dlog::logText,"\nENV "));
  assert(has(dlog::logText," "+expected+" mAh="));
  assert(has(Serial.text," "+expected+" шаги="));
}
void transition(sensors::Power power){
  dlog::logText.clear();
  N.pwr=power;
  const auto before=P.power.state();
  P.power.update(++N.now,N.pwr.controlPercent(),0);
  if(before!=P.power.state()) mode(before);
  watchState();
}
int main(){
  g_campStats.shortPolls=35685;
  g_campStats.restPolls=29319;
  g_campStats.longPolls=108126;
  g_campStats.splitPolls=17000;
  g_campStats.envSkipped=100000;
  g_campStats.walkS=2220;
  g_campStats.recheckNaps=4500;
  g_campStats.recheckLate=1;
  P.deepLastMs=51808;
  P.deepSamples=765;
  P.deepLastMa=10;
  g_storageReady=false;
  heartbeat();
  assert(has(dlog::logText," sd=idle ") && !storage::calls);
  assert(has(dlog::logText," split=17000 skip=100000\n"));
  assert(has(dlog::logText," mA=10.0 walkLS=2220s late=0/1\n"));
  assert(has(dlog::logText," recheck=4500\n"));
  unsigned rows=0;
  for (size_t at=0;at<dlog::logText.size();) {
    auto newline=dlog::logText.find('\n',at);
    assert(newline!=std::string::npos);
    if (rows>=5) assert(newline-at<=proto::MAX_LOG_TEXT);
    ++rows;
    at=newline+1;
  }
  assert(rows==8);
  puts("PASS: energy counters fit the existing eight heartbeat rows without extra SD operations");
  g_storageReady=true;
  storage::mounted=false;
  dlog::logText.clear();
  heartbeat();
  assert(has(dlog::logText," sd=mount ") && !storage::calls);
  storage::mounted=true;
  storage::canRead=false;
  dlog::logText.clear();
  heartbeat();
  assert(has(dlog::logText," sd=io ") && storage::calls==1);
  storage::canRead=true;
  storage::capacity=0;
  dlog::logText.clear();
  heartbeat();
  assert(has(dlog::logText," sd=0M ") && storage::calls==2);
  storage::capacity=100;
  dlog::logText.clear();
  heartbeat();
  assert(has(dlog::logText," sd=100M ") && storage::calls==3);
  dlog::logText.clear();
  H.phase=hike::ACTIVE;
  P.recording=true;
  const sensors::Power good{true,3.8f,10,57,false};
  const sensors::Power usb{true,1.5f,0,0,true};
  const sensors::Power missing{false,NAN,NAN,100,false};
  messages(missing,"--");
  transition(good);
  transition({true,3.5f,50,12,false});
  assert(has(dlog::logText,"низкий заряд") && has(dlog::logText,"12%"));
  transition({true,3.3f,50,3,false});
  assert(has(dlog::logText,"критический заряд") && has(dlog::logText,"3%"));
  transition(missing);
  assert(P.power.critical() && !has(dlog::logText,"заряд в норме"));
  transition(usb);
  if(has(dlog::logText,"заряд в норме")) std::fprintf(stderr,"%s",dlog::logText.c_str());
  assert(!has(dlog::logText,"заряд в норме") && !has(dlog::logText,"%"));
  transition({true,3.5f,50,12,false});
  transition(good);
  assert(has(dlog::logText,"заряд в норме") && has(dlog::logText,"57%"));
  for(unsigned i=0;i<=100;++i)
    messages({true,3.8f,10,uint8_t(i),false},std::to_string(i)+"%");
  messages(usb,"--");
  P.recording=false;
  messages(good,"--");
  messages({false,NAN,NAN,255,false},"--");
  std::puts("PASS: 105 heartbeat and USB label pairs, low, critical, failed INA, floating USB and genuine recovery");
}
