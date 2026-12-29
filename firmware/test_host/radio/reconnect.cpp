#include "host.h"

static void linkPhone(){
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  host.active=false;
  host.linked=true;
  server.callback->onConnect(&server,&desc);
  assert(radio::connected() && radio::secured());
}
static void drop(){
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  host.linked=false;
  server.callback->onDisconnect(&server,&desc);
}
static void cycle(unsigned order,bool beacon){
  host.now=UINT32_MAX-900;
  radio::openWindow({},false);
  linkPhone();
  radio::disconnect();
  if (order==0) drop();
  radio::shutdown(); // OFF; USB supply keeps the CPU alive
  if (order==1) drop();
  host.now+=250;
  if (beacon) radio::beacon({});
  else radio::openWindow({},false); // ON before the next poll
  if (order==2) drop();
  radio::poll();
  const auto duration=beacon?BEACON_BURST_MS:WINDOW_MS;
  const auto expected=beacon?radio::State::BEACON:radio::State::WINDOW;
  assert(radio::state()==expected && host.active && !radio::pairingOpen());
  host.now+=duration-1;
  radio::poll();
  assert(radio::state()==expected && host.active);
  ++host.now;
  radio::poll();
  assert(radio::state()==radio::State::OFF && !host.active);
  assert(!radio::settledForSleep(host.now+349));
  assert(radio::settledForSleep(host.now+350));
}
static void normalDisconnect(bool deliberate){
  host.now=1000;
  radio::openWindow({},true);
  linkPhone();
  if (deliberate) radio::disconnect();
  drop();
  radio::poll();
  assert(radio::windowOpen()==!deliberate && host.active==!deliberate);
  assert(!radio::pairingOpen());
  host.now+=WINDOW_MS;
  radio::poll();
  assert(radio::state()==radio::State::OFF && !host.active);
}
static void newClientBeforePoll(){
  host.now=7000;
  radio::openWindow({},false);
  linkPhone();
  drop();
  linkPhone();
  radio::poll();
  assert(radio::connected() && radio::secured() && !host.active);
  radio::disconnect();
  drop();
  radio::poll();
  assert(radio::state()==radio::State::OFF && !host.active);
}
static void rapidDisconnect(bool oldBye,bool newBye){
  host.now=500;
  radio::openWindow({},false);
  linkPhone();
  if (oldBye) radio::disconnect();
  drop();
  linkPhone();
  if (newBye) radio::disconnect();
  if (!oldBye) radio::poll();
  drop();
  radio::poll();
  assert(radio::windowOpen()==!newBye && host.active==!newBye);
  host.now+=WINDOW_MS;
  radio::poll();
  assert(!host.active);
}

int main(){
  for (unsigned order : {0,1,2}) for (bool beacon : {false,true}) cycle(order,beacon);
  normalDisconnect(false);
  normalDisconnect(true);
  newClientBeforePoll();
  for(bool oldBye : {true,false}) for(bool newBye : {true,false}) rapidDisconnect(oldBye,newBye);
  puts("PASS: delayed disconnect never orphans advertising or erases a newer connection");
}
