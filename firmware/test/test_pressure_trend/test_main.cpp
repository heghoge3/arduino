#include <unity.h>
#include <type_traits>
#include <cstring>
#include <cmath>
#include <initializer_list>
#include "pressure_trend.h"

namespace {
constexpr uint32_t start = 1730000000;
constexpr uint32_t hour = 3600;

void no_early_alert_and_no_stale_reading_on_sensor_loss() {
  pressure::History history;
  uint32_t last = 0;
  for (uint32_t t = 0; t < 3 * hour; t += 900)
    TEST_ASSERT_TRUE(std::isnan(history.observe(start + t, 1000 - t / 900, last)));
  TEST_ASSERT_FLOAT_WITHIN(0.001f, -12, history.observe(start + 3 * hour, 988, last));
  for (float invalid : {NAN, INFINITY, 0.0f, 299.0f, 1101.0f})
    TEST_ASSERT_TRUE(std::isnan(history.observe(start + 3 * hour + 900, invalid, last)));
  TEST_ASSERT_EQUAL_UINT32(start + 3 * hour, last);
  TEST_ASSERT_FLOAT_WITHIN(0.001f, -12, history.observe(start + 3 * hour + 900, 987, last));
}

void fixed_and_irregular_log_intervals_use_exact_three_hour_reference() {
  for (uint32_t interval : {1, 5, 30, 60, 120, 300, 600, 0}) {
    pressure::History history;
    uint32_t last = 0;
    for (uint32_t t = 0; t <= 12 * hour; t += interval ? interval : 1 + (t * 53 + 17) % 600) {
      const float trend = history.observe(start + t, 1000.0f + t / 1800.0f, last);
      if (t < 3 * hour) TEST_ASSERT_TRUE(std::isnan(trend));
      else TEST_ASSERT_FLOAT_WITHIN(0.001f, 6, trend);
    }
  }
}

void gap_does_not_create_a_trend_and_history_recovers() {
  pressure::History history;
  uint32_t last = 0;
  for (uint32_t t = 0; t <= 3 * hour; t += 900) history.observe(start + t, 1000, last);
  TEST_ASSERT_TRUE(std::isnan(history.observe(start + 11 * hour, 990, last)));
  for (uint32_t t = 11 * hour; t < 14 * hour; t += 900)
    TEST_ASSERT_TRUE(std::isnan(history.observe(start + t, 990, last)));
  TEST_ASSERT_EQUAL_FLOAT(-1, history.observe(start + 14 * hour, 989, last));
  // One hour of missing data in the past. Exact endpoints still work.
  for (uint32_t t = 15 * hour; t <= 17 * hour; t += 900) history.observe(start + t, 980, last);
  TEST_ASSERT_EQUAL_FLOAT(-9, history.observe(start + 17 * hour, 980, last));
  TEST_ASSERT_TRUE(std::isnan(history.observe(start + 17 * hour + 900, 980, last)));
  TEST_ASSERT_EQUAL_FLOAT(2, history.observe(start + 18 * hour, 982, last));
}

void timer_wake_and_rtc_adjustment_preserve_intervals() {
  pressure::History original;
  uint32_t last = 0;
  for (uint32_t t = 0; t <= 2 * hour; t += 600) original.observe(start + t, 1000, last);
  static_assert(std::is_trivially_copyable<pressure::History>::value, "RTC copy");
  pressure::History restored;
  std::memcpy(&restored, &original, sizeof(restored));
  last -= 4 * hour;
  for (uint32_t t = 2 * hour; t < 3 * hour; t += 600)
    TEST_ASSERT_TRUE(std::isnan(restored.observe(start + t - 4 * hour, 1001, last)));
  TEST_ASSERT_EQUAL_FLOAT(2, restored.observe(start - hour, 1002, last));
  TEST_ASSERT_TRUE(std::isnan(restored.observe(start - 2 * hour, 1005, last)));
}
}  // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(no_early_alert_and_no_stale_reading_on_sensor_loss);
  RUN_TEST(fixed_and_irregular_log_intervals_use_exact_three_hour_reference);
  RUN_TEST(gap_does_not_create_a_trend_and_history_recovers);
  RUN_TEST(timer_wake_and_rtc_adjustment_preserve_intervals);
  return UNITY_END();
}
