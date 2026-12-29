#include "host.h"

static void packet(){
  ++host.now;
  auto& cmd=NimBLEDevice::server.service.command;
  const uint8_t bytes[]={proto::VERSION,proto::CMD_SESSION,1};
  cmd.setValue(bytes,sizeof(bytes));
  cmd.callback->onWrite(&cmd);
}

static void concurrentWrite(uint32_t base,uint32_t elapsed,unsigned skip){
  host.now=base;
  radio::openWindow({},false);
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  host.active=false;host.linked=true;
  server.callback->onConnect(&server,&desc);
  host.now+=elapsed;
  const auto disconnects=host.disconnects;
  host.afterClock=packet;
  host.skipClocks=skip;
  radio::poll();
  assert(!host.afterClock && host.disconnects==disconnects);
  uint8_t data[247];
  size_t len;
  assert(radio::popCommand(data,len) && len==3 && data[1]==proto::CMD_SESSION);
  host.now+=SESSION_TIMEOUT_MS;
  radio::poll();
  assert(host.disconnects==disconnects);
  ++host.now;
  radio::poll();
  assert(host.disconnects==disconnects+1);
  host.linked=false;
  server.callback->onDisconnect(&server,&desc);
  radio::poll();
  assert(radio::state()==radio::State::OFF && !host.active);
}

int main(){
  for (uint32_t base : {0u,UINT32_MAX-20000,UINT32_MAX-60000})
    for (uint32_t elapsed : {1u,20000u,60000u,60001u})
      for (unsigned skip : {0,1}) concurrentWrite(base,elapsed,skip);
  puts("PASS: SESSION callbacks at both clock reads and the exact inactivity deadline");
}
