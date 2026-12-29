#include <unity.h>
#include <cmath>
#include <initializer_list>
#include <cstdint>
#include "camp_sleep.h"
#include "steps.h"

namespace {
using namespace campsleep;

// Restore a verified quiet orientation after a radio nap, then confirm it
// over three seconds at the ordinary 25 Hz rate exactly as in the main loop.
void warm(Motion& motion, steps::Detector& detector, uint32_t base, uint32_t tier) {
  motion.resume({tier == 500 ? LongAfterMs : RestAfterMs, 0, 0, 1}, 1000);
  for (uint32_t t = 0; t <= 3000; t += 40) {
    detector.feed(0,0,1,base+t);
    motion.sample(base+t,0,0,1,false);
  }
  TEST_ASSERT_EQUAL_UINT32(tier,motion.intervalMs());
}

void walking_at_two_hz_cannot_hide_between_every_poll() {
  for (unsigned tier : {250,500}) for (unsigned phase : {0,250}) {
    Motion motion;
    steps::Detector detector;
    Cadence schedule;
    constexpr uint32_t base = UINT32_MAX-4500;
    warm(motion,detector,base,tier);
    unsigned detected = 0;
    for (unsigned t = 0; t < 30000;) {
      const auto now = base+3000+t;
      schedule.select(motion.quiet(now,schedule.period) ? Action::Light : Action::Awake,motion);
      t += schedule.period;
      const uint32_t sample = base+3000+t;
      const float z = 1 + .25*std::sin((t + phase)*6.283185307179586/500.);
      const bool step = detector.feed(0,0,z,sample);
      motion.sample(sample,0,0,z,step || detector.recentPeak(sample),schedule.planned);
      schedule.sampled();
      if (!detected && motion.intervalMs()==40) detected=t;
    }
    TEST_ASSERT_TRUE(detected>0 && detected<=6000);
    TEST_ASSERT_TRUE(detector.count()>=44 && detector.count()<=60);
  }
}

void quiet_sampling_keeps_the_same_time_grid_and_second_deadline() {
  for (unsigned tier : {250,500}) {
    Motion motion;
    steps::Detector detector;
    Cadence schedule;
    warm(motion,detector,0,tier);
    Stats stats{};
    unsigned seconds=0,readings=0,t=0;
    while (t < 60000) {
      schedule.select(Action::Light,motion);
      const auto period=schedule.period;
      schedule.select(Action::Light,motion);  // repeated main loop pass
      TEST_ASSERT_EQUAL_UINT32(period,schedule.period);
      TEST_ASSERT_TRUE(period>=125 && period<=tier);
      TEST_ASSERT_TRUE(altitudeFreshMs(period)>=period);
      TEST_ASSERT_TRUE(altitudeFreshMs(period)<=altitudeFreshMs(tier));
      const auto nap=napUs(t+3,t,t-t%1000,period);
      TEST_ASSERT_TRUE(nap && t+3+nap/1000<t-t%1000+1000);
      t+=period;
      ++readings;
      stats.sampled(period);
      if(t%1000==0)++seconds;
      const bool step=detector.feed(0,0,1,3000+t);
      motion.sample(3000+t,0,0,1,step,schedule.planned);
      schedule.sampled();
    }
    TEST_ASSERT_EQUAL_UINT32(60000,t);
    TEST_ASSERT_EQUAL_UINT32(60,seconds);
    TEST_ASSERT_EQUAL_UINT32(60000/tier+10,readings);
    TEST_ASSERT_EQUAL_UINT32(20,stats.splitPolls);
    TEST_ASSERT_EQUAL_UINT32(readings,stats.restPolls+stats.longPolls+stats.splitPolls);
    TEST_ASSERT_EQUAL_UINT32(0,detector.count());
  }
}

void scheduler_does_not_add_polls_if_wake_timing_is_irregular() {
  for (unsigned tier : {250,500}) {
    Motion motion;
    steps::Detector detector;
    Cadence schedule;
    warm(motion,detector,0,tier);
    unsigned t=3000;
    for (unsigned i=0; i<200; ++i) {
      schedule.select(Action::Light,motion);
      TEST_ASSERT_EQUAL_UINT32(tier,schedule.period);
      t+=tier+(i%3);
      motion.sample(t,0,0,1,false,schedule.planned);
      schedule.sampled();
    }
    schedule.select(Action::Awake,motion);
    TEST_ASSERT_EQUAL_UINT32(40,schedule.period);
    motion.reset();
    TEST_ASSERT_EQUAL_UINT32(40,motion.intervalMs());
  }
}
void button_and_radio_interruptions_still_require_fresh_samples() {
  Motion motion;
  steps::Detector detector;
  Cadence schedule;
  warm(motion,detector,0,500);
  unsigned t=3000;
  while (t<8500) {
    schedule.select(Action::Light,motion);
    t+=schedule.period;
    motion.sample(t,0,0,1,false,schedule.planned);
    schedule.sampled();
  }
  schedule.select(Action::Light,motion);
  TEST_ASSERT_EQUAL_UINT32(375,schedule.period);
  schedule.select(Action::Awake,motion);
  TEST_ASSERT_EQUAL_UINT32(40,schedule.period);
  TEST_ASSERT_EQUAL_UINT32(375,schedule.planned);
  motion.sample(t+200,0,0,1,false,schedule.planned);
  schedule.sampled();
  schedule.select(Action::Light,motion);
  TEST_ASSERT_EQUAL_UINT32(500,schedule.period);
  motion.resume(motion.park(),500);
  schedule.sampled();
  for(unsigned ms=0;ms<=3000;ms+=40) {
    motion.sample(ms,0,0,1,false,schedule.planned);
    schedule.sampled();
    schedule.select(Action::Light,motion);
    TEST_ASSERT_EQUAL_UINT32(ms<3000 ? 40 : 500,schedule.period);
  }
}

}  // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(walking_at_two_hz_cannot_hide_between_every_poll);
  RUN_TEST(quiet_sampling_keeps_the_same_time_grid_and_second_deadline);
  RUN_TEST(scheduler_does_not_add_polls_if_wake_timing_is_irregular);
  RUN_TEST(button_and_radio_interruptions_still_require_fresh_samples);
  return UNITY_END();
}
