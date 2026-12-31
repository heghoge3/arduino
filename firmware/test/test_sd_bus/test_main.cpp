#include <unity.h>
#include "sd_bus.h"
#include <string>
void setUp() {}
void tearDown() {}
namespace {
struct Trace {
  std::string calls;
  bool selected=false, failed=false, lowBeforeDrive=false, weak=false;
  void pullUp(int pin) { if(pin==10) calls+='P'; weak=true; }
  void high(int pin) { if(pin==10) calls+='H'; }
  void output(int pin) { if(pin==10) calls+='O'; weak=false; }
  bool isHigh(int pin) { if(pin==10) calls+='?'; return weak ? !lowBeforeDrive : !selected; }
  void release(int pin) { if(pin==10) calls+='Z'; }
  void begin(int clk,int miso,int mosi,int cs) {
    if (clk==12 && miso==13 && mosi==11 && cs==10) calls+='S';
  }
  void* bus() { calls+='B'; return failed ? nullptr : this; }
  bool run() { return sdbus::start(*this,*this,12,13,11,10); }
};
void deselect_before_setting_clock() {
  Trace t;
  TEST_ASSERT_TRUE(t.run());
  TEST_ASSERT_EQUAL_STRING("P?HO?SB",t.calls.c_str());
}
void skip_a_hard_drive_when_a_weak_pullup_cannot_deselect_the_card() {
  Trace t;
  t.lowBeforeDrive=true;
  TEST_ASSERT_FALSE(t.run());
  TEST_ASSERT_EQUAL_STRING("P?Z",t.calls.c_str());
}
void release_stuck_cs_without_clocking() {
  Trace t;
  t.selected=true;
  TEST_ASSERT_FALSE(t.run());
  TEST_ASSERT_EQUAL_STRING("P?HO?Z",t.calls.c_str());
}
void fail_without_default_pins() {
  Trace t;
  t.failed=true;
  TEST_ASSERT_FALSE(t.run());
  TEST_ASSERT_EQUAL_STRING("P?HO?SB",t.calls.c_str());
}
}
int main(int, char**) {
  UNITY_BEGIN();
  RUN_TEST(deselect_before_setting_clock);
  RUN_TEST(skip_a_hard_drive_when_a_weak_pullup_cannot_deselect_the_card);
  RUN_TEST(release_stuck_cs_without_clocking);
  RUN_TEST(fail_without_default_pins);
  return UNITY_END();
}
