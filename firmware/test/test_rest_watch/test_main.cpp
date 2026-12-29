#include <unity.h>
#include "logic.h"
#include "steps.h"

void setUp() {}
void tearDown() {}

namespace {
struct Route {
  logic::PowerLogic power;
  logic::PowerLogic::Rest rest;
  uint32_t sample(uint32_t time, uint32_t steps, unsigned pct=75, bool gpsTravel=false) {
    power.update(time,pct,steps);
    rest.observe(power,time,gpsTravel);
    return rest.minutes(power,time,steps);
  }
  void walk(uint32_t start=1000, unsigned pct=75) {
    sample(start,0,pct);
    for (unsigned i=1;i<=10;++i) sample(start+i,i,pct);
    TEST_ASSERT_TRUE(power.moving());
  }
};

void only_after_walking_and_five_full_minutes() {
  Route r;
  TEST_ASSERT_EQUAL(0,r.sample(0,0));
  TEST_ASSERT_EQUAL(0,r.sample(86400,0));
  for (uint32_t count=1;count<11;++count) r.sample(86400+60*count,count);
  TEST_ASSERT_EQUAL(0,r.sample(90000,10));
  TEST_ASSERT_EQUAL(0,r.sample(90001,20));
  TEST_ASSERT_EQUAL(0,r.sample(90300,20));
  TEST_ASSERT_EQUAL(5,r.sample(90301,20));
  TEST_ASSERT_EQUAL(5,r.sample(90360,20));
  TEST_ASSERT_EQUAL(6,r.sample(90361,20));
}

void battery_modes_do_not_replace_the_motion_signal() {
  const unsigned levels[]={80,14,4,255};
  for (auto level:levels) {
    Route r;
    r.walk(1000,level);
    TEST_ASSERT_EQUAL(0,r.sample(1309,10,level));
    TEST_ASSERT_EQUAL(5,r.sample(1310,10,level));
    TEST_ASSERT_EQUAL(67,r.sample(5030,10,level));
    TEST_ASSERT_EQUAL(0,r.rest.minutes(r.power,5030,11)); // before the next tick
    TEST_ASSERT_EQUAL(0,r.sample(5031,12,level));
    TEST_ASSERT_EQUAL(5,r.sample(5331,12,level));
    TEST_ASSERT_EQUAL(0,r.sample(5332,22,level));
  }
}

void isolated_bump_cannot_restart_a_stop_but_real_steps_do() {
  Route r;
  r.walk();
  steps::Detector detector;
  detector.setCount(10);
  for(unsigned ms=0;ms<=1500;ms+=40)
    detector.feed(0,0,ms==800 ? 1.4f : 1.f,ms);
  TEST_ASSERT_EQUAL(5,r.sample(1310,detector.count()));
  for(unsigned ms=1520;ms<=2500;ms+=40)
    detector.feed(0,0,ms==1600 ? 1.4f : 1.f,ms);
  TEST_ASSERT_EQUAL(12,detector.count());
  TEST_ASSERT_EQUAL(0,r.sample(1311,detector.count()));
}

void no_invented_break_after_recovery_reset_or_loss_of_sampling() {
  Route r;
  r.walk();
  TEST_ASSERT_EQUAL(5,r.sample(1310,10));
  TEST_ASSERT_EQUAL(0,r.sample(1311,1));
  TEST_ASSERT_EQUAL(0,r.sample(1611,1));
  r.rest.reset(20000);
  r.power.resumeSteps(20000);
  TEST_ASSERT_EQUAL(0,r.sample(8000,20000));
  TEST_ASSERT_EQUAL(0,r.sample(8001,20010));
  r.rest.reset(20010);
  TEST_ASSERT_EQUAL(0,r.sample(8600,20010));
  TEST_ASSERT_EQUAL(0,r.sample(8601,20020));
  TEST_ASSERT_EQUAL(5,r.sample(8901,20020));
  TEST_ASSERT_EQUAL(0,r.sample(8902,20020,75,true));
  TEST_ASSERT_EQUAL(0,r.sample(9302,20020));
}

void correcting_utc_or_wrapping_seconds_preserves_elapsed_time() {
  const int32_t shift[]={-1010,3600,-3600,1234567,-1234567};
  for(int32_t delta:shift) {
    Route r;
    r.walk();
    r.power.shiftTime(delta);
    TEST_ASSERT_EQUAL(0,r.sample(1309u+delta,10));
    TEST_ASSERT_EQUAL(5,r.sample(1310u+delta,10));
    TEST_ASSERT_EQUAL(0,r.rest.minutes(r.power,1009u+delta,10));
    r.power.shiftTime(-delta);
    TEST_ASSERT_EQUAL(1440,r.sample(87410,10));
  }
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(only_after_walking_and_five_full_minutes);
  RUN_TEST(battery_modes_do_not_replace_the_motion_signal);
  RUN_TEST(isolated_bump_cannot_restart_a_stop_but_real_steps_do);
  RUN_TEST(no_invented_break_after_recovery_reset_or_loss_of_sampling);
  RUN_TEST(correcting_utc_or_wrapping_seconds_preserves_elapsed_time);
  return UNITY_END();
}
