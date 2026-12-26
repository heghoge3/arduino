#include <unity.h>
#include <initializer_list>
#include <string.h>
#include <type_traits>
#include "../../include/config.h"
#include "../../src/sensors.h"
#include "logic.h"

void setUp() {}
void tearDown() {}

namespace {
sensors::Power sample(battery::Level& level, float v, uint32_t t, bool host=false) {
  sensors::Power p{true, v, host ? 0.0f : 65.0f, 0, false};
  p.checkUsbInput(host);
  p.estimatePercent(level, t, BATT_RISE_STEP_S);
  return p;
}

void tp4056_plug_and_unplug() {
  battery::Level level;
  TEST_ASSERT_EQUAL(70, battery::restPercent(3.90f));
  TEST_ASSERT_EQUAL(95, battery::restPercent(4.104f));
  TEST_ASSERT_EQUAL(70, sample(level,3.90f,0).pct);
  // Minutes of idle time before connecting must not count towards a rise.
  auto p=sample(level,4.104f,3600);
  TEST_ASSERT_EQUAL(70,p.pct);
  TEST_ASSERT_EQUAL(70,p.controlPercent());
  TEST_ASSERT_FLOAT_WITHIN(.0001f,4.104f,p.voltage);
  TEST_ASSERT_EQUAL_FLOAT(65.0f,p.currentMa);
  TEST_ASSERT_EQUAL(70,sample(level,4.104f,3779).pct);
  TEST_ASSERT_EQUAL(71,sample(level,4.104f,3780).pct);
  TEST_ASSERT_EQUAL(70,sample(level,3.90f,3781).pct);
  TEST_ASSERT_EQUAL(70,sample(level,4.104f,3782).pct);
  TEST_ASSERT_EQUAL(70,sample(level,3.90f,3783).pct);
}

void rising_estimate_is_timed_and_bounded() {
  battery::Level steady, sparse;
  for (auto p : {&steady,&sparse}) {
    sample(*p,3.90f,0);
    sample(*p,4.104f,1);
  }
  for (uint32_t t=0;t<=5400;++t) {
    const uint8_t a=sample(steady,4.104f,1+t).pct;
    TEST_ASSERT_EQUAL(t<4500 ? 70+t/180 : 95, a);
    if (t%30==0) TEST_ASSERT_EQUAL(a,sample(sparse,4.104f,t+1).pct);
  }
  TEST_ASSERT_EQUAL(95,sample(steady,4.20f,5402).pct);
  TEST_ASSERT_EQUAL(96,sample(steady,4.20f,5582).pct);
}

void energy_saving_uses_drops_at_once() {
  battery::Level level;
  logic::PowerLogic policy;
  TEST_ASSERT_EQUAL(logic::CAMP,policy.update(1,sample(level,4.15f,1).controlPercent(),0));
  TEST_ASSERT_EQUAL(logic::ECONOMY,policy.update(2,sample(level,3.62f,2).controlPercent(),0));
  TEST_ASSERT_EQUAL(logic::CRITICAL,policy.update(3,sample(level,3.30f,3).controlPercent(),0));
  TEST_ASSERT_EQUAL(logic::CRITICAL,policy.update(4,sample(level,3.30f,4).controlPercent(),0));
  TEST_ASSERT_EQUAL(logic::CRITICAL,policy.update(5,sample(level,4.104f,5).controlPercent(),0));
  TEST_ASSERT_EQUAL(0,sample(level,4.104f,5).pct);
}

void service_usb_and_missing_measurements_cannot_seed_a_level() {
  battery::Level level;
  auto floating=sample(level,1.66f,0,true);
  TEST_ASSERT_FALSE(floating.batteryKnown());
  TEST_ASSERT_EQUAL(0,floating.reportedMv());
  TEST_ASSERT_EQUAL(100,floating.controlPercent());
  TEST_ASSERT_EQUAL(0,sample(level,1.66f,1).controlPercent());
  TEST_ASSERT_EQUAL(70,sample(level,3.9f,2).pct);
  sample(level,4.15f,3);
  sample(level,4.15f,170);
  sensors::Power absent{};
  absent.estimatePercent(level,180,BATT_RISE_STEP_S);
  TEST_ASSERT_FALSE(absent.batteryKnown());
  TEST_ASSERT_EQUAL(70,sample(level,4.15f,1000).pct);
  TEST_ASSERT_EQUAL(70,sample(level,4.15f,1179).pct);
  level.interrupt(); // pause/resume
  TEST_ASSERT_EQUAL(70,sample(level,4.15f,5000).pct);
  TEST_ASSERT_EQUAL(70,sample(level,4.15f,5).pct); // clock rollback
}

void sleeping_restores_estimate_but_cold_boot_starts_from_voltage() {
  static_assert(std::is_trivially_copyable<battery::Level>::value,"RTC copy");
  battery::Level before, wake, cold;
  sample(before,3.90f,0);
  sample(before,4.104f,1);
  sample(before,4.104f,121);
  memcpy(&wake,&before,sizeof(wake));
  TEST_ASSERT_EQUAL(71,sample(wake,4.104f,181).pct);
  TEST_ASSERT_EQUAL(72,sample(wake,4.104f,3781).pct);
  TEST_ASSERT_EQUAL(95,sample(cold,4.104f,0).pct);
  TEST_ASSERT_EQUAL(70,sample(cold,3.90f,1).pct);
  TEST_ASSERT_EQUAL(70,sample(cold,4.104f,2).pct);
  TEST_ASSERT_EQUAL(0,sample(cold,3.30f,3).pct);
  TEST_ASSERT_EQUAL(70,sample(cold,3.90f,4).pct);
}

void installed_capacity_sets_hours_and_rate() {
  TEST_ASSERT_EQUAL(5000,BATT_CAPACITY_MAH);
  TEST_ASSERT_EQUAL(180,BATT_RISE_STEP_S);
  battery::DischargeAverage avg;
  TEST_ASSERT_FLOAT_WITHIN(0.001f,116.6667f,avg.hoursLeft(70,BATT_CAPACITY_MAH));
  TEST_ASSERT_EQUAL_FLOAT(0.0f,avg.hoursLeft(0,BATT_CAPACITY_MAH));
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(tp4056_plug_and_unplug);
  RUN_TEST(rising_estimate_is_timed_and_bounded);
  RUN_TEST(energy_saving_uses_drops_at_once);
  RUN_TEST(service_usb_and_missing_measurements_cannot_seed_a_level);
  RUN_TEST(sleeping_restores_estimate_but_cold_boot_starts_from_voltage);
  RUN_TEST(installed_capacity_sets_hours_and_rate);
  return UNITY_END();
}
