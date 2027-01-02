#include <unity.h>
#include "i2c_health.h"
#include "logic.h"

void setUp() {}
void tearDown() {}
namespace {
using namespace i2chealth;
struct Adapter {
  uint32_t ms=0, calls=0;
  uint8_t low=0;
  bool transient=false;
  int timeout() const { return 263; }
  bool driverError(int r) const { return r==259; }
  uint32_t now() const { return ms; }
  uint8_t linesLow() const { return low; }
  void settle() { if (transient) low=0; }
  int perform(Guard& g,int rc,uint32_t cost=0,uint16_t addr=0x40) {
    return transfer(g,*this,addr,[&]{++calls; ms+=cost; return rc;});
  }
};

void ordinary_nacks_do_not_break_the_other_devices() {
  Guard g;
  Adapter a;
  for (int i=0;i<48;i++) {
    TEST_ASSERT_EQUAL(-1,a.perform(g,-1,1,0x3f));
    TEST_ASSERT_EQUAL(0,a.perform(g,0,2,0x69));
  }
  TEST_ASSERT_FALSE(g.blocked());
  TEST_ASSERT_EQUAL(96,a.calls);
  TEST_ASSERT_EQUAL(0,a.perform(g,0,60)); // preemption during successful I/O
  TEST_ASSERT_FALSE(g.blocked());
}
void one_timeout_cuts_off_the_whole_failed_scan() {
  Guard g;
  Adapter a;
  a.ms=0xfffffff0u;
  TEST_ASSERT_EQUAL(a.timeout(),a.perform(g,a.timeout(),1002,0x69));
  const uint32_t end=a.ms;
  for (int i=0;i<1000;i++) TEST_ASSERT_EQUAL(a.timeout(),a.perform(g,0,1002));
  TEST_ASSERT_EQUAL(1,a.calls);
  TEST_ASSERT_EQUAL(end,a.ms);
  TEST_ASSERT_EQUAL(0x69,g.reason().address);
  TEST_ASSERT_EQUAL(1002,g.reason().elapsed);
  TEST_ASSERT_TRUE(g.reason().cause==Fault::Timeout);
  TEST_ASSERT_FALSE(g.due(end+499));
  TEST_ASSERT_TRUE(g.due(end+500));
  a.ms+=500;
  g.startProbe(a.ms);
  TEST_ASSERT_EQUAL(0,a.perform(g,0));
  TEST_ASSERT_FALSE(g.blocked());
}
void stuck_lines_never_enter_driver() {
  for (uint8_t mask=1;mask<=3;mask++) {
    Guard g;
    Adapter a;
    a.low=mask;
    TEST_ASSERT_EQUAL(a.timeout(),a.perform(g,0));
    TEST_ASSERT_EQUAL(0,a.calls);
    TEST_ASSERT_TRUE(g.reason().cause==Fault::Lines);
    TEST_ASSERT_EQUAL(mask,g.reason().low);
    a.low=0;
    TEST_ASSERT_EQUAL(a.timeout(),a.perform(g,0));
    TEST_ASSERT_EQUAL(0,a.calls);
  }
  Guard g;
  Adapter a;
  a.low=3;
  a.transient=true;
  TEST_ASSERT_EQUAL(0,a.perform(g,0));
  TEST_ASSERT_FALSE(g.blocked());
}
void driver_failures_and_slow_errors_are_distinct() {
  Guard g;
  Adapter a;
  TEST_ASSERT_EQUAL(259,a.perform(g,259));
  TEST_ASSERT_TRUE(g.reason().cause==Fault::Driver);
  g.startProbe(500);
  a.ms=500;
  TEST_ASSERT_EQUAL(-1,a.perform(g,-1,1000));
  TEST_ASSERT_TRUE(g.reason().cause==Fault::SlowError);
  TEST_ASSERT_EQUAL(1000,g.retryMs());
}
void persistent_failure_backoff_survives_wrap_and_resets_after_health() {
  Guard g;
  uint32_t now=0xffffff00u;
  for (int i=0;i<100;++i) {
    g.fail(now,{Fault::NoReply,0,0,0});
    const uint32_t delay=500u<<(i<5 ? i : 5);
    TEST_ASSERT_EQUAL(delay,g.retryMs());
    TEST_ASSERT_FALSE(g.due(now+delay-1));
    g.fail(now+delay-1,{Fault::Timeout,0x68,0,50});
    TEST_ASSERT_TRUE(g.reason().cause==Fault::NoReply);
    now+=delay;
    TEST_ASSERT_TRUE(g.due(now));
    g.startProbe(now);
  }
  g.fail(now+30000,{Fault::Lines,0x69,2,0});
  TEST_ASSERT_EQUAL(500,g.retryMs());
}

struct Pins {
  unsigned releaseAt=0, edges=0, failAt=99, us=0, stops=0;
  bool data=false, clock=false;
  bool scl() const { return !clock && edges<failAt; }
  bool sda() const { return !data && edges>=releaseAt; }
  void waitUs(unsigned t) { us+=t; }
  void sclLow(bool low) {
    if (clock && !low) ++edges;
    clock=low;
  }
  void sdaLow(bool low) {
    if (low) TEST_ASSERT_FALSE(scl());
    if (data && !low && scl()) ++stops;
    data=low;
  }
};
void idle_bus_is_left_idle() {
  Pins p;
  TEST_ASSERT_TRUE(clear(p));
  TEST_ASSERT_EQUAL(0,p.edges);
  TEST_ASSERT_EQUAL(0,p.stops);
}
void free_sda_after_any_bit_then_stop() {
  for (unsigned n=1;n<=9;n++) {
    Pins p;
    p.releaseAt=n;
    TEST_ASSERT_TRUE(clear(p));
    TEST_ASSERT_EQUAL(n+1,p.edges); // n recovery clocks plus STOP setup
    TEST_ASSERT_EQUAL(1,p.stops);
    TEST_ASSERT_TRUE(p.sda() && p.scl());
  }
}
void never_force_scl_high_or_clock_forever() {
  Pins p;
  p.releaseAt=10;
  TEST_ASSERT_FALSE(clear(p));
  TEST_ASSERT_EQUAL(9,p.edges);
  TEST_ASSERT_FALSE(p.data || p.clock);
  TEST_ASSERT_EQUAL(0,p.stops);
  for (unsigned fail=0;fail<=10;fail++) {
    Pins stuck;
    stuck.releaseAt=9;
    stuck.failAt=fail;
    TEST_ASSERT_FALSE(clear(stuck));
    TEST_ASSERT_FALSE(stuck.data || stuck.clock);
    TEST_ASSERT_EQUAL(fail,stuck.edges);
    TEST_ASSERT_LESS_THAN_UINT32(200,stuck.us);
  }
}
void fallback_pulses_only_when_needed_and_respect_battery() {
  logic::PowerLogic power;
  logic::GpsPulse pulse;
  pulse.configure(30);
  TEST_ASSERT_EQUAL(logic::CAMP,power.update(10,85,0));
  TEST_ASSERT_FALSE(power.gpsPulsed(logic::GPS_ALWAYS,false));
  TEST_ASSERT_TRUE(power.gpsPulsed(logic::GPS_ALWAYS,true));
  TEST_ASSERT_TRUE(power.gpsPulsed(logic::GPS_PULSE,true));
  TEST_ASSERT_TRUE(pulse.update(10,false,false));
  TEST_ASSERT_TRUE(pulse.update(29,false,false));
  TEST_ASSERT_FALSE(pulse.update(30,false,false));
  TEST_ASSERT_FALSE(pulse.update(39,false,false));
  TEST_ASSERT_TRUE(pulse.update(40,false,false));
  TEST_ASSERT_FALSE(power.moving());
  TEST_ASSERT_EQUAL(logic::MOVING,power.update(41,85,12));
  TEST_ASSERT_TRUE(power.gpsContinuous(logic::GPS_ALWAYS));
  TEST_ASSERT_FALSE(power.gpsPulsed(logic::GPS_ALWAYS,true));
  TEST_ASSERT_EQUAL(logic::CAMP,power.update(341,255,12));
  TEST_ASSERT_TRUE(power.gpsPulsed(logic::GPS_ALWAYS,true));
  TEST_ASSERT_FALSE(power.gpsPulsed(logic::GPS_PULSE,false));
  TEST_ASSERT_EQUAL(logic::ECONOMY,power.update(342,12,12));
  TEST_ASSERT_FALSE(power.gpsPulsed(logic::GPS_PULSE,true));
  TEST_ASSERT_EQUAL(logic::CRITICAL,power.update(343,3,12));
  TEST_ASSERT_EQUAL(logic::CRITICAL,power.update(344,255,12));
  TEST_ASSERT_FALSE(power.gpsPulsed(logic::GPS_ALWAYS,true));
}
}
int main(int,char**) {
  UNITY_BEGIN();
  RUN_TEST(ordinary_nacks_do_not_break_the_other_devices);
  RUN_TEST(one_timeout_cuts_off_the_whole_failed_scan);
  RUN_TEST(stuck_lines_never_enter_driver);
  RUN_TEST(driver_failures_and_slow_errors_are_distinct);
  RUN_TEST(persistent_failure_backoff_survives_wrap_and_resets_after_health);
  RUN_TEST(idle_bus_is_left_idle);
  RUN_TEST(free_sda_after_any_bit_then_stop);
  RUN_TEST(never_force_scl_high_or_clock_forever);
  RUN_TEST(fallback_pulses_only_when_needed_and_respect_battery);
  return UNITY_END();
}
