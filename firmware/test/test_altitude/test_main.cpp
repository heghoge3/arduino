#include <unity.h>

#include "altitude_filter.h"

void setUp() {}
void tearDown() {}

namespace {

altitude::Estimate update(altitude::Filter& filter, uint32_t t, double barometricM,
                          double gpsMslM = NAN, bool mpuQuiet = false, bool moving = false,
                          bool quietCamp = false) {
  altitude::Sample sample;
  sample.timeS = t;
  sample.pressureHpa = 978.0 * std::pow(1.0 - barometricM / 44330.0, 5.255);
  sample.trustedGpsMslM = gpsMslM;
  sample.mpuQuiet = mpuQuiet;
  sample.moving = moving;
  sample.quietCamp = quietCamp;
  return filter.update(sample);
}

void rest_absorbs_weather_change_and_keeps_height_on_departure() {
  altitude::Filter filter;
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 0.0, update(filter, 0, 0).relativeM);
  update(filter, 10, 30);
  update(filter, 20, 30, NAN, true);
  const auto held = update(filter, 80, 30, NAN, true);
  TEST_ASSERT_TRUE(held.stationary);
  for (uint32_t t = 140; t <= 680; t += 60) {
    const auto next = update(filter, t, 30 + (t - 80) / 50.0, NAN, true);
    TEST_ASSERT_TRUE(next.stationary);
    TEST_ASSERT_DOUBLE_WITHIN(0.001, held.relativeM, next.relativeM);
  }
  const auto resume = update(filter, 690, 42, NAN, false, true);
  TEST_ASSERT_FALSE(resume.stationary);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 30.0, resume.relativeM);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, -12.0, resume.correctionM);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 38.0, update(filter, 700, 50).relativeM);
}

void resumes_correction_after_a_climb_without_gps_and_rejects_the_first_jump() {
  altitude::Filter filter;
  for (uint32_t t = 0; t <= 20; t += 10) update(filter, t, 0, 300);
  for (uint32_t t = 30; t <= 110; t += 10) {
    const auto climbing = update(filter, t, t - 20);
    TEST_ASSERT_DOUBLE_WITHIN(0.001, t - 20, climbing.relativeM);
    TEST_ASSERT_FALSE(climbing.gpsCorrection);
  }
  TEST_ASSERT_FALSE(update(filter, 120, 90, 790).gpsCorrection);
  TEST_ASSERT_FALSE(update(filter, 130, 90, 380).gpsCorrection);
  TEST_ASSERT_FALSE(update(filter, 140, 90, 381).gpsCorrection);
  const auto corrected = update(filter, 150, 90, 379);
  TEST_ASSERT_TRUE(corrected.gpsCorrection);
  TEST_ASSERT_TRUE(corrected.relativeM < 90);
  TEST_ASSERT_TRUE(corrected.relativeM >= 88);
}

void return_to_start_recovers_after_drift_and_keeps_the_initial_zero() {
  altitude::Filter filter;
  for (uint32_t t = 0; t <= 20; t += 10) update(filter, t, 0, 300);
  update(filter, 80, 75);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 15, update(filter, 140, 15).relativeM);
  altitude::Estimate result;
  for (uint32_t t = 150; t <= 740; t += 10) result = update(filter, t, 15, 300);
  TEST_ASSERT_DOUBLE_WITHIN(0.2, 0, result.relativeM);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 15, result.barometricM);
}

void first_gps_fix_mid_hike_keeps_the_current_relative_height() {
  altitude::Filter filter;
  update(filter, 0, 0);
  update(filter, 10, 60, 360);
  update(filter, 20, 65, 365);
  const auto firstFix = update(filter, 30, 70, 370);
  TEST_ASSERT_FALSE(firstFix.gpsCorrection);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 70.0, firstFix.relativeM);
}

void quiet_mpu_cannot_hold_height_during_a_fast_vertical_move_or_a_data_gap() {
  altitude::Filter filter;
  update(filter, 0, 0, NAN, true);
  TEST_ASSERT_TRUE(update(filter, 60, 0, NAN, true).stationary);
  const auto lift = update(filter, 70, 12, NAN, true);
  TEST_ASSERT_FALSE(lift.stationary);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 12.0, lift.relativeM);
  update(filter, 80, 12, NAN, true);
  const auto gap = update(filter, 260, 16, NAN, true);
  TEST_ASSERT_FALSE(gap.stationary);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 16.0, gap.relativeM);
}

void invalid_pressure_has_no_estimate_and_cannot_be_the_start() {
  altitude::Filter filter;
  altitude::Sample invalid;
  invalid.pressureHpa = 0;
  TEST_ASSERT_TRUE(std::isnan(filter.update(invalid).relativeM));
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 0.0, update(filter, 10, 70).relativeM);
}

void saved_pressure_and_correction_survive_a_restart_and_clock_change() {
  altitude::Filter filter;
  update(filter, 0, 0);
  update(filter, 10, 30, NAN, true);
  update(filter, 70, 30, NAN, true);
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 30, update(filter, 130, 35, NAN, true).relativeM);
  altitude::Filter restored;
  TEST_ASSERT_TRUE(restored.restore(filter.checkpoint()));
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 30, update(restored, 300, 35).relativeM);
  restored.resetTiming();
  TEST_ASSERT_DOUBLE_WITHIN(0.001, 35, update(restored, 20, 40).relativeM);
}

void unrepresentable_height_never_sets_or_extends_a_gps_series() {
  altitude::Filter filter;
  for (uint32_t t = 0; t <= 30; t += 10) update(filter,t,0,99999);
  TEST_ASSERT_TRUE(std::isnan(filter.checkpoint().gpsDatumM));
  for (uint32_t t = 40; t <= 60; t += 10) update(filter,t,0,90);
  TEST_ASSERT_EQUAL_FLOAT(90,filter.checkpoint().gpsDatumM);
  for (uint32_t t = 70; t <= 120; t += 10) {
    const auto sample=update(filter,t,0,-99999);
    TEST_ASSERT_FALSE(sample.gpsCorrection);
    TEST_ASSERT_EQUAL_FLOAT(0,sample.relativeM);
  }
  TEST_ASSERT_FALSE(update(filter,130,0,95).gpsCorrection);
  TEST_ASSERT_FALSE(update(filter,140,0,95).gpsCorrection);
  TEST_ASSERT_TRUE(update(filter,150,0,95).gpsCorrection);
}

void camp_rechecks_isolated_spikes_without_storing_a_false_height_offset() {
  for (int sign=-1;sign<=1;sign+=2) for (unsigned gap=1;gap<=5;gap++) {
    altitude::Filter f;
    update(f,0,0,NAN,true);
    TEST_ASSERT_TRUE(update(f,60,0,NAN,true).stationary);
    uint32_t now=60;
    for (unsigned i=0;i<100;i++) {
      now+=gap;
      auto peak=update(f,now,sign*.67,NAN,true,false,true);
      TEST_ASSERT_FALSE(peak.stationary);
      TEST_ASSERT_TRUE(f.needsPressureCheck());
      TEST_ASSERT_DOUBLE_WITHIN(.001,sign*.67,peak.relativeM);
      TEST_ASSERT_DOUBLE_WITHIN(.001,0,f.checkpoint().correctionM);
      TEST_ASSERT_FALSE(update(f,now,0,NAN,true,false,true).observed);
      TEST_ASSERT_TRUE(f.needsPressureCheck());
      auto next=update(f,++now,0,NAN,true,false,true);
      TEST_ASSERT_FALSE(f.needsPressureCheck());
      TEST_ASSERT_TRUE(next.stationary);
      TEST_ASSERT_DOUBLE_WITHIN(.001,0,next.relativeM);
    }
  }
}

void camp_recheck_preserves_real_motion_and_expires_on_gaps_or_restart() {
  for (int scenario=0;scenario<6;scenario++) {
    altitude::Filter f;
    update(f,1,0,NAN,true);
    update(f,61,0,NAN,true);
    update(f,66,2,NAN,true,false,true);
    TEST_ASSERT_TRUE(f.needsPressureCheck());
    if (scenario==0) f.resetTiming();
    if (scenario==1) TEST_ASSERT_TRUE(f.restore(f.checkpoint()));
    if (scenario==2) TEST_ASSERT_TRUE(std::isnan(update(f,67,NAN,NAN,true,false,true).relativeM));
    if (scenario<3) TEST_ASSERT_FALSE(f.needsPressureCheck());
    auto next=update(f,scenario==3?183:68,scenario==4?.2:2.5,NAN,true,scenario==4,true);
    TEST_ASSERT_FALSE(next.stationary);
    TEST_ASSERT_FALSE(f.needsPressureCheck());
    TEST_ASSERT_DOUBLE_WITHIN(.001,scenario==4?.2:2.5,next.relativeM);
  }
}

}  // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(rest_absorbs_weather_change_and_keeps_height_on_departure);
  RUN_TEST(resumes_correction_after_a_climb_without_gps_and_rejects_the_first_jump);
  RUN_TEST(return_to_start_recovers_after_drift_and_keeps_the_initial_zero);
  RUN_TEST(first_gps_fix_mid_hike_keeps_the_current_relative_height);
  RUN_TEST(quiet_mpu_cannot_hold_height_during_a_fast_vertical_move_or_a_data_gap);
  RUN_TEST(invalid_pressure_has_no_estimate_and_cannot_be_the_start);
  RUN_TEST(saved_pressure_and_correction_survive_a_restart_and_clock_change);
  RUN_TEST(unrepresentable_height_never_sets_or_extends_a_gps_series);
  RUN_TEST(camp_rechecks_isolated_spikes_without_storing_a_false_height_offset);
  RUN_TEST(camp_recheck_preserves_real_motion_and_expires_on_gaps_or_restart);
  return UNITY_END();
}
