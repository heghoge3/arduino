#include "host.h"
#include "logic.h"
#include "sensors.h"
#include "sound_events.h"
struct { logic::Alerts alerts; uint8_t spoofMaskLast=0; } P;
struct { uint32_t now; sensors::Power pwr; } N;
namespace ui {void play(polimer_sounds::Id){}}
proto::Beacon makeBeacon(){
  proto::Beacon b{};
  b.alerts=P.alerts.active();
  return b;
}
bool measurementsPaused(){ return false; }
void sendPacketEvent(const uint8_t* b,size_t n){
  assert(n==10 && b[8]==6);
}
#include "alerts.inc"

void alertDuringPair(uint32_t base,uint32_t offset,uint8_t alert){
  P={};N.now=1000;N.pwr={true,3.5f,60,6,false};
  host.now=base;
  radio::openWindow(makeBeacon(),true);
  assert(radio::pairingOpen() && host.active);
  host.now=base+offset;
  N.now+=offset/1000;
  const auto starts=host.starts;
  updateAlerts(alert);
  assert(radio::pairingOpen() && host.active);
  assert(host.starts==starts);
  assert(uint8_t(host.payload.at(5))&proto::B_WINDOW);
  assert(uint8_t(host.payload.at(6))&alert);
  host.now=base+WINDOW_MS-1;
  radio::poll();
  assert(radio::pairingOpen());
  ++host.now;
  radio::poll();
  assert(!radio::pairingOpen());
  assert(radio::windowOpen() && host.active);
  host.now=base+offset+WINDOW_MS-1;
  radio::poll();
  assert(radio::windowOpen() && !radio::pairingOpen());
  ++host.now;
  radio::poll();
  assert(radio::state()==radio::State::OFF && !host.active);
}

void handshakeBoundary(int elapsed){
  const uint32_t base=UINT32_MAX-400;
  host.now=base;
  radio::openWindow({},true);
  host.now=base+90000;
  radio::openWindow({},false);
  // A real connection can arrive between calls to poll().
  host.now=base+elapsed;
  host.active=false;host.linked=true;
  ble_gap_conn_desc desc;
  auto& server=NimBLEDevice::server;
  server.callback->onConnect(&server,&desc);
  assert(radio::connected() && radio::g_pairing==(elapsed<int(WINDOW_MS)));
  radio::disconnect();
  host.linked=false;
  server.callback->onDisconnect(&server,&desc);
  radio::poll();
  assert(radio::state()==radio::State::OFF && !radio::pairingOpen());
}
void repeatedAlerts(){
  host.now=1000;
  radio::openWindow({},true);
  for(unsigned i=1;i<=119;++i){
    host.now=1000+i*1000;
    radio::openWindow({},false);
    assert(radio::pairingOpen());
  }
  host.now=121000;
  assert(!radio::pairingOpen());
  radio::poll();
  assert(radio::windowOpen());
  host.now=240000;
  radio::poll();
  assert(radio::state()==radio::State::OFF);
  radio::openWindow({},false);
  assert(!radio::pairingOpen());
  host.now+=WINDOW_MS;
  radio::poll();
  assert(!radio::windowOpen());
}

int main(){
  for (auto alert : {proto::AL_SD_ERROR,proto::AL_LOW_BATT,proto::AL_SPOOF})
    for (uint32_t offset : {1u,5000u,61000u,WINDOW_MS-1})
      for (uint32_t base : {0u,UINT32_MAX-90000}) alertDuringPair(base,offset,alert);
  repeatedAlerts();
  for (int d : {-1,0,1,1000}) handshakeBoundary(int(WINDOW_MS)+d);
  puts("PASS: automatic alerts retain only the original manual pairing time");
}
