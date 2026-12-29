#include "host.h"

static void interrupted(uint32_t base,bool manual,unsigned failures){
  host.now=base;
  host.failStarts=0;
  radio::openWindow({},manual);
  assert(host.active && radio::windowOpen());
  const auto starts=host.starts;
  host.now+=5000;
  radio::updateBeacon({});
  assert(host.starts==starts);
  host.active=false; // stack lost its advertising procedure
  assert(!radio::windowOpen() && !radio::pairingOpen());
  host.failStarts=failures;
  host.now+=5000;
  proto::Beacon b{};
  b.alerts=proto::AL_LOW_BATT;
  radio::updateBeacon(b);
  host.now+=250;
  radio::poll();
  host.now+=750;
  radio::poll();
  assert(host.starts==starts+(failures<3?failures+1:3));
  if(failures<3) {
    assert(host.active && radio::windowOpen() && radio::pairingOpen()==manual);
    assert(uint8_t(host.payload.at(5))&proto::B_WINDOW);
    assert(uint8_t(host.payload.at(6))&b.alerts);
    host.now=base+WINDOW_MS-1;
    radio::poll();
    assert(host.active);
  } else assert(radio::state()==radio::State::OFF && !host.active);
  host.now=base+WINDOW_MS;
  radio::poll();
  assert(radio::state()==radio::State::OFF && !host.active && !radio::pairingOpen());
}
static void expiry(int delta,bool shortBeacon){
  host.now=UINT32_MAX-200;
  host.failStarts=0;
  if (shortBeacon) radio::beacon({});
  else radio::openWindow({},true);
  host.active=false;
  const auto stops=host.stops,starts=host.starts;
  host.now+=(shortBeacon?BEACON_BURST_MS:WINDOW_MS)+delta;
  radio::updateBeacon({});
  radio::poll();
  assert(!host.active && !radio::pairingOpen() && radio::state()==radio::State::OFF);
  assert(host.stops==stops && host.starts==starts);
}
static void pendingConnection(bool manual){
  host.now=1000;
  radio::openWindow({},manual);
  host.active=false;
  host.linked=true;
  const auto starts=host.starts;
  radio::updateBeacon({});
  radio::openWindow({},false);
  assert(host.starts==starts && !host.active);
  ble_gap_conn_desc desc;
  auto& server=NimBLEDevice::server;
  server.callback->onConnect(&server,&desc);
  assert(radio::secured() && !host.active);
  radio::disconnect();
  host.linked=false;
  server.callback->onDisconnect(&server,&desc);
  radio::poll();
}
int main(){
  for(uint32_t base:{0u,UINT32_MAX-2000})
    for(bool manual:{true,false}) for(unsigned failures:{0,1,2,3}) interrupted(base,manual,failures);
  for(int late:{0,1,5000})for(bool beacon:{true,false}) expiry(late,beacon);
  for(bool manual:{true,false}) pendingConnection(manual);
  puts("PASS: lost window resumes on the next refresh without extending pairing or duplicating a connection");
}
