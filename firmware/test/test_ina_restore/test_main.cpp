#include <unity.h>
#include "ina_restore.h"

void setUp() {}
void tearDown() {}

namespace {
struct Meter {
  unsigned calls = 0;
  bool ok = false;
  void setCalibration_16V_400mA() { ++calls; }
  bool success() const { return ok; }
};

void a_healthy_transition_never_waits() {
  Meter m;
  m.ok = true;
  sleep_power::InaRestore gate;
  for (uint32_t t = 0; t < 100; ++t) TEST_ASSERT_TRUE(gate.apply(m, t));
  TEST_ASSERT_EQUAL_UINT32(100, m.calls);
}

void no_bus_flood_after_fault_and_normal_recovery() {
  Meter m;
  sleep_power::InaRestore gate;
  for (uint32_t t = 0; t < 60000; t += 2) {
    TEST_ASSERT_FALSE(gate.apply(m, t));
  }
  TEST_ASSERT_EQUAL_UINT32(240, m.calls);
  m.ok = true;
  TEST_ASSERT_FALSE(gate.apply(m, 59999));
  TEST_ASSERT_TRUE(gate.apply(m, 60000));
  TEST_ASSERT_EQUAL_UINT32(241, m.calls);
  TEST_ASSERT_TRUE(gate.apply(m, 60001));
}

void retry_survives_millis_rollover() {
  Meter m;
  sleep_power::InaRestore gate;
  TEST_ASSERT_FALSE(gate.apply(m, UINT32_MAX-70));
  m.ok = true;
  TEST_ASSERT_FALSE(gate.apply(m, 178));
  TEST_ASSERT_EQUAL_UINT32(1, m.calls);
  TEST_ASSERT_TRUE(gate.apply(m, 179));
  TEST_ASSERT_EQUAL_UINT32(2, m.calls);
}

void new_averaging_session_resets_failure() {
  Meter m;
  sleep_power::InaRestore gate;
  TEST_ASSERT_FALSE(gate.apply(m, 200));
  gate.reset();
  m.ok = true;
  TEST_ASSERT_TRUE(gate.apply(m, 201));
  TEST_ASSERT_EQUAL_UINT32(2, m.calls);
}
}  // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(a_healthy_transition_never_waits);
  RUN_TEST(no_bus_flood_after_fault_and_normal_recovery);
  RUN_TEST(retry_survives_millis_rollover);
  RUN_TEST(new_averaging_session_resets_failure);
  return UNITY_END();
}
