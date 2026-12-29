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

namespace {
void short_pulses_use_fractional_steps_only_on_signal_loss() {
  walking::Distance d;
  walking::GpsTail tail;
  uint32_t t=0;
  for (int n=0;n<1000;++n) {
    // A GPS span within noise is tentative until a clean loss.
    const double lat=59+n*.0001;
    d.update(t,t,true,true,lat,29,1,.75f,&tail);
    ++t;
    d.update(t,t,true,true,lat+.00001,29,1,.75f,&tail);
    TEST_ASSERT_DOUBLE_WITHIN(.0001,(t-1)*.75,d.meters());
    ++t;
    d.update(t,t,true,false,0,0,1,.75f,&tail);
    TEST_ASSERT_DOUBLE_WITHIN(.0001,t*.75,d.meters());
    ++t;
    d.update(t,t,true,false,0,0,1,.75f,&tail);
    TEST_ASSERT_DOUBLE_WITHIN(.0001,t*.75,d.meters());
    ++t;
  }
}

void chord_supersedes_steps_and_return_does_not_repeat_the_gap() {
  walking::Distance d;
  walking::GpsTail tail;
  d.update(100,0,true,true,50,20,1,.75f,&tail);
  d.update(101,2,true,true,50,20,1,.75f,&tail);
  d.update(102,4,true,true,50.0001,20,1,.75f,&tail);
  d.update(103,6,true,false,0,0,1,.75f,&tail);
  TEST_ASSERT_DOUBLE_WITHIN(.001,11.11949+1.5,d.meters());
  d.update(104,8,true,true,50.1,20,1,.75f,&tail);
  TEST_ASSERT_DOUBLE_WITHIN(.001,11.11949+3,d.meters());

  d.update(105,10,true,true,50.1,20,1,.50f,&tail);
  d.shiftTime(3600);
  d.update(3706,12,true,true,50.1,20,1,.75f,&tail);
  d.shiftTime(-3600);
  d.update(107,14,true,false,0,0,1,1.0f,&tail);
  // A stride change cannot reprice steps that are already pending.
  TEST_ASSERT_DOUBLE_WITHIN(.001,11.11949+3+1+1.5+2,d.meters());
}

void rest_reset_and_interruption_do_not_create_distance() {
  walking::Distance d;
  walking::GpsTail tail;
  for (unsigned t=0;t<3600;++t)
    d.update(t,0,true,t%15<3,50+(t%2?.00001:0.),20,1,.75f,&tail);
  TEST_ASSERT_DOUBLE_WITHIN(.001,0,d.meters());
  for (unsigned i=0;i<5;++i) {
    d.reset();
    d.update(1,0,true,true,50,20,1,.75f,&tail);
    d.update(2,2,true,true,50,20,1,.75f,&tail);
    if (i==0) d.breakGeometry();
    if (i==1) d.update(3,2,false,false,0,0,1,.75f);
    if (i==2) d.reset(2);
    if (i==3) d.update(3,0,true,true,50,20,1,.75f,&tail);
    if (i==4) d.update(3,2,true,false,0,0,1,.75f); // rejected fix
    d.update(4,d.steps(),true,false,0,0,1,.75f,&tail);
    TEST_ASSERT_DOUBLE_WITHIN(.001,0,d.meters());
  }
}

void replay_accepts_a_clean_end_not_pause_spoof_or_recovery() {
  for (unsigned i=0;i<12;++i) {
    walking::Distance d;
    walking::GpsTail tail;
    d.restorePoint(point(100,0),.75f,&tail);
    d.restorePoint(point(102,3,100),.75f,&tail);
    auto next=point(103,4);
    next.src=0;
    if (i==1) next.breakBefore=true;
    if (i==2) next.startAnchor=true;
    if (i==3) next.spoof=true;
    if (i==4) next.uncertain=true;
    if (i==5) { next.policy2=false; next.spoofMask=spoof::R_RECOVERY; }
    if (i==6) next.src=2;
    if (i==7) next.src=proto::SRC_PAUSE;
    if (i==8) next.measurementGap=true;
    if (i==9) next.steps=0;
    if (i==10) { next.breakBefore=true; next.steps=3; }
    if (i==11) next.time=102;
    d.restorePoint(next,.75f,&tail);
    TEST_ASSERT_DOUBLE_WITHIN(.0001,i<=1?3:(i<=6?.75:0),d.meters());
  }
}

void noise_limit_and_time_bounds_apply_to_the_entire_unconfirmed_span() {
  for (unsigned i=0;i<9;++i) {
    const unsigned duration=i==1 ? 121 : 120;
    const unsigned delay=i==2 ? 331 : 330;
    const float stride=i==3 ? 1.10f : i==4 ? .55f : .75f;
    const unsigned steps=i==3 ? 10 : i==4 ? 19 : i==5 ? 8 : i==6 ? 7 : 6;
    walking::Distance d;
    walking::GpsTail tail;
    d.restorePoint(point(100,0),stride,&tail);
    d.restorePoint(point(160,2),stride,&tail);
    auto last=point(100+duration,steps,100);
    if (i==3 || i==4) last.hdop10=33;
    d.restorePoint(last,stride,&tail);
    auto next=point(last.time+delay,steps);
    next.src=0;
    if (i==7) next.time=last.time;
    if (i==8) { next.time=last.time+1; next.steps+=13; }
    d.restorePoint(next,stride,&tail);
    const bool accepted=i==0 || i==3 || i==4 || i==6;
    TEST_ASSERT_DOUBLE_WITHIN(.00001,accepted?steps*stride:0,d.meters());
  }
}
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
  RUN_TEST(short_pulses_use_fractional_steps_only_on_signal_loss);
  RUN_TEST(chord_supersedes_steps_and_return_does_not_repeat_the_gap);
  RUN_TEST(rest_reset_and_interruption_do_not_create_distance);
  RUN_TEST(replay_accepts_a_clean_end_not_pause_spoof_or_recovery);
  RUN_TEST(noise_limit_and_time_bounds_apply_to_the_entire_unconfirmed_span);
  return UNITY_END();
}
