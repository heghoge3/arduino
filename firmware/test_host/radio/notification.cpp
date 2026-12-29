#include "host.h"

static void linkPhone(){
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  host.active=false;host.linked=true;
  server.callback->onConnect(&server,&desc);
  assert(radio::secured());
}
static void switchPhone(){
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  host.linked=false;
  server.callback->onDisconnect(&server,&desc);
  linkPhone(); // Same numerical handle, different connection.
}
static void duringPreparation(bool event,bool noBuffer){
  host.failBuffers=noBuffer;
  const auto packets=host.packets,released=host.released;
  host.preparePacket=switchPhone;
  const uint8_t bytes[]={proto::VERSION,proto::MSG_ACK,1,0};
  auto send=event ? radio::sendEvent : radio::sendStatus;
  const auto epoch=radio::clientEpoch();
  assert(!send(bytes,sizeof(bytes)));
  assert(radio::clientEpoch()!=epoch && !host.preparePacket);
  assert(host.packets==packets && host.released==released+unsigned(event&&!noBuffer));
  radio::poll();
  assert(radio::secured() && send(bytes,sizeof(bytes)) && host.packets==packets+1);
}
static void congestion(unsigned allocationErrors,unsigned stackErrors){
  host.failBuffers=allocationErrors;
  host.failNotify=stackErrors;
  const auto packets=host.packets,released=host.released,allocations=host.allocations;
  const auto start=host.now;
  const auto misses=allocationErrors+stackErrors;
  const unsigned attempts=misses<5?misses+1:5;
  const uint8_t bytes[]={proto::VERSION,proto::MSG_ACK,1,0};
  assert(radio::sendEvent(bytes,sizeof(bytes))==(misses<5));
  assert(host.packets-packets==unsigned(misses<5));
  assert(host.now-start==(misses<5?misses:5)*10);
  assert(host.allocations-allocations==attempts);
  assert(host.released-released==(attempts>allocationErrors?attempts-allocationErrors:0));
  host.failBuffers=host.failNotify=0;
}
int main(){
  host.now=UINT32_MAX-40;
  radio::openWindow({},false);
  linkPhone();
  for(unsigned rejected=0;rejected<7;++rejected)
    for(unsigned missing=0;missing<7;++missing) congestion(missing,rejected);
  duringPreparation(true,false);
  duringPreparation(true,true);
  duringPreparation(false,false);
  puts("PASS: retries stay in the original connection and buffers have one owner");
}
