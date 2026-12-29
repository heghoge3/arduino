#include "host.h"

static void allocationFailure(){
  host.now=1000;
  host.queueOk=false;
  radio::openWindow({},true);
  assert(!host.active && !radio::pairingOpen() && !radio::started());
  radio::beacon({});
  assert(!host.active && radio::state()==radio::State::OFF && !host.starts);
  assert(radio::settledForSleep(host.now));
  host.queueOk=true;
}
static void newClient(){
  radio::openWindow({},false);
  assert(host.active && !radio::pairingOpen() && radio::started());
  auto& server=NimBLEDevice::server;
  auto& command=server.service.command;
  ble_gap_conn_desc desc;
  host.active=false;host.linked=true;
  server.callback->onConnect(&server,&desc);
  for(unsigned i=0;i<8;++i){
    const uint8_t bytes[]={proto::VERSION,proto::CMD_GET_INFO};
    command.setValue(bytes,sizeof(bytes));
    command.callback->onWrite(&command);
  }
  assert(queue.items.size()==8);
  host.linked=false;
  server.callback->onDisconnect(&server,&desc);
  // Before the main loop can drain a single obsolete command.
  host.linked=true;
  server.callback->onConnect(&server,&desc);
  for(unsigned i=0;i<8;++i){
    const uint8_t bytes[]={proto::VERSION,proto::CMD_SESSION,uint8_t(i&1)};
    command.setValue(bytes,sizeof(bytes));
    command.callback->onWrite(&command);
  }
  uint8_t data[247];
  size_t n=0;
  for(unsigned i=0;i<8;++i){
    assert(radio::popCommand(data,n));
    assert(n==3 && data[0]==proto::VERSION && data[1]==proto::CMD_SESSION && data[2]==(i&1));
  }
  assert(!radio::popCommand(data,n));
}
int main(){
  allocationFailure();
  newClient();
  puts("PASS: queue allocation fails closed and a new connection starts with all eight slots");
}
