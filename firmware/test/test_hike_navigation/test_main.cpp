#include <unity.h>
#include "hike_navigation.h"

void setUp() {}
void tearDown() {}

proto::Point gps(int32_t lat, int32_t lon, bool startsSegment = false) {
  proto::Point point{};
  point.lat7 = lat;
  point.lon7 = lon;
  point.src = 1;
  point.breakBefore = startsSegment;
  return point;
}

void bearing_uses_true_north_and_wraps_at_the_antimeridian() {
  using navigation::direction;
  TEST_ASSERT_DOUBLE_WITHIN(.01, 0, direction({0, 0}, {10000, 0}).degrees);
  TEST_ASSERT_DOUBLE_WITHIN(.01, 270, direction({0, 0}, {0, -10000}).degrees);
  auto across = direction({0, 1799990000}, {0, -1799990000});
  TEST_ASSERT_DOUBLE_WITHIN(.01, 90, across.degrees);
  TEST_ASSERT_DOUBLE_WITHIN(.2, 222.4, across.meters);
  TEST_ASSERT_DOUBLE_WITHIN(.01, 0, direction({0, 0}, {0, 0}).meters);
}

void points_without_a_trusted_fix_break_the_geometry() {
  navigation::Track track;
  track.append(gps(0, 0));
  auto rejected = gps(0, 100000);
  rejected.uncertain = true;
  track.append(rejected);
  track.append(gps(0, 110000));
  track.append(gps(0, 120000));
  auto pause = gps(0, 130000);
  pause.src = proto::SRC_PAUSE;
  track.append(pause);
  track.append(gps(0, 140000));
  auto gap = gps(0, 150000);
  gap.measurementGap = true;
  track.append(gap);
  TEST_ASSERT_EQUAL(5, track.size());
  TEST_ASSERT_TRUE(track.begin()[0].startsSegment);
  TEST_ASSERT_TRUE(track.begin()[1].startsSegment);
  TEST_ASSERT_FALSE(track.begin()[2].startsSegment);
  TEST_ASSERT_TRUE(track.begin()[3].startsSegment);
  TEST_ASSERT_TRUE(track.begin()[4].startsSegment);
}

void compaction_carries_a_break_from_a_discarded_sample() {
  navigation::Track track;
  for (int i = 0; i <= 128; ++i) track.append(gps(0, 10000 * i, i == 3));
  TEST_ASSERT_LESS_THAN(128, track.size());
  TEST_ASSERT_EQUAL(0, track.begin()->position.lon7);
  TEST_ASSERT_EQUAL(40000, track.begin()[2].position.lon7);
  TEST_ASSERT_TRUE(track.begin()[2].startsSegment);
  TEST_ASSERT_EQUAL(1280000, (track.end() - 1)->position.lon7);
}

void target_ble_distinguishes_zero_coordinates_from_clear() {
  uint8_t bytes[] = {2, proto::CMD_HIKE_TARGET, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0};
  proto::Command command{};
  TEST_ASSERT_EQUAL(proto::ACK_OK, proto::decodeCommand(bytes, sizeof(bytes), command));
  TEST_ASSERT_EQUAL(1, command.flag);
  TEST_ASSERT_EQUAL(1, command.revision);
  bytes[10] = 0;
  TEST_ASSERT_EQUAL(proto::ACK_OK, proto::decodeCommand(bytes, sizeof(bytes), command));
  bytes[11] = 1;
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, proto::decodeCommand(bytes, sizeof(bytes), command));
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, proto::decodeCommand(bytes, sizeof(bytes) - 1, command));
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(bearing_uses_true_north_and_wraps_at_the_antimeridian);
  RUN_TEST(points_without_a_trusted_fix_break_the_geometry);
  RUN_TEST(compaction_carries_a_break_from_a_discarded_sample);
  RUN_TEST(target_ble_distinguishes_zero_coordinates_from_clear);
  return UNITY_END();
}
