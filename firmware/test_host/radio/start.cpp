#include "host.h"

static void launch(bool manual){
  if (manual) radio::openWindow({},true);
  else radio::beacon({});
}
static void retry(uint32_t base,bool manual,unsigned failures){
  host.now=base;
  host.failStarts=failures;
  const auto starts=host.starts;
  launch(manual);
  const uint32_t first=manual?250:50;
  const uint32_t second=manual?1000:150;
  const auto limit=manual?WINDOW_MS:BEACON_BURST_MS;
  for (uint32_t t=0;t<=second;++t) {
    host.now=base+t;
    radio::poll();
    assert(host.now==base+t);
    const auto attempts=1u+unsigned(t>=first)+unsigned(t>=second);
    const bool running=attempts>failures;
    assert(host.starts-starts==(running?failures+1:attempts));
    assert(host.active==running && radio::windowOpen()==(manual && running));
    assert(radio::pairingOpen()==(manual && running));
  }
  if (failures>=3) {
    assert(!host.active && radio::state()==radio::State::OFF);
    assert(radio::settledForSleep(host.now+350));
  } else {
    assert(host.active && host.minInterval==(manual?160:80));
    assert(host.maxInterval==(manual?176:96));
    host.now=base+limit-1;
    radio::poll();
    assert(host.active);
  }
  host.now=base+limit;
  radio::poll();
  assert(radio::state()==radio::State::OFF && !host.active && !radio::pairingOpen());
}
static void cancel(bool manual){
  host.now=500;
  host.failStarts=1;
  launch(manual);
  radio::shutdown();
  const auto starts=host.starts;
  host.now+=2000;
  radio::poll();
  assert(!host.active && !radio::pairingOpen() && host.starts==starts);
}
static void delayedPoll(bool manual){
  host.now=UINT32_MAX-40;
  host.failStarts=1;
  launch(manual);
  const auto starts=host.starts;
  host.now+=manual?WINDOW_MS:BEACON_BURST_MS;
  radio::poll();
  assert(!host.active && !radio::pairingOpen() && host.starts==starts);
}
static void pendingAlarm(){
  host.now=1000;
  host.failStarts=1;
  launch(true);
  host.now+=100;
  proto::Beacon b{};
  b.alerts=proto::AL_SD_ERROR;
  radio::openWindow(b,false);
  assert(!radio::windowOpen());
  host.now+=150;
  radio::poll();
  assert(radio::pairingOpen() && uint8_t(host.payload.at(6))&b.alerts);
  host.now=1000+WINDOW_MS;
  radio::poll();
  assert(!radio::pairingOpen() && radio::windowOpen());
  host.now+=100;
  radio::poll();
  assert(!host.active && !radio::windowOpen());
}
static void connect(){
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  host.active=false;host.linked=true;
  server.callback->onConnect(&server,&desc);
}
static void quickLink(bool manual,bool second){
  host.now=900;
  host.duringStart=connect;
  host.failStarts=second;
  launch(manual);
  if (second) {host.now+=250;radio::poll();}
  assert(!host.active && radio::connected() && radio::secured());
  assert(radio::g_pairing==manual);
  radio::disconnect();
  host.linked=false;
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  server.callback->onDisconnect(&server,&desc);
  radio::poll();
  assert(!host.active && radio::state()==radio::State::OFF);
}
int main(){
  for(uint32_t base:{0u,UINT32_MAX-50,UINT32_MAX-250})
    for (bool manual:{true,false}) for(unsigned failures:{0,1,2,3,100}) retry(base,manual,failures);
  for(bool manual:{true,false}) {
    cancel(manual);
    delayedPoll(manual);
    for(bool second:{false,true}) quickLink(manual,second);
  }
  pendingAlarm();
  puts("PASS: bounded nonblocking starts preserve original deadlines, updated data and fast connections");
}
