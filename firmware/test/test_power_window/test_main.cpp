#include <unity.h>
#include "logic.h"

void setUp() {}
void tearDown() {}

namespace {
void ten_steps_over_any_window_enable_moving() {
  for (uint32_t start=1; start<=90; ++start) {
    logic::PowerLogic p;
    for (uint32_t t=0; t<start; ++t) p.update(t,80,0);
    for (uint32_t n=1; n<=10; ++n) {
      p.update(start+n-1,80,n);
      TEST_ASSERT_EQUAL(n==10,p.moving());
    }
    TEST_ASSERT_TRUE(p.gpsContinuous(logic::GPS_ALWAYS));
    TEST_ASSERT_EQUAL(logic::MOVING,p.update(start+308,80,10));
    TEST_ASSERT_EQUAL(logic::CAMP,p.update(start+309,80,10));
  }
}

void exactly_thirty_seconds_is_in_range_but_thirty_one_is_out() {
  for (uint32_t gap=29; gap<=31; ++gap) {
    logic::PowerLogic p;
    p.update(1000,14,300);
    p.update(1005,14,302); // two confirmed steps
    p.update(1006,14,304);
    p.update(1005+gap,14,310);
    TEST_ASSERT_EQUAL(gap<=30,p.moving());
    TEST_ASSERT_EQUAL(gap<=30,p.gpsForScheduledLog());
    TEST_ASSERT_EQUAL(logic::ECONOMY,p.state());
  }
}

void slow_steps_and_counter_reset_cannot_start_gps() {
  logic::PowerLogic p;
  p.update(100,80,100);
  p.update(102,80,102);
  TEST_ASSERT_EQUAL(logic::CAMP,p.update(105,80,0));
  for (uint32_t n=1; n<=100; ++n)
    TEST_ASSERT_EQUAL(logic::CAMP,p.update(105+n*4,80,n));
}

void larger_custom_thresholds_never_truncate_their_window_or_block_movement() {
  logic::PowerLogic p;
  p.config().stepsToMove=25;
  p.update(0,80,0);
  for (uint32_t n=1; n<=25; ++n)
    TEST_ASSERT_EQUAL(n==25,p.update(n,80,n)==logic::MOVING);
  p.update(325,80,25);
  p.config().stepsToMove=10;
  p.config().moveWindowS=600;
  p.update(330,80,30);
  p.shiftTime(-100);
  TEST_ASSERT_EQUAL(logic::CAMP,p.update(830,80,34));
  TEST_ASSERT_EQUAL(logic::CAMP,p.update(831,80,35));
  TEST_ASSERT_EQUAL(logic::MOVING,p.update(832,80,44));
  p.update(1132,80,44);
  p.config().moveWindowS=30;
  TEST_ASSERT_EQUAL(logic::MOVING,p.update(1133,80,UINT32_MAX));
}

void manual_pause_separates_step_bursts_but_keeps_battery_hysteresis() {
  logic::PowerLogic p;
  p.update(0,14,100);
  p.update(2,14,107);
  // Two extra steps arrived before the pause, after the last second tick.
  p.resumeSteps(109);
  TEST_ASSERT_EQUAL(logic::ECONOMY,p.update(5,16,112));
  TEST_ASSERT_FALSE(p.moving());
  TEST_ASSERT_FALSE(p.gpsForScheduledLog());
  p.update(10,16,118);
  TEST_ASSERT_FALSE(p.moving());
  p.update(11,16,119);
  TEST_ASSERT_TRUE(p.gpsForScheduledLog());
}

void a_clock_adjustment_and_a_timer_rollover_keep_the_burst() {
  const uint32_t start=UINT32_MAX-5;
  logic::PowerLogic p;
  p.update(start-20,80,200);
  p.update(start,80,204);
  p.update(start+5,80,206);
  p.shiftTime(-3600);
  p.update(start+12-3600,80,210);
  TEST_ASSERT_TRUE(p.moving());
  p.shiftTime(3600);
  TEST_ASSERT_TRUE(p.update(start+12+299,80,210)==logic::MOVING);
  TEST_ASSERT_TRUE(p.update(start+12+300,80,210)==logic::CAMP);
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(ten_steps_over_any_window_enable_moving);
  RUN_TEST(exactly_thirty_seconds_is_in_range_but_thirty_one_is_out);
  RUN_TEST(slow_steps_and_counter_reset_cannot_start_gps);
  RUN_TEST(larger_custom_thresholds_never_truncate_their_window_or_block_movement);
  RUN_TEST(manual_pause_separates_step_bursts_but_keeps_battery_hysteresis);
  RUN_TEST(a_clock_adjustment_and_a_timer_rollover_keep_the_burst);
  return UNITY_END();
}
