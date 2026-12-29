#include <unity.h>
#include "logic.h"

void setUp() {}
void tearDown() {}

namespace {
void from_camp_to_moving_shortens_log_and_beacon_deadlines() {
  logic::PowerLogic p;
  p.config().logCampS=600;
  p.config().logMovingS=5;
  p.update(100,80,0);
  uint32_t log=100+p.logIntervalS(), beacon=100+p.beaconIntervalS(30);
  TEST_ASSERT_EQUAL(700,log);
  TEST_ASSERT_EQUAL(160,beacon);
  TEST_ASSERT_EQUAL(logic::MOVING,p.update(110,80,10));
  p.limitDeadlines(110,true,30,log,beacon);
  TEST_ASSERT_EQUAL(115,log);
  TEST_ASSERT_EQUAL(140,beacon);
}

void changing_pulse_period_drops_old_wait_but_repeated_settings_do_not() {
  logic::GpsPulse pulse;
  pulse.configure(600);
  TEST_ASSERT_TRUE(pulse.update(100,false,false));
  TEST_ASSERT_TRUE(pulse.update(101,true,true));
  pulse.configure(600);
  TEST_ASSERT_TRUE(pulse.update(102,true,true));
  TEST_ASSERT_FALSE(pulse.update(103,true,true));
  pulse.configure(600);
  TEST_ASSERT_FALSE(pulse.update(110,false,false));
  pulse.configure(30);
  TEST_ASSERT_TRUE(pulse.update(111,false,false));
  TEST_ASSERT_FALSE(pulse.update(131,false,false));
  TEST_ASSERT_FALSE(pulse.update(140,false,false));
  TEST_ASSERT_TRUE(pulse.update(141,false,false));
}

void earlier_or_due_work_is_never_delayed_including_the_gps_search() {
  logic::PowerLogic p;
  p.update(900,80,0);
  p.update(910,80,10);
  uint32_t log=920, beacon=940;
  p.update(917,14,12);
  p.limitDeadlines(917,true,30,log,beacon);
  TEST_ASSERT_EQUAL(920,log);
  TEST_ASSERT_EQUAL(940,beacon);
  p.update(925,4,13);
  TEST_ASSERT_TRUE(p.gpsForScheduledLog());
  p.limitDeadlines(925,true,30,log,beacon);
  TEST_ASSERT_EQUAL(920,log);
  TEST_ASSERT_EQUAL(940,beacon);
  p.update(927,19,14);
  p.limitDeadlines(927,true,30,log,beacon);
  TEST_ASSERT_EQUAL(920,log);
  TEST_ASSERT_EQUAL(940,beacon);
}

void battery_recovery_applies_the_current_interval() {
  logic::PowerLogic p;
  p.update(100,4,0);
  p.update(110,4,12);
  uint32_t log=410, beacon=500;
  p.limitDeadlines(110,true,30,log,beacon);
  TEST_ASSERT_EQUAL(410,log);
  TEST_ASSERT_EQUAL(500,beacon); // critical mode has no beacon
  p.update(120,9,16);
  p.limitDeadlines(120,true,30,log,beacon);
  TEST_ASSERT_EQUAL(180,log);
  TEST_ASSERT_EQUAL(240,beacon);
  p.update(130,19,20);
  p.limitDeadlines(130,true,30,log,beacon);
  TEST_ASSERT_EQUAL(140,log);
  TEST_ASSERT_EQUAL(160,beacon);
}

void no_samples_on_pause_no_beacons_in_stealth_and_no_shift_at_wrap() {
  const uint32_t now=UINT32_MAX-10;
  logic::PowerLogic p;
  p.update(now,80,0);
  uint32_t log=now+600, beacon=now+600;
  p.limitDeadlines(now,false,0,log,beacon);
  TEST_ASSERT_EQUAL_UINT32(now+600,log);
  TEST_ASSERT_EQUAL_UINT32(now+600,beacon);
  p.config().logCampS=30;
  p.limitDeadlines(now,true,10,log,beacon);
  TEST_ASSERT_EQUAL_UINT32(now+30,log);
  TEST_ASSERT_EQUAL_UINT32(now+20,beacon);
  p.limitDeadlines(22,true,10,log,beacon);
  TEST_ASSERT_EQUAL_UINT32(now+30,log);
  TEST_ASSERT_EQUAL_UINT32(now+20,beacon);
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(from_camp_to_moving_shortens_log_and_beacon_deadlines);
  RUN_TEST(changing_pulse_period_drops_old_wait_but_repeated_settings_do_not);
  RUN_TEST(earlier_or_due_work_is_never_delayed_including_the_gps_search);
  RUN_TEST(battery_recovery_applies_the_current_interval);
  RUN_TEST(no_samples_on_pause_no_beacons_in_stealth_and_no_shift_at_wrap);
  return UNITY_END();
}
