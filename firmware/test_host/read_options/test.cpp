#include "proto.h"
#include <cassert>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <vector>

namespace radio {
uint16_t g_conn=3;
bool authenticated=false;
bool secured() { return authenticated; }
struct Server {
  int mtu=23;
  bool disconnect=false;
  uint16_t getPeerMTU(uint16_t h) {
    assert(h==3);
    if (disconnect) g_conn=0xffff;
    return mtu;
  }
} server, *g_server=&server;
#include "mtu.inc"
}

struct String { int indexOf(const char*) const { return 0; } };
struct Board { String getChipModel() const { return {}; } } ESP;
constexpr int FW_MAJOR=0, FW_MINOR=1, FW_PATCH=62;
struct Persist { bool altitudeEnabled=true; uint32_t hikeStart=1793000000; } P;
struct Settings {
  int gpsMode=1, gpsPulseS=25, beaconS=0, logMovingS=17, logCampS=129;
  float strideM=1.09f, headingOffset=-12.3f;
  bool compassInverted=true, debug=false;
  int tempOffset100=-350;
} S;
bool g_clientSettings=false;
namespace clockx { uint32_t uptimeS() { return 100; } }
namespace storage {
uint32_t totalMb() { return 7000; }
uint32_t freeMb() { return 6600; }
}
void ensureStorage() {}
namespace gps {
struct Parser { uint8_t systemsSeen() { return 11; } };
Parser parser() { return {}; }
}
uint8_t buildChecks(proto::Check*,bool includeSd,uint32_t* mb,uint32_t* total) {
  assert(includeSd && mb && total);
  *total=storage::totalMb();
  *mb=storage::freeMb();
  return proto::MAX_CHECKS;
}
std::vector<uint8_t> packet;
void sendPacketEvent(const uint8_t* b,size_t n) { packet.assign(b,b+n); }
void sendLifecycle() {}
#include "info.inc"

int main() {
  unsigned cases=0;
  for (int mtu=23;mtu<=517;++mtu) for (int f=0;f<16;++f) {
    radio::server.mtu=mtu;
    radio::authenticated=f&1;
    radio::server.disconnect=f&2;
    radio::g_conn=3;
    g_clientSettings=f&4;
    bool request=f&8;
    const bool ready=(f&3)==1 && mtu>=91;
    const bool full=ready && request;
    sendInfo(request);
    assert(packet.size()==size_t(full?88:g_clientSettings?81:77));
    const uint8_t space[]={0x58,0x1b,0,0,0xc8,0x19,0,0};
    assert(!memcmp(packet.data()+10,space,sizeof(space)));
    assert(packet[18]==(0x8b|(ready?0x40:0)));
    if (full) {
      const uint8_t detail[]={0xa2,0xfe,109,0,17,0,129,0,0x85,0xff,2};
      assert(!memcmp(packet.data()+77,detail,sizeof(detail)));
    }
    sendInfo();
    assert(packet.size()==size_t(g_clientSettings?81:77));
    ++cases;
  }
  radio::authenticated=true;
  radio::g_conn=0xffff;
  assert(!radio::canSendOptions());
  radio::g_conn=3;
  radio::g_server=nullptr;
  assert(!radio::canSendOptions());
  printf("PASS: %u INFO variants, MTU 23..517, reconnect, complete signed fields, legacy sizes retained\n",cases);
}
