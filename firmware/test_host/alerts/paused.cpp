#include "logic.h"
#include "kilometer_bell.h"
#include "sensors.h"
#include "sound_events.h"
#include <cassert>
#include <cstdio>
#include <initializer_list>

constexpr uint8_t SD=proto::AL_SD_ERROR, low=proto::AL_LOW_BATT, crit=proto::AL_CRIT_BATT;
struct { logic::Alerts alerts; uint8_t spoofMaskLast=0; } P;
struct { uint32_t now; sensors::Power pwr; walking::KilometerBell kilometerBell; } N;
bool g_incompleteRestore=false,g_sdError=false,g_storageReady=false;
uint32_t g_tick=0;
struct {
  uint32_t utc;
  bool card,link;
  unsigned sends,windows,alarms,published,drawn;
  uint8_t active,fresh,percent;
} board;
#define LOGI(...) ((void)0)
uint32_t millis(){ return board.utc*1000u; }
namespace clockx { uint32_t now(){ return board.utc; } }
namespace storage { bool sdOk(){ return board.card; } }
namespace ui {
void play(polimer_sounds::Id id){ assert(id==polimer_sounds::Id::Sd); ++board.alarms; }
void draw(bool periodic){ assert(periodic); ++board.drawn; }
}
namespace radio {
bool connected(){ return board.link; }
void openWindow(proto::Beacon b,bool pairing){
  assert(!pairing && !board.link && (b.alerts&SD));
  ++board.windows;
}
}
proto::Beacon makeBeacon(){
  proto::Beacon b{};
  b.alerts=P.alerts.unacked();
  return b;
}
bool paused=true;
bool measurementsPaused(){ return paused; }
void publishReadings(){ ++board.published; }
void sendPacketEvent(const uint8_t* b,size_t n){
  assert(n==10 && b[0]==proto::VERSION && b[1]==proto::MSG_ALERT);
  board.active=b[6]; board.fresh=b[7];
  board.percent=b[8];
  assert(board.active==P.alerts.active());
  ++board.sends;
}
#include "paused.inc"
void ack(uint8_t bits){
  proto::Command c{};
  c.flag=bits;
  switch (proto::CMD_ACK_ALERT) {
#include "ack.inc"
    default: assert(false);
  }
}
void tick(){
  ++board.utc;
  secondTick(1000);
  assert(board.published==board.drawn && board.sends==board.alarms);
  assert(board.windows==(board.link ? 0u : board.alarms));
}
void run(bool link,bool seen,uint8_t battery,bool seenBattery,uint32_t base){
  board={}; P={}; N={};
  board.link=link; board.utc=base;
  N.pwr.pct=255; // paused wake, no current measurement
  P.alerts.update(base,battery);
  if(seenBattery) ack(battery);
  g_storageReady=true;
  tick();
  assert(board.active==(battery|SD) && board.fresh==SD && board.sends==1 && board.percent==255);
  if(seen) ack(SD);
  // A sleeping card is unknown, even when the previous boot's flags were lost.
  g_storageReady=false;
  tick();
  assert(P.alerts.active()==(battery|SD));
  g_storageReady=true; board.card=true;
  g_incompleteRestore=true; tick(); g_incompleteRestore=false;
  g_sdError=true; tick(); g_sdError=false;
  assert(P.alerts.active()==(battery|SD) && board.sends==1);
  // Recovery at a repeat boundary must not sound a stale battery measurement.
  board.utc=base+600;
  tick();
  if(P.alerts.active()!=battery)
    std::fprintf(stderr,"mounted=1, active=0x%02x instead of 0x%02x after successful retry\n",
                 P.alerts.active(),battery);
  assert(P.alerts.active()==battery && P.alerts.unacked()==(seenBattery ? 0 : battery));
  assert(board.sends==1);
  // A second fault after successful recovery is fresh, even after an ACK.
  board.card=false; tick();
  assert(board.sends==2 && board.fresh==SD && board.active==(battery|SD));
  ack(battery|SD);
  board.utc+=3600; tick();
  assert(!P.alerts.unacked() && board.sends==2);
  board.card=true; tick();
  assert(P.alerts.active()==battery && !P.alerts.unacked() && board.sends==2);
}
void alertPercent(sensors::Power power,uint8_t expected,bool onPause=false){
  board={}; P={}; N={};
  board.link=true;
  N.pwr=power;
  paused=onPause;
  updateAlerts(SD);
  if(board.percent!=expected)
    std::fprintf(stderr,"ALERT V=%.1f ok=%d pause=%d raw=%u sent=%u expected=%u\n",
                 power.voltage,power.ok,onPause,power.pct,board.percent,expected);
  assert(board.percent==expected && board.sends==1 && board.fresh==SD);
  N.now+=600;
  updateAlerts(SD);
  assert(board.percent==expected && board.sends==2 && !board.fresh);
  paused=true;
}
void powerCases(){
  sensors::Power missing{false,NAN,NAN,0,false};
  battery::Level level{};
  missing.estimatePercent(level,100,180);
  assert(missing.pct==100);
  alertPercent(missing,255);
  for(unsigned i=0;i<=100;++i){
    const sensors::Power measured{true,3.8f,10,uint8_t(i),false};
    alertPercent(measured,uint8_t(i));
    alertPercent(measured,255,true);
    alertPercent({false,3.8f,10,uint8_t(i),false},255);
  }
  for(const float volts:{0.f,1.5f,6.1f,NAN}){
    sensors::Power p{true,volts,0,0,false};
    p.checkUsbInput(true);
    battery::Level level{};
    p.estimatePercent(level,100,180);
    assert(!p.batteryKnown());
    alertPercent(p,255);
  }
  std::puts("PASS: 308 fresh and 308 repeated ALERT payloads, measured, missing, USB and pause");
}
int main(){
  powerCases();
  unsigned cases=0;
  for(bool link:{false,true}) for(bool seen:{false,true})
    for(uint8_t bits:{uint8_t(0),low,uint8_t(low|crit)}) for(bool seenBattery:{false,true})
      for(uint32_t base:{1790000000u,UINT32_MAX-400}){
        run(link,seen,bits,seenBattery,base);
        ++cases;
      }
  std::printf("PASS: %u paused SD recovery cases, alarm repeats, ACK, second failure and rollover\n",cases);
}
