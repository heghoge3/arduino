#include <unity.h>
#include <stdint.h>
#include "camp_sleep.h"

using namespace campsleep;
void setUp() {}
void tearDown() {}

namespace {
// Independent expectations. Do not derive the acceptance thresholds from
// the constants being tested.
uint32_t expected(uint32_t age) {
  return age<3000 ? 40 : age<900000 ? 100 : age<3600000 ? 250 : 500;
}

void exact_boundaries_and_freshness_across_millis_wrap() {
  Motion m;
  const uint32_t start=UINT32_MAX-900049;
  for (uint32_t age=0;age<=3600500;age+=m.intervalMs()) {
    const uint32_t now=start+age;
    m.sample(now,0,0,1,false,m.intervalMs());
    const uint32_t ms=expected(age);
    TEST_ASSERT_EQUAL_UINT32(ms,m.intervalMs());
    TEST_ASSERT_EQUAL(age>=3000,m.quiet(now+ms-1,ms));
    TEST_ASSERT_FALSE(m.quiet(now+ms,ms));
  }
}

void planned_spacing_survives_but_steps_tilt_outages_and_reset_cancel_it() {
  Motion m;
  for (uint32_t ms=0;ms<=3600000;ms+=m.intervalMs())
    m.sample(ms,0,0,1,false,m.intervalMs());
  for (unsigned n=0;n<5;++n) {
    Motion copy=m;
    copy.sample(3600660,0,0,1,false,500);
    TEST_ASSERT_EQUAL_UINT32(500,copy.intervalMs());
    if (n==0) copy.sample(3601160,0,0,1,true,500);
    if (n==1) copy.sample(3601160,.07f,0,1,false,500);
    if (n==2) copy.sample(3601321,0,0,1,false,500);
    if (n==3) copy.reset();
    if (n==4) {
      // Gradual changes must accumulate against the original gravity vector.
      copy.sample(3601160,0,.035f,1,false,500);
      copy.sample(3601660,0,.07f,1,false,500);
    }
    TEST_ASSERT_EQUAL_UINT32(40,copy.intervalMs());
  }
}

void saved_quiet_requires_new_samples_and_the_same_orientation() {
  Motion m;
  for (uint32_t ms=0;ms<=900000;ms+=m.intervalMs())
    m.sample(ms,0,0,1,false,m.intervalMs());
  const auto saved=m.park();
  const uint32_t gaps[]={1,5000,0,5001,1000,1000};
  for (unsigned i=0;i<6;++i) {
    Motion fresh;
    fresh.resume(saved,gaps[i]);
    TEST_ASSERT_FALSE(fresh.quiet(10));
    for (uint32_t ms=10;ms<=3010;ms+=40) {
      TEST_ASSERT_EQUAL_UINT32(40,fresh.intervalMs());
      fresh.sample(ms,i==4 ? 1 : 0,0,i==4 ? 0 : 1,i==5 && ms==10);
    }
    TEST_ASSERT_EQUAL_UINT32(i<2 ? 250 : 100,fresh.intervalMs());
  }
}

void slow_beacon_or_sd_tick_preserves_only_verified_quiet() {
  Motion m;
  for (uint32_t ms=0;ms<=900000;ms+=m.intervalMs())
    m.sample(ms,0,0,1,false,m.intervalMs());
  for (unsigned i=0;i<5;++i) {
    Motion copy=m;
    const uint32_t gap=i==4 ? 5100 : 350;
    copy.serviced(40);
    copy.serviced(i==2 ? 40 : gap-50);
    const uint32_t now=900000+gap;
    for (uint32_t t=now;t<=now+3000;t+=40) {
      copy.sample(t,i==1 ? .2f : 0,0,1,i==3 && t==now);
      if (t<now+3000) TEST_ASSERT_EQUAL_UINT32(40,copy.intervalMs());
    }
    TEST_ASSERT_EQUAL_UINT32(i==0 ? 250 : 100,copy.intervalMs());
    copy.sample(now+3500,0,0,1,false);
    TEST_ASSERT_EQUAL_UINT32(0,copy.park().stillMs);
  }
}

void sample_and_second_deadlines_keep_the_earlier_wakeup() {
  const uint32_t periods[]={100,250,500};
  for (uint32_t period:periods) {
    const uint32_t now=20;
    TEST_ASSERT_EQUAL_UINT32((period-12)*1000,napUs(now,now-10,now-500,period));
    TEST_ASSERT_EQUAL_UINT32(8000,napUs(now,now-5,now-990,period));
    TEST_ASSERT_EQUAL_UINT32(0,napUs(now,now-5,now-1000,period));
    TEST_ASSERT_EQUAL_UINT32(0,napUs(now,now-period,now,period));
    TEST_ASSERT_EQUAL_UINT32(0,napUs(now,now-period+5,now,period));
    TEST_ASSERT_TRUE(altitudeFreshMs(period)>=period);
    TEST_ASSERT_TRUE(altitudeFreshMs(period)<period+160);
  }
  TEST_ASSERT_EQUAL_UINT32(250,altitudeFreshMs(40));
}

void eight_hours_with_radio_restarts_reach_all_tiers_and_detect_motion() {
  // Every minute: a local clock reset, a three-second recheck, a period of
  // light sleep, a four-second beacon at 25 Hz and a one-second restart gap.
  Motion m;
  Stats stats{};
  uint32_t readings=0, ticks=0, logs=0;
  for (uint32_t minute=0;minute<480;++minute) {
    Cadence schedule;
    for (uint32_t ms=0;ms<=59000;ms+=schedule.period) {
      m.sample(ms,0,0,1,false,schedule.planned);
      stats.sampled(schedule.period);
      schedule.sampled();
      ++readings;
      if (ms%1000==0) {
        ++ticks;
        if (ms==0) ++logs;
      }
      if (ms==3000) TEST_ASSERT_EQUAL_UINT32(expected(minute*60000+ms),m.intervalMs());
      const auto action=ms>=55000 || !m.quiet(ms) ? Action::Awake : Action::Light;
      schedule.select(action,m);
      if (ms>=55000) TEST_ASSERT_EQUAL_UINT32(40,schedule.period);
      if (schedule.period==40) continue;
      const uint32_t tick=ms-ms%1000;
      const uint32_t nap=napUs(ms+3,ms,tick,schedule.period);
      TEST_ASSERT_TRUE(nap>0 && ms+3+nap/1000<tick+1000);
      stats.add(nap,nap);
    }
    if (minute==479) break;
    const auto saved=m.park();
    m=Motion{};
    m.resume(saved,1000);
  }
  TEST_ASSERT_EQUAL_UINT32(480,logs);
  TEST_ASSERT_EQUAL_UINT32(28800,ticks);
  TEST_ASSERT_TRUE(stats.shortPolls && stats.restPolls && stats.longPolls);
  TEST_ASSERT_TRUE(readings<180000);  // 720,000 at 25 Hz throughout
  TEST_ASSERT_EQUAL_UINT32(500,m.intervalMs());
  Cadence interrupted;
  interrupted.select(Action::Light,m);
  interrupted.select(Action::Awake,m); // A button woke the device 350 ms into a nap.
  TEST_ASSERT_EQUAL_UINT32(40,interrupted.period);
  TEST_ASSERT_EQUAL_UINT32(500,interrupted.planned);
  m.sample(59350,0,0,1,false,interrupted.planned);
  TEST_ASSERT_EQUAL_UINT32(500,m.intervalMs());
  interrupted.sampled();
  TEST_ASSERT_EQUAL_UINT32(40,interrupted.planned);
  m.sample(59390,0,.2f,1,false,interrupted.planned);
  TEST_ASSERT_FALSE(m.quiet(59390));
  TEST_ASSERT_EQUAL_UINT32(40,m.intervalMs());
}
} // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(exact_boundaries_and_freshness_across_millis_wrap);
  RUN_TEST(planned_spacing_survives_but_steps_tilt_outages_and_reset_cancel_it);
  RUN_TEST(saved_quiet_requires_new_samples_and_the_same_orientation);
  RUN_TEST(slow_beacon_or_sd_tick_preserves_only_verified_quiet);
  RUN_TEST(sample_and_second_deadlines_keep_the_earlier_wakeup);
  RUN_TEST(eight_hours_with_radio_restarts_reach_all_tiers_and_detect_motion);
  return UNITY_END();
}
