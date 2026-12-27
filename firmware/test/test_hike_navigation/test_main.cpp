#include <unity.h>
#include "body_navigation.h"
#include "geomagnetic.h"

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

void true_azimuth_does_not_depend_on_body_heading() {
  using namespace navigation;
  TrueBearing result{};
  TEST_ASSERT_TRUE(trueBearing(direction({0,1799990000},{0,-1799990000}), result));
  TEST_ASSERT_EQUAL(90, result.degrees);
  TEST_ASSERT_EQUAL(2, result.octant);
  for (unsigned i=0; i<8; ++i) {
    TEST_ASSERT_TRUE(trueBearing({100,double(i*45)}, result));
    TEST_ASSERT_EQUAL(i, result.octant);
  }
  TEST_ASSERT_TRUE(trueBearing({11,22.49},result));
  TEST_ASSERT_EQUAL(0,result.octant);
  TEST_ASSERT_TRUE(trueBearing({11,22.50},result));
  TEST_ASSERT_EQUAL(1,result.octant);
  TEST_ASSERT_TRUE(trueBearing({11,359.9},result));
  TEST_ASSERT_EQUAL(0,result.degrees);
  TEST_ASSERT_EQUAL(0,result.octant);
  TEST_ASSERT_FALSE(trueBearing({10,32},result));
  TEST_ASSERT_FALSE(trueBearing({NAN,32},result));
  TEST_ASSERT_FALSE(trueBearing({400,NAN},result));
}

void no_false_arrow_at_poles_antipodes_or_invalid_coordinates() {
  using namespace navigation;
  auto antipode=direction({300000000,900000000},{-300000000,-900000000});
  TEST_ASSERT_TRUE(isfinite(antipode.meters));
  TEST_ASSERT_TRUE(isnan(antipode.degrees));
  TEST_ASSERT_EQUAL(Turn::Unknown,guidance(antipode,0).turn);
  TEST_ASSERT_TRUE(isnan(direction({900000000,0},{800000000,0}).degrees));
  TEST_ASSERT_TRUE(isnan(direction({900000001,0},{800000000,0}).meters));
  TEST_ASSERT_TRUE(isnan(direction({1,1},{1,1}).degrees));
  TEST_ASSERT_EQUAL(Turn::Near,guidance(direction({1,1},{1,1}),0).turn);
}

void rotation_changes_relative_guidance_but_not_the_goal() {
  using namespace navigation;
  const Direction goal{266,44.4};
  const float north=trueHeading(348,12),east=trueHeading(78,12);
  TEST_ASSERT_FLOAT_WITHIN(.01,0,north);
  TEST_ASSERT_FLOAT_WITHIN(.01,90,east);
  TEST_ASSERT_FLOAT_WITHIN(.01,353,trueHeading(5,-12));
  TEST_ASSERT_EQUAL(Turn::Right,guidance(goal,north).turn);
  TEST_ASSERT_EQUAL(44,guidance(goal,north).degrees);
  TEST_ASSERT_EQUAL(Turn::Left,guidance(goal,east).turn);
  TEST_ASSERT_EQUAL(-46,guidance(goal,east).degrees);
  TEST_ASSERT_EQUAL(14,guidance({500,7},353).degrees);
  TEST_ASSERT_EQUAL(-14,guidance({500,353},7).degrees);
  TEST_ASSERT_EQUAL(Turn::Straight,guidance({500,2},359).turn);
  TEST_ASSERT_EQUAL(Turn::Around,guidance({500,180},0).turn);
  TEST_ASSERT_EQUAL(Turn::Near,guidance({10,120},NAN).turn);
  TEST_ASSERT_EQUAL(Turn::Unknown,guidance({11,120},NAN).turn);
  TEST_ASSERT_EQUAL(Turn::Unknown,guidance({NAN,120},0).turn);
  TEST_ASSERT_EQUAL(Turn::Unknown,guidance({100,NAN},0).turn);
}

void compass_filter_crosses_north_expires_and_never_coasts() {
  navigation::BearingFilter f;
  TEST_ASSERT_TRUE(isnan(f.read(0)));
  f.add(359,0xfffffff0u);
  f.add(1,24);
  TEST_ASSERT_FLOAT_WITHIN(.01,359,f.read(24));
  for (int i=1;i<=8;++i) f.add(2,24+i*40);
  TEST_ASSERT_TRUE(f.read(344)>=0 && f.read(344)<3);
  TEST_ASSERT_TRUE(isnan(f.read(644)));
  f.add(90,645);
  TEST_ASSERT_FLOAT_WITHIN(.01,90,f.read(645));
  f.add(NAN,685);
  TEST_ASSERT_TRUE(isnan(f.read(685)));
  f.add(215,725);
  TEST_ASSERT_FLOAT_WITHIN(.01,215,f.read(725));
  f.reset();
  TEST_ASSERT_TRUE(isnan(f.read(725)));
}

void north_up_map_fits_a_local_goal_and_preserves_zoom_for_far_goals() {
  using namespace navigation;
  Track track;
  track.append(gps(0,1799990000));
  track.append(gps(0,-1799990000));
  const Coordinate here{0,-1799990000},nearby{5000,1799998000},far{3000000,123456789};
  const Overview plain(track,here,nullptr,false),withGoal(track,here,&nearby,false);
  const Overview distant(track,here,&far,false),banner(track,here,&nearby,true);
  TEST_ASSERT_TRUE(withGoal.goalVisible());
  TEST_ASSERT_FALSE(distant.goalVisible());
  TEST_ASSERT_DOUBLE_WITHIN(.01,plain.metresPerPixel(),distant.metresPerPixel());
  TEST_ASSERT_TRUE(plain.metresPerPixel()<3);
  TEST_ASSERT_TRUE(withGoal.pixel(here).x>withGoal.pixel(track.begin()->position).x);
  TEST_ASSERT_TRUE(withGoal.pixel(here).y>withGoal.pixel(nearby).y);
  TEST_ASSERT_TRUE(banner.pixel(nearby).y>=20 && banner.pixel(here).y<=40);
  Track empty;
  const Overview single(empty,here,nullptr,false);
  TEST_ASSERT_EQUAL(72,single.pixel(here).x);
  TEST_ASSERT_EQUAL(25,single.pixel(here).y);
}

// NCEI WMM2025_TestValues.txt. Printed declinations are rounded to 0.01 deg.
void declination_matches_published_wmm2025_vectors() {
  using namespace geomagnetic;
  const struct { double year,lat,lon,km,degrees; } cases[]={
    {2025,89,-121,28,-99.77},{2025,-50,-103,3,27.96},{2027.5,-13,-59,0,-17.49},
    {2028,-76,-75,1,29.87},{2029.5,-18,138,77,4.45}
  };
  for (const auto& sample:cases) {
    const auto field=evaluate(sample.year,sample.lat,sample.lon,sample.km);
    TEST_ASSERT_DOUBLE_WITHIN(.0051,sample.degrees,atan2(field.east,field.north)*180/M_PI);
  }
  TEST_ASSERT_FLOAT_WITHIN(.0051,-17.49f,declination(1814529600u,-13,-59));
  TEST_ASSERT_FLOAT_WITHIN(.01,12.10f,declination(1782864000u,60,30));
  TEST_ASSERT_TRUE(isnan(declination(1735689600u,89,-121)));
  TEST_ASSERT_TRUE(isnan(declination(1735689599u,60,30)));
  TEST_ASSERT_TRUE(isfinite(declination(1893455999u,60,30)));
  TEST_ASSERT_TRUE(isnan(declination(1893456000u,60,30)));
  TEST_ASSERT_TRUE(isnan(declination(1782864000u,91,30)));
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(true_azimuth_does_not_depend_on_body_heading);
  RUN_TEST(no_false_arrow_at_poles_antipodes_or_invalid_coordinates);
  RUN_TEST(rotation_changes_relative_guidance_but_not_the_goal);
  RUN_TEST(compass_filter_crosses_north_expires_and_never_coasts);
  RUN_TEST(north_up_map_fits_a_local_goal_and_preserves_zoom_for_far_goals);
  RUN_TEST(declination_matches_published_wmm2025_vectors);
  RUN_TEST(bearing_uses_true_north_and_wraps_at_the_antimeridian);
  RUN_TEST(points_without_a_trusted_fix_break_the_geometry);
  RUN_TEST(compaction_carries_a_break_from_a_discarded_sample);
  RUN_TEST(target_ble_distinguishes_zero_coordinates_from_clear);
  return UNITY_END();
}
