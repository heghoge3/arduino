#include "host.h"

static void hostResync(uint32_t base,bool manual){
  host.now=base;
  if (manual) radio::openWindow({},true);
  else radio::beacon({});
  host.now+=manual?WINDOW_MS:BEACON_BURST_MS;
  radio::poll();
  assert(radio::state()==radio::State::OFF && !host.active);
  host.now+=1000;
  radio::poll();
  assert(radio::settledForSleep(host.now));
  const auto stops=host.stops;
  // NimBLEAdvertising::onHostSync restarts the previous start(0)
  // even when an explicit stop has already closed that window.
  host.active=true;
  assert(!radio::settledForSleep(host.now));
  for (unsigned i=0;i<1000 && host.active;++i) {
    ++host.now;
    radio::poll();
    assert(!radio::windowOpen() && !radio::pairingOpen());
  }
  assert(!host.active && host.stops==stops+1);
  assert(!radio::settledForSleep(host.now+349));
  assert(radio::settledForSleep(host.now+350));
  for (unsigned i=0;i<3600;++i) {
    host.now+=1000;
    radio::poll();
  }
  assert(host.stops==stops+1);
}

int main(){
  for(uint32_t base:{0u,UINT32_MAX-WINDOW_MS-1200,UINT32_MAX-1600})
    for(bool manual:{true,false}) hostResync(base,manual);
  puts("PASS: unexpected advertising is closed after host resync, quiet idle stays quiet");
}
