#include <initializer_list>
#include <unity.h>
#include "walk_distance.h"
#include "proto.h"
#include "spoof.h"

void setUp() {}
void tearDown() {}

namespace {
void sparse_samples_use_steps_even_if_both_ends_have_gps() {
  const double latitudes[]={59.0009,60.0,59.00001};
  const unsigned intervals[]={121,300,301,330};
  for (auto lat:latitudes) for (auto seconds:intervals) {
    walking::Distance d;
    d.update(100,0,true,true,59,29,1,.75f);
    d.update(100+seconds,40,true,true,lat,29,1,.75f);
    TEST_ASSERT_DOUBLE_WITHIN(.001,30,d.meters());
    d.update(101+seconds,42,true,true,lat+.0001,29,1,.75f);
    TEST_ASSERT_DOUBLE_WITHIN(.01,41.1195,d.meters());
  }
}

void route_geometry_includes_exactly_two_minutes() {
  walking::Distance d;
  d.update(100,0,true,true,59,29,1,.75f);
  d.update(220,40,true,true,59.0009,29,1,.75f);
  TEST_ASSERT_DOUBLE_WITHIN(.1,100.08,d.meters());
}

void stationary_noise_and_a_date_line_crossing() {
  walking::Distance d;
  d.update(0,0,true,true,0,179.99995,1,.75f);
  for (uint32_t t=1; t<=3600; ++t) {
    d.update(t,0,true,true,t%2?.00002:-.00002,179.99995,1,.75f);
  }
  TEST_ASSERT_DOUBLE_WITHIN(.001,0,d.meters());
  d.update(3601,10,true,true,0,-179.99995,1,.75f);
  TEST_ASSERT_DOUBLE_WITHIN(.01,11.1195,d.meters());
}

void clock_correction_keeps_live_geometry() {
  walking::Distance d;
  d.update(1000,0,true,true,59,29,1,.75f);
  d.shiftTime(3600);
  d.update(4601,10,true,true,59.0001,29,1,.75f);
  d.shiftTime(-3600);
  d.update(1002,20,true,true,59.0002,29,1,.75f);
  TEST_ASSERT_DOUBLE_WITHIN(.01,22.239,d.meters());
}

proto::Point point(uint32_t time,uint32_t steps,int32_t offset=0) {
  proto::Point p{};
  p.time=time; p.steps=steps; p.policy2=true; p.src=1;
  p.lat7=590000000+offset; p.lon7=290000000; p.hdop10=10;
  return p;
}

void archive_applies_both_android_limits_to_adjacent_points() {
  const unsigned intervals[]={120,121,300,301,330,331,3600};
  for (auto seconds:intervals) {
    walking::Distance d;
    d.restorePoint(point(100,200),.75f);
    TEST_ASSERT_DOUBLE_WITHIN(.001,0,d.meters());
    d.restorePoint(point(100+seconds,240,9000),.75f);
    const double expected=seconds<=120 ? 100.07543 : (seconds<=330 ? 30 : 0);
    TEST_ASSERT_DOUBLE_WITHIN(.001,expected,d.meters());
    d.restorePoint(point(110+seconds,250,10000),.75f);
    TEST_ASSERT_DOUBLE_WITHIN(.01,expected+11.1195,d.meters());
  }
}

void archived_missing_pair_cannot_draw_a_line_to_the_origin() {
  walking::Distance d;
  auto p=point(100,50);
  p.lat7=0;
  TEST_ASSERT_TRUE(d.restorePoint(p,.75f)); // equator
  p.time=110; p.steps=60; p.lon7=0;
  TEST_ASSERT_FALSE(d.restorePoint(p,.75f)); // POINT missing pair
  p.time=120; p.steps=70; p.lat7=590000000;
  TEST_ASSERT_TRUE(d.restorePoint(p,.75f)); // prime meridian
  TEST_ASSERT_DOUBLE_WITHIN(.001,15,d.meters());
}

void archive_break_keeps_steps_but_gaps_and_resets_do_not() {
  walking::Distance d;
  d.restorePoint(point(100,200),.75f);
  auto b=point(110,240,9000); b.breakBefore=true;
  d.restorePoint(b,.75f);
  TEST_ASSERT_DOUBLE_WITHIN(.001,30,d.meters());
  auto c=point(120,260); c.measurementGap=true;
  d.restorePoint(c,.75f);
  auto paused=point(130,300); paused.src=proto::SRC_PAUSE;
  d.restorePoint(paused,.75f);
  d.restorePoint(point(140,310,9000),.75f);
  d.restorePoint(point(150,0),.75f);
  d.restorePoint(point(145,10,9000),.75f);
  TEST_ASSERT_DOUBLE_WITHIN(.001,30,d.meters());
  auto missing=point(155,20); missing.src=0;
  d.restorePoint(missing,.75f);
  missing.time=486; missing.steps=60;
  d.restorePoint(missing,.75f);
  d.restorePoint(point(496,70),.75f);
  TEST_ASSERT_DOUBLE_WITHIN(.001,45,d.meters());
}

void archive_rejects_non_gps_anchors_and_handles_unknown_hdop() {
  walking::Distance d;
  d.restorePoint(point(100,0),.75f);
  auto b=point(110,10,1000); b.hdop10=proto::HDOP_NA;
  TEST_ASSERT_TRUE(d.restorePoint(b,.75f));
  TEST_ASSERT_DOUBLE_WITHIN(.01,11.1195,d.meters());
  auto c=point(120,20); c.startAnchor=true;
  TEST_ASSERT_FALSE(d.restorePoint(c,.75f));
  c=point(130,30); c.lat7=910000000;
  TEST_ASSERT_FALSE(d.restorePoint(c,.75f));
  c=point(140,40); c.policy2=false; c.spoofMask=spoof::R_RECOVERY;
  TEST_ASSERT_FALSE(d.restorePoint(c,.75f));
  c=point(150,50); c.uncertain=true;
  TEST_ASSERT_FALSE(d.restorePoint(c,.75f));
  TEST_ASSERT_DOUBLE_WITHIN(.01,41.1195,d.meters());
}
}

void archive_ignores_impossible_step_jumps_and_reanchors_once() {
  for (uint32_t seconds : {1u, 5u, 30u, 120u, 330u}) {
    const uint32_t limit = 6 * (seconds + 1);
    for (uint32_t steps : {limit, limit + 1, 0x7fffffffu, 0xffffffffu}) {
      walking::Distance d;
      auto start=point(100,0);
      auto after=point(100+seconds,steps);
      auto next=point(101+seconds,steps+1);
      start.src=after.src=next.src=0;
      d.restorePoint(start,.75f);
      d.restorePoint(after,.75f);
      const double allowed=steps==limit?steps*.75:0.0;
      TEST_ASSERT_DOUBLE_WITHIN(.001,allowed,d.meters());
      d.restorePoint(next,.75f);
      TEST_ASSERT_DOUBLE_WITHIN(.001,allowed+(steps==0xffffffffu?0:.75),d.meters());
    }
  }
  walking::Distance d;
  d.restorePoint(point(100,0),.75f);
  d.restorePoint(point(101,13,9000),.75f);
  TEST_ASSERT_DOUBLE_WITHIN(.001,0,d.meters());
  d.restorePoint(point(111,23,10000),.75f);
  TEST_ASSERT_DOUBLE_WITHIN(.01,11.1195,d.meters());
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(sparse_samples_use_steps_even_if_both_ends_have_gps);
  RUN_TEST(route_geometry_includes_exactly_two_minutes);
  RUN_TEST(stationary_noise_and_a_date_line_crossing);
  RUN_TEST(clock_correction_keeps_live_geometry);
  RUN_TEST(archive_applies_both_android_limits_to_adjacent_points);
  RUN_TEST(archived_missing_pair_cannot_draw_a_line_to_the_origin);
  RUN_TEST(archive_break_keeps_steps_but_gaps_and_resets_do_not);
  RUN_TEST(archive_rejects_non_gps_anchors_and_handles_unknown_hdop);
  RUN_TEST(archive_ignores_impossible_step_jumps_and_reanchors_once);
  return UNITY_END();
}
