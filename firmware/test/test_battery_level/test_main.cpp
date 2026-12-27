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
  TEST_ASSERT_EQUAL_FLOAT(0,avg.hoursLeft(90,BATT_CAPACITY_MAH));
  for (int i=0;i<59;++i) avg.observe(105.5f,1000,false,true,4.05f,90);
  TEST_ASSERT_TRUE(avg.state()==battery::Forecast::Learning);
  TEST_ASSERT_EQUAL_FLOAT(0,avg.hoursLeft(90,BATT_CAPACITY_MAH));
  avg.observe(105.5f,1000,false,true,4.05f,90);
  TEST_ASSERT_TRUE(avg.state()==battery::Forecast::Ready);
  for (int i=0;i<7200;++i) avg.observe(105.5f,1000,false,true,4.05f,90);
  TEST_ASSERT_FLOAT_WITHIN(.01f,42.654f,avg.hoursLeft(90,BATT_CAPACITY_MAH));
  TEST_ASSERT_EQUAL(1055,avg.profile().bluetooth.tenths());
  TEST_ASSERT_EQUAL_FLOAT(0.0f,avg.hoursLeft(0,BATT_CAPACITY_MAH));
}

void charging_step_hides_time_but_keeps_load() {
  battery::DischargeAverage avg;
  for(int i=0;i<60;++i) avg.observe(100,1000,false,true,3.90f,70);
  TEST_ASSERT_EQUAL_FLOAT(35,avg.hoursLeft(70,5000));
  for(int i=0;i<240;++i) avg.observe(120,1000,false,true,4.104f,71);
  TEST_ASSERT_TRUE(avg.state()==battery::Forecast::Rising);
  TEST_ASSERT_EQUAL_FLOAT(0,avg.hoursLeft(71,5000));
  TEST_ASSERT_FLOAT_WITHIN(.01,116,avg.averageMa());
  for(int i=0;i<119;++i) avg.observe(110,1000,false,false,3.90f,70);
  TEST_ASSERT_TRUE(avg.state()==battery::Forecast::Rising);
  avg.observe(110,1000,false,false,3.90f,70);
  TEST_ASSERT_TRUE(avg.state()==battery::Forecast::Ready);
}

void profile_survives_power_cycle_without_seeding_a_voltage() {
  static_assert(std::is_trivially_copyable<battery::DischargeAverage>::value,"RTC");
  battery::DischargeAverage before, wake, cold;
  for(int i=0;i<60;++i) before.observe(120,1000,true,true,3.90f,70);
  TEST_ASSERT_TRUE(before.needsSave(false));
  before.checkpointAttempted();
  TEST_ASSERT_FALSE(before.needsSave(true));
  memcpy(&wake,&before,sizeof(wake));
  TEST_ASSERT_TRUE(wake.state()==battery::Forecast::Ready);
  TEST_ASSERT_TRUE(cold.restore(before.profile()));
  TEST_ASSERT_EQUAL_FLOAT(0,cold.hoursLeft(90,5000));
  for(int i=0;i<60;++i) cold.observe(80,1000,false,false,4.05f,90);
  TEST_ASSERT_EQUAL_FLOAT(45,cold.hoursLeft(90,5000));
  TEST_ASSERT_EQUAL(1200,cold.profile().moving.tenths());
  TEST_ASSERT_EQUAL(800,cold.profile().resting.tenths());
  TEST_ASSERT_EQUAL(1200,cold.profile().bluetooth.tenths());
  TEST_ASSERT_FALSE(cold.needsSave(false));
  TEST_ASSERT_TRUE(cold.needsSave(true));
  for(int i=0;i<840;++i) cold.observe(80,1000,false,false,4.05f,90);
  TEST_ASSERT_TRUE(cold.needsSave(false));
  auto bad=before.profile();
  bad.all.ma=NAN;
  TEST_ASSERT_FALSE(cold.restore(bad));
  bad=before.profile(); bad.version=2;
  TEST_ASSERT_FALSE(cold.restore(bad));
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
  RUN_TEST(charging_step_hides_time_but_keeps_load);
  RUN_TEST(profile_survives_power_cycle_without_seeding_a_voltage);
  return UNITY_END();
}
