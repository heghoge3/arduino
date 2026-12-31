#include "host.h"

static void pending(bool beacon,uint32_t start){
  host.now=start;
  if (beacon) radio::beacon({});
  else radio::openWindow({},false);
  assert(!radio::idleForSleep());
  host.now+=beacon ? BEACON_BURST_MS : WINDOW_MS;
  // GAP has accepted a client. No peers have reached the server callback yet.
  host.active=false;
  host.pending=true;
  radio::poll();
  assert(radio::state()==radio::State::OFF && !radio::idleForSleep());
  assert(!radio::settledForSleep(host.now+350));
  const auto starts=host.starts;
  radio::openWindow({},false);
  radio::beacon({});
  assert(starts==host.starts);
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  host.linked=true;
  host.pending=false;
  server.callback->onConnect(&server,&desc);
  assert(radio::connected() && radio::secured() && !radio::idleForSleep());
  radio::disconnect();
  host.linked=false;
  server.callback->onDisconnect(&server,&desc);
  assert(!radio::idleForSleep());
  radio::poll();
  assert(radio::idleForSleep());
  assert(!radio::settledForSleep(host.now+349));
  assert(radio::settledForSleep(host.now+350));
}

int main(){
  assert(radio::idleForSleep() && !radio::started());
  for(uint32_t base : {0u,UINT32_MAX-17})
    for(bool beacon : {true,false}) pending(beacon,base);
  puts("PASS: GAP client blocks automatic sleep before server callback");
}
