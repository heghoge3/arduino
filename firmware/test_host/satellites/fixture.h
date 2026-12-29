#pragma once
#include "host.h"
#include "nmea.h"

namespace gps {
nmea::Parser receiver;
const nmea::Parser& parser(){return receiver;}
}
#include "send.inc"

static void sentence(const std::string& body){
  char wire[112];
  const size_t n=nmea::buildCommand(body.c_str(),wire,sizeof(wire));
  assert(n);
  bool ok=false;
  for(size_t i=0;i<n;++i) ok|=gps::receiver.feed(wire[i],host.now);
  assert(ok);
}
static void connect(){
  radio::openWindow({},false);
  auto& server=NimBLEDevice::server;
  ble_gap_conn_desc desc;
  host.active=false;host.linked=true;
  server.callback->onConnect(&server,&desc);
  assert(radio::secured());
}
static std::string packet(){
  auto& status=NimBLEDevice::server.service.status;
  status.value.clear();
  sendSats();
  return status.value;
}
