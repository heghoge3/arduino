#include "fixture.h"

namespace {
uint8_t issue(unsigned cm, size_t length=4) {
  const uint8_t bytes[]={proto::VERSION,0x22,uint8_t(cm),uint8_t(cm>>8),0,0,0};
  proto::Command c{};
  auto res=proto::decodeCommand(bytes,length,c);
  if (res!=proto::ACK_OK) return res;
  switch (c.code) {
#include "stride.inc"
    default: assert(false);
  }
  return res;
}
void setup(float offset, bool flip) {
  g_prefs={};
  g_prefs.putFloat("stride",.75f);
  g_prefs.putFloat("heading",offset);
  g_prefs.putBool("cmpflip",flip);
  reboot();
  assert(S.headingOffset==offset && S.compassInverted==flip);
}
void checkMount(float offset, bool flip) {
  assert(S.headingOffset==offset && S.compassInverted==flip);
  for (const auto& k:g_prefs.writes) assert(k=="stride");
}
}

int main() {
  setup(-12,true);
  for (unsigned cm=0;cm<=65535;cm++) if (cm<30 || cm>150)
    assert(issue(cm)==proto::ACK_BAD_ARGS);
  for (size_t size=2;size<=7;size++) if (size!=4)
    assert(issue(109,size)==proto::ACK_BAD_ARGS);
  assert(g_prefs.writes.empty() && S.strideM==.75f);
  for (float offset:{-180.0f,-12.03125f,0.0f,67.125f,180.0f}) for (bool flip:{false,true}) {
    setup(offset,flip);
    for (unsigned cm=30;cm<=150;cm++) {
      assert(issue(cm)==proto::ACK_OK && S.strideM==cm/100.0f);
      assert(issue(cm)==proto::ACK_OK && g_prefs.writes.size()==1);
      checkMount(offset,flip);
      reboot();
      assert(S.strideM==cm/100.0f);
      checkMount(offset,flip);
    }
  }
  for (auto fault:{Preferences::Refuse,Preferences::LostAck,Preferences::NoChange,
                   Preferences::Unreadable,Preferences::PowerLoss}) {
    setup(-12.03125f,true);
    g_prefs.fault=fault;
    g_prefs.hit=1;
    try {
      assert(issue(109)==proto::ACK_BUSY);
      assert(fault!=Preferences::PowerLoss);
    } catch (const Preferences::Cut&) {
      assert(fault==Preferences::PowerLoss);
    }
    assert(S.strideM==.75f);
    checkMount(-12.03125f,true);
    reboot();
    checkMount(-12.03125f,true);
    assert(issue(109)==proto::ACK_OK && S.strideM==1.09f);
    checkMount(-12.03125f,true);
  }
  puts("PASS stride: all 65536 lengths, 1210 mount/stride combinations, 5 persistence faults, 5 malformed packets");
}
