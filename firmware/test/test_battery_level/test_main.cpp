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

void rise_threshold_uses_the_shunt_resolution_while_walking() {
  // 4.112 V bus + 5 mV shunt, 96%. At this SOC even an 80 mV
  // jump is below the independent five-percent difference test.
  auto volts=[](int bus, int shunt) { return float(bus*.001)+float(shunt*.01)/1000.0f; };
  const float before=volts(4112,500);
  const uint8_t pct=battery::restPercent(before);
  TEST_ASSERT_EQUAL_UINT8(96,pct);
  for (int delta : {7999,8000,8001}) {
    battery::DischargeAverage avg;
    for (unsigned i=0;i<60;++i) avg.observe(50,1000,true,false,before,pct);
    TEST_ASSERT_EQUAL_FLOAT(96,avg.hoursLeft(pct,5000));
    const int shunt=500+delta-8000;
    const float after=volts(4192,shunt);
    avg.observe(shunt*.1f,1000,true,false,after,pct);
    TEST_ASSERT_TRUE(avg.state()==(delta>=8000 ? battery::Forecast::Rising : battery::Forecast::Ready));
    if (delta<8000) continue;
    TEST_ASSERT_EQUAL_FLOAT(0,avg.hoursLeft(pct,5000));
    avg.observe(NAN,1000,true,false,after,pct);
    TEST_ASSERT_TRUE(avg.state()==battery::Forecast::Missing);
    avg.observeDeep(2,60000);
    for (unsigned i=0;i<119;++i) avg.observe(50,1000,true,false,after,pct);
    TEST_ASSERT_TRUE(avg.state()==battery::Forecast::Rising);
    avg.observe(50,1000,true,false,after,pct);
    TEST_ASSERT_TRUE(avg.state()==battery::Forecast::Ready);
  }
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
  bad.all.partialMaMs=NAN;
  TEST_ASSERT_FALSE(cold.restore(bad));
  bad=before.profile(); bad.version=3;
  TEST_ASSERT_FALSE(cold.restore(bad));
}

void timer_wake_reuses_only_a_fresh_complete_idle_sample() {
  const sensors::Power good{true, 3.9f, 85.0f, 70, false};
  const sensors::Env air{true, 18, 17, 72, 998, 125, 31};
  using sensors::reusableWakeSample;
  TEST_ASSERT_TRUE(reusableWakeSample(210, 180, false, good, air));
  TEST_ASSERT_TRUE(reusableWakeSample(429, 180, false, good, air));
  TEST_ASSERT_FALSE(reusableWakeSample(430, 180, false, good, air));
  TEST_ASSERT_FALSE(reusableWakeSample(210, 0, false, good, air)); // cold/button wake
  TEST_ASSERT_FALSE(reusableWakeSample(210, 180, true, good, air)); // display or BLE
  TEST_ASSERT_FALSE(reusableWakeSample(170, 180, false, good, air));
  TEST_ASSERT_TRUE(reusableWakeSample(10, UINT32_MAX-40, false, good, air));
  auto p=good;
  p.ok=false;
  TEST_ASSERT_FALSE(reusableWakeSample(210, 180, false, p, air));
  p=good;
  p.usbUncertain=true;
  TEST_ASSERT_FALSE(reusableWakeSample(210, 180, false, p, air));
  p=good;
  p.pct=0;
  TEST_ASSERT_FALSE(reusableWakeSample(210, 180, false, p, air));
  p=good;
  for (float current : {NAN, -5.0f, 0.0f, 400.0f}) {
    p.currentMa=current;
    TEST_ASSERT_FALSE(reusableWakeSample(210, 180, false, p, air));
  }
  auto e=air;
  e.ok=false;
  TEST_ASSERT_FALSE(reusableWakeSample(210, 180, false, good, e));
  e=air;
  e.pressHpa=NAN;
  TEST_ASSERT_FALSE(reusableWakeSample(210, 180, false, good, e));
}

void sleep_result_requires_matching_trigger_and_complete_conversion() {
  constexpr uint16_t cfg = 0x01FB;
  constexpr uint16_t ready = (1000u << 3) | 2u;  // 4 V
  TEST_ASSERT_EQUAL_HEX16(cfg, sleep_power::Config);
  TEST_ASSERT_FLOAT_WITHIN(0.001f, 2.3f, sleep_power::estimateMa(cfg, ready, 23));
  TEST_ASSERT_TRUE(std::isnan(sleep_power::estimateMa(0x399F, ready, 23)));
  TEST_ASSERT_TRUE(std::isnan(sleep_power::estimateMa(cfg, ready & ~2u, 23)));
  TEST_ASSERT_TRUE(std::isnan(sleep_power::estimateMa(cfg, ready | 1, 23)));
  TEST_ASSERT_TRUE(std::isnan(sleep_power::estimateMa(cfg, 2, 23)));
  for (uint16_t shunt : {0, 4000, 65535})
    TEST_ASSERT_TRUE(std::isnan(sleep_power::estimateMa(cfg, ready, shunt)));
}

void rtc_sleep_uses_the_elapsed_interval_and_rejects_bad_time() {
  sleep_power::Cycle sleep;
  sleep.plannedMs = 59000;
  TEST_ASSERT_EQUAL(0, sleep.elapsedMs(59000000));
  sleep.startUs = UINT64_C(5000000000);
  TEST_ASSERT_FALSE(sleep.sampleReady(59000, true)); // trigger failed
  sleep.armed = true;
  TEST_ASSERT_FALSE(sleep.sampleReady(89, true));
  TEST_ASSERT_FALSE(sleep.sampleReady(999, false));
  TEST_ASSERT_TRUE(sleep.sampleReady(59000, true));
  TEST_ASSERT_TRUE(sleep.sampleReady(50234, false));
  TEST_ASSERT_EQUAL(59000, sleep.elapsedMs(sleep.startUs + 59123456));
  TEST_ASSERT_EQUAL(50234, sleep.elapsedMs(sleep.startUs + 50234567));
  TEST_ASSERT_EQUAL(0, sleep.elapsedMs(sleep.startUs - 1));
  TEST_ASSERT_EQUAL(0, sleep.elapsedMs(sleep.startUs + 90000000));
  sleep.plannedMs = 0;  // radio restart
  TEST_ASSERT_EQUAL(0, sleep.elapsedMs(sleep.startUs + 30000));
  TEST_ASSERT_FALSE(sleep.sampleReady(1000, true));
}

void parking_ble_keeps_awake_charge_without_arming_or_counting_the_nap() {
  battery::DischargeAverage avg;
  float used=0;
  for(unsigned i=0; i<480; ++i) {
    // Synthetic 300 ms beacon plus a 350 ms quiet interval. Only the
    // last measured current is available, not a radio-specific reading.
    const auto plan=sleep_power::beforeSleep(true,true,650);
    TEST_ASSERT_FALSE(plan.trigger);
    used+=avg.observe(100,plan.awakeMs,false,false,3.9f,70);
  }
  TEST_ASSERT_EQUAL_UINT32(312000,avg.profile().all.durationMs());
  TEST_ASSERT_EQUAL_UINT32(312000,avg.profile().resting.ms);
  TEST_ASSERT_EQUAL_UINT32(0,avg.profile().bluetooth.ms);
  TEST_ASSERT_FLOAT_WITHIN(.0001f, 100*312/3600.0f, used);
  for(unsigned mask=0;mask<4;++mask) {
    const bool eligible=mask&1, park=mask&2;
    for(uint32_t dt : {0u, 1u, 999u, 1000u, 5000u, UINT32_MAX}) {
      const auto plan=sleep_power::beforeSleep(eligible,park,dt);
      TEST_ASSERT_EQUAL_UINT32(eligible && dt<1000 ? dt : 0,plan.awakeMs);
      TEST_ASSERT_EQUAL(eligible && !park,plan.trigger);
    }
  }
}

void measured_sleep_weights_forecast_and_charge_without_synthetic_radio_time() {
  battery::DischargeAverage avg;
  for (int i=0; i<60; ++i) avg.observe(100, 1000, true, true, 3.9f, 70);
  TEST_ASSERT_FLOAT_WITHIN(0.0001f, 0.05f, avg.observeDeep(3, 60000));
  TEST_ASSERT_FLOAT_WITHIN(0.001f, 51.5f, avg.averageMa());
  TEST_ASSERT_FLOAT_WITHIN(0.01f, 3500.0f / 51.5f, avg.hoursLeft(70, 5000));
  TEST_ASSERT_EQUAL(60000, avg.profile().moving.ms);
  TEST_ASSERT_EQUAL(60000, avg.profile().bluetooth.ms);
  TEST_ASSERT_EQUAL(30, avg.profile().resting.tenths());
  for (float invalid : {NAN, -1.0f, 0.0f, 400.0f})
    TEST_ASSERT_EQUAL_FLOAT(0, avg.observeDeep(invalid, 60000));
  for (uint32_t gap : {0, 30, 99, 3600001})
    TEST_ASSERT_EQUAL_FLOAT(0, avg.observeDeep(3, gap));
  TEST_ASSERT_EQUAL(120000, avg.profile().all.durationMs());
}

void long_sleep_keeps_earlier_measurements_without_confirming_charge() {
  battery::DischargeAverage avg;
  avg.observe(100, 1000, false, false, 3.9f, 70);
  TEST_ASSERT_FLOAT_WITHIN(0.001f, 0.5f, avg.observeDeep(0.5f, 3600000));
  TEST_ASSERT_TRUE(avg.state() == battery::Forecast::Learning);
  TEST_ASSERT_EQUAL_FLOAT(0, avg.hoursLeft(70, 5000));
  TEST_ASSERT_FLOAT_WITHIN(0.00001f, (100.f + 3600.f * .5f) / 3601, avg.averageMa());
  TEST_ASSERT_EQUAL(3601000, avg.profile().all.durationMs());
  battery::DischargeAverage cold;
  TEST_ASSERT_TRUE(cold.restore(avg.profile()));
  TEST_ASSERT_EQUAL_FLOAT(0, cold.hoursLeft(70, 5000));
  auto bad = avg.profile();
  bad.bluetooth.ma = 0.5f; bad.bluetooth.ms = 60000;
  TEST_ASSERT_FALSE(cold.restore(bad));
  avg.observe(100, 1000, false, false, 4.1f, 71);
  avg.observeDeep(2, 3600000);
  TEST_ASSERT_TRUE(avg.state() == battery::Forecast::Rising);
}

void timer_cycles_and_button_wake_retain_energy_through_rtc() {
  battery::DischargeAverage avg;
  for (int i=0; i<60; ++i) avg.observe(100, 1000, false, true, 4.05f, 90);
  float mah = 0;
  for (int i=0; i<25; ++i) {
    battery::DischargeAverage wake;
    memcpy(&wake, &avg, sizeof(wake));
    mah += wake.observeDeep(2, i==24 ? 50000 : 60000);
    mah += wake.observe(50, 2000, false, true, 4.05f, 90);
    avg = wake;
  }
  const float expected = (1490 * 2 + 50 * 50) / 3600.0f;
  TEST_ASSERT_FLOAT_WITHIN(.0001f, expected, mah);
  TEST_ASSERT_FLOAT_WITHIN(.001f, (6000 + expected * 3600) / 1600, avg.averageMa());
  TEST_ASSERT_EQUAL(110000, avg.profile().bluetooth.ms);
}

void replay_phone_session_after_overnight_rest() {
  battery::DischargeAverage avg;
  // 17.8 mA at rest and 109.1 mA during a phone session (28 Dec log).
  for (int i=0; i<8*3600; ++i) avg.observe(17.8f,1000,false,false,4.05f,90);
  const float before = avg.hoursLeft(90,5000);
  TEST_ASSERT_FLOAT_WITHIN(.01f,4500.f/17.8f,before);
  for (int i=1; i<=300; ++i) {
    const float prior = avg.hoursLeft(90,5000);
    avg.observe(109.1f,1000,false,true,4.05f,90);
    if (i%60) TEST_ASSERT_EQUAL_FLOAT(prior,avg.hoursLeft(90,5000));
  }
  const float weighted = (17.8f*480 + 109.1f*5)/485;
  TEST_ASSERT_FLOAT_WITHIN(.0001f,weighted,avg.averageMa());
  TEST_ASSERT_FLOAT_WITHIN(.01f,4500.f/weighted,avg.hoursLeft(90,5000));
  TEST_ASSERT_TRUE(avg.hoursLeft(90,5000)>before*.94f);
  TEST_ASSERT_FLOAT_WITHIN(.01f,109.1f,avg.profile().bluetooth.ma);
  TEST_ASSERT_EQUAL_FLOAT(0,avg.hoursLeft(0,5000));
  // A real charge drop does not wait a minute.
  TEST_ASSERT_FLOAT_WITHIN(.01f,500.f/weighted,avg.hoursLeft(10,5000));
}

void daily_average_rolls_smoothly_and_keeps_sleep_across_cold_start() {
  constexpr uint32_t hour = battery::DayMean::hourMs;
  battery::DischargeAverage avg;
  for (int i=0;i<60;++i) avg.observe(20,1000,false,false,3.90f,70);
  avg.observeDeep(20,hour-60000);
  for (int i=1;i<24;++i) avg.observeDeep(12,hour);
  TEST_ASSERT_EQUAL_UINT32(24*hour,avg.profile().all.durationMs());
  TEST_ASSERT_FLOAT_WITHIN(.0001f,(20+23*12)/24.f,avg.averageMa());
  // An incomplete hour replaces only that fraction of the oldest bucket.
  avg.observeDeep(40,hour/4);
  TEST_ASSERT_FLOAT_WITHIN(.0001f,(15+23*12+10)/24.f,avg.averageMa());
  battery::DischargeAverage after;
  TEST_ASSERT_TRUE(after.restore(avg.profile()));
  TEST_ASSERT_EQUAL_FLOAT(avg.averageMa(),after.averageMa());
  TEST_ASSERT_EQUAL_FLOAT(0,after.hoursLeft(70,5000));
  for (int i=0;i<60;++i) after.observe(40,1000,false,true,3.90f,70);
  TEST_ASSERT_TRUE(after.state()==battery::Forecast::Ready);
  // A single valid sample can cross an hour boundary.
  after.observeDeep(40,hour);
  TEST_ASSERT_FLOAT_WITHIN(.0001f,(40+23*12+28*(.25f+1.f/60))/24.f,after.averageMa());
  for (int i=0;i<24*720;++i) after.observe(100,5000,true,true,3.90f,70);
  // The oldest partial bucket is prorated, so use one extra hour to
  // remove all trace of a load change inside that bucket.
  for (int i=0;i<720;++i) after.observe(100,5000,true,true,3.90f,70);
  TEST_ASSERT_FLOAT_WITHIN(.001f,100,after.averageMa());
  TEST_ASSERT_FLOAT_WITHIN(.01f,35,after.hoursLeft(70,5000));
}

void profile_upgrade_and_invalid_daily_state() {
  static_assert(sizeof(battery::LegacyLoadProfile)==36, "load-v1 layout");
  static_assert(std::is_trivially_copyable<battery::LoadProfile>::value, "NVS");
  battery::LegacyLoadProfile old;
  old.all.add(18,1800000);
  battery::DischargeAverage avg;
  TEST_ASSERT_TRUE(avg.restoreLegacy(old));
  TEST_ASSERT_EQUAL_UINT32(1800000,avg.profile().all.durationMs());
  TEST_ASSERT_EQUAL_FLOAT(0,avg.hoursLeft(80,5000));
  old.all.ms+=1;
  TEST_ASSERT_FALSE(avg.restoreLegacy(old));
  avg.observeDeep(22,1800000);
  auto good=avg.profile();
  auto bad=good; bad.all.next=24;
  TEST_ASSERT_FALSE(avg.restore(bad));
  bad=good; bad.all.count=25;
  TEST_ASSERT_FALSE(avg.restore(bad));
  bad=good; bad.all.partialMaMs=NAN;
  TEST_ASSERT_FALSE(avg.restore(bad));
  bad=good; bad.all.partialMs=battery::DayMean::hourMs;
  TEST_ASSERT_FALSE(avg.restore(bad));
  bad=good; bad.all.history[0]=NAN;
  TEST_ASSERT_FALSE(avg.restore(bad));
  TEST_ASSERT_EQUAL_FLOAT(20,avg.averageMa());
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(replay_phone_session_after_overnight_rest);
  RUN_TEST(daily_average_rolls_smoothly_and_keeps_sleep_across_cold_start);
  RUN_TEST(profile_upgrade_and_invalid_daily_state);
  RUN_TEST(tp4056_plug_and_unplug);
  RUN_TEST(rising_estimate_is_timed_and_bounded);
  RUN_TEST(energy_saving_uses_drops_at_once);
  RUN_TEST(service_usb_and_missing_measurements_cannot_seed_a_level);
  RUN_TEST(sleeping_restores_estimate_but_cold_boot_starts_from_voltage);
  RUN_TEST(installed_capacity_sets_hours_and_rate);
  RUN_TEST(charging_step_hides_time_but_keeps_load);
  RUN_TEST(rise_threshold_uses_the_shunt_resolution_while_walking);
  RUN_TEST(profile_survives_power_cycle_without_seeding_a_voltage);
  RUN_TEST(timer_wake_reuses_only_a_fresh_complete_idle_sample);
  RUN_TEST(sleep_result_requires_matching_trigger_and_complete_conversion);
  RUN_TEST(rtc_sleep_uses_the_elapsed_interval_and_rejects_bad_time);
  RUN_TEST(measured_sleep_weights_forecast_and_charge_without_synthetic_radio_time);
  RUN_TEST(long_sleep_keeps_earlier_measurements_without_confirming_charge);
  RUN_TEST(timer_cycles_and_button_wake_retain_energy_through_rtc);
  RUN_TEST(parking_ble_keeps_awake_charge_without_arming_or_counting_the_nap);
  return UNITY_END();
}
