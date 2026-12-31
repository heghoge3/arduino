#include "host.h"

static void link(){
  host.active=false;
  host.linked=true;
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  server.callback->onConnect(&server,&desc);
}

static void drop(){
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  radio::disconnect();
  host.linked=false;
  server.callback->onDisconnect(&server,&desc);
  radio::poll();
  assert(radio::state()==radio::State::OFF && radio::idleForSleep());
}

static void expire(bool beacon,bool manual,bool pending) {
  if(beacon) radio::beacon({});
  else radio::openWindow({},false);
  assert(host.active);
  if(pending) {
    host.pending=true;
    host.active=false;
    assert(!radio::pauseAdvertising());
    link();
    host.pending=false;
  } else {
    host.duringStop=link;
    if(manual) assert(!radio::pauseAdvertising());
    else {
      host.now+=beacon ? BEACON_BURST_MS : WINDOW_MS;
      radio::poll();
    }
  }
  assert(radio::connected() && radio::secured() && !host.active);
  drop();
}

int main() {
  for(uint32_t base : {0u,UINT32_MAX-230})
    for(bool beacon : {false,true}) {
      host.now=base;
      expire(beacon,true,true);
      expire(beacon,true,false);
      expire(beacon,false,false);
    }
  puts("PASS: closing a beacon, window or manual test respects a new phone");
}
