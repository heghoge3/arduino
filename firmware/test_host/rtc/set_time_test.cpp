#include "proto.h"
#include <cassert>
#include <cstdio>

namespace {
#ifdef SIMULATE_ESP32_TIME32
using time_t = int32_t;
#else
using time_t = int64_t;
#endif
uint32_t current;
unsigned timeWrites, jumps, settings;
int32_t applied;
struct { int16_t tzMin; } S;
namespace clockx {
bool trusted() { return true; }
uint32_t now() { return current; }
void setFromPhone(uint32_t time) { ++timeWrites; current=time; }
}
void onClockJump(int32_t delta) { ++jumps; applied=delta; }
bool saveTimeZone(int16_t zone) {
  if (zone!=S.tzMin) { ++settings; S.tzMin=zone; }
  return true;
}
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
#define LOGD(...) ((void)0)

uint8_t handle(uint32_t time,int16_t timezone) {
  uint8_t bytes[]={proto::VERSION,proto::CMD_SET_TIME,
    uint8_t(time),uint8_t(time>>8),uint8_t(time>>16),uint8_t(time>>24),
    uint8_t(timezone),uint8_t(uint16_t(timezone)>>8)};
  proto::Command c{};
  auto res=proto::decodeCommand(bytes,sizeof(bytes),c);
  if (res!=proto::ACK_OK) return res;
  switch (c.code) {
    #include "set_time.inc"
    default: assert(false);
  }
  return res;
}
void check(uint32_t from,uint32_t to,int16_t zone,bool good) {
  timeWrites=jumps=settings=0;
  current=from;
  applied=0;
  S.tzMin=0;
  auto status=handle(to,zone);
  if (good) {
    assert(status==proto::ACK_OK && timeWrites==1 && current==to);
    assert(applied==int64_t(to)-from && jumps==unsigned(from!=to));
    assert(S.tzMin==zone && settings==unsigned(zone!=0));
  } else {
    assert(status==proto::ACK_BAD_ARGS);
    assert(!timeWrites && !jumps && !settings && !S.tzMin && current==from);
  }
}
}
int main() {
  check(1790000000,0,180,false);
  check(1790000000,1699999999,180,false);
  check(1790000000,1700000000,180,true);
  check(2147483647,2147483648u,-210,sizeof(time_t)>4);
  check(2147483648u,2147483647,345,true);
  check(4102444798u,4102444799u,0,sizeof(time_t)>4);
  check(4102444798u,4102444800u,0,false);
  check(1790000000,UINT32_MAX,0,false);
  check(1700000000,4102444799u,0,false);
  check(4102444799u,1700000000,0,false);
  for(int zone=INT16_MIN;zone<=INT16_MAX;++zone)
    check(1790000000,1790000000,int16_t(zone),zone>=-840 && zone<=840);
  puts("PASS: SET_TIME 65536 timezone offsets, 10 UTC boundaries and no writes on refusal");
}
