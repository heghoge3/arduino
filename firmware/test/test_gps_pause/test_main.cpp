#include <unity.h>
#include "spoof.h"

void setUp() {}
void tearDown() {}

namespace {
spoof::Result observe(spoof::Detector& detector, uint32_t t, double lat=50) {
  spoof::Input in{};
  in.now=t;
  in.lat=lat;
  in.lon=20;
  return detector.check(in);
}

void no_credit_for_the_pre_pause_recovery_series() {
  spoof::Detector d;
  TEST_ASSERT_FALSE(observe(d,1).spoof);
  TEST_ASSERT_TRUE(observe(d,2,51).uncertain);
  for(unsigned t=3;t<=12;++t) TEST_ASSERT_TRUE(observe(d,t).uncertain);
  d.interruptMeasurements();
  for(unsigned t=13;t<23;++t) TEST_ASSERT_TRUE(observe(d,t).uncertain);
  const auto recovered=observe(d,23);
  TEST_ASSERT_FALSE(recovered.spoof);
  TEST_ASSERT_TRUE(recovered.segmentStart);
}

void a_long_pause_does_not_confirm_a_known_jump() {
  spoof::Detector d;
  TEST_ASSERT_FALSE(observe(d,20).spoof);
  TEST_ASSERT_TRUE(observe(d,21,51).uncertain);
  d.interruptMeasurements();
  for(unsigned t=500;t<525;++t) TEST_ASSERT_TRUE(observe(d,t,51).uncertain);
  TEST_ASSERT_TRUE(d.hasLastGood());
  TEST_ASSERT_EQUAL_DOUBLE(50,d.lastGoodLat());
}

void normal_transit_still_starts_a_new_segment() {
  spoof::Detector d;
  TEST_ASSERT_FALSE(observe(d,50).spoof);
  d.interruptMeasurements();
  const auto next=observe(d,70,50.006);
  TEST_ASSERT_FALSE(next.spoof);
  TEST_ASSERT_TRUE(next.segmentStart);
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(no_credit_for_the_pre_pause_recovery_series);
  RUN_TEST(a_long_pause_does_not_confirm_a_known_jump);
  RUN_TEST(normal_transit_still_starts_a_new_segment);
  return UNITY_END();
}
