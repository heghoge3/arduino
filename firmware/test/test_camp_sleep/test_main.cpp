#include <unity.h>
#include <stdint.h>
#include <string.h>
#include "camp_sleep.h"
#include "logic.h"
#include "steps.h"

using namespace campsleep;
namespace {
Conditions camp() { return {true,true,true,false,true,true,true,true,false,false}; }

void controller_is_parked_once_per_radio_window() {
  auto c=camp();
  c.radioStarted=true;
  TEST_ASSERT_TRUE(choose(c)==Action::Awake);
  c.radioSettled=true;
  TEST_ASSERT_TRUE(choose(c)==Action::ParkRadio);
  c.radioStarted=false;
  for (unsigned i=0;i<1500;++i) TEST_ASSERT_TRUE(choose(c)==Action::Light);
  c.idle=false; // beacon due
  TEST_ASSERT_TRUE(choose(c)==Action::Awake);
}
void never_timer_only_during_normal_polling_recording() {
  for (unsigned i=0;i<64;++i) {
    auto c=camp();
    c.resting=i&1; c.idle=i&2; c.safeCamp=i&4; c.quiet=i&8;
    c.radioStarted=i&16; c.radioSettled=i&32;
    auto a=choose(c);
    TEST_ASSERT_TRUE(a!=Action::Deep);
    if (!(c.resting && c.idle && c.safeCamp && c.quiet)) TEST_ASSERT_TRUE(a==Action::Awake);
    c.hasAccel=c.pollOnly=false;
    TEST_ASSERT_TRUE(choose(c)==Action::Awake);
  }
}
void previous_sleep_paths_are_retained() {
  auto c=camp();
  c.lowPower=true;
  TEST_ASSERT_TRUE(choose(c)==Action::Deep);
  c=camp(); c.recording=false; c.hasAccel=false;
  TEST_ASSERT_TRUE(choose(c)==Action::Deep);
  c=camp(); c.pollOnly=false;
  TEST_ASSERT_TRUE(choose(c)==Action::Deep);
  c.idle=false;
  TEST_ASSERT_TRUE(choose(c)==Action::Awake);
}
void stillness_requires_fresh_uninterrupted_samples() {
  Motion m;
  TEST_ASSERT_FALSE(m.quiet(40000));
  for(uint32_t t=0;t<=3000;t+=40) m.sample(t,0,0,1,false);
  TEST_ASSERT_TRUE(m.quiet(3000));
  TEST_ASSERT_FALSE(m.quiet(3040));
  m.sample(3040,.1f,0,1,false);
  TEST_ASSERT_FALSE(m.quiet(3040));
  for(uint32_t t=3080;t<=6080;t+=40) m.sample(t,.1f,0,1,false);
  TEST_ASSERT_TRUE(m.quiet(6085));
  m.sample(6120,.1f,0,1,true);
  TEST_ASSERT_FALSE(m.quiet(6120));
  m.sample(12000,.1f,0,1,false);
  TEST_ASSERT_FALSE(m.quiet(12000));
  m.reset();
  TEST_ASSERT_FALSE(m.quiet(12000));
}
void expired_wake_timer_never_reactivates_after_weeks_of_uptime() {
  AwakeTimer wake;
  TEST_ASSERT_FALSE(wake.active(0x80000000u));
  wake.extend(10,120000);
  TEST_ASSERT_TRUE(wake.active(120009));
  TEST_ASSERT_FALSE(wake.active(120010));
  TEST_ASSERT_FALSE(wake.active(0x80000000u + 120010));
  TEST_ASSERT_FALSE(wake.active(UINT32_MAX));
  TEST_ASSERT_FALSE(wake.active(10)); // full millis rollover
  const uint32_t start=UINT32_MAX-4000;
  wake.extend(start,30000); // motion
  wake.extend(start+500,3000); // button cannot shorten an existing hold
  TEST_ASSERT_TRUE(wake.active(start+29999));
  wake.extend(start+29999,600000); // console extends the old hold
  TEST_ASSERT_TRUE(wake.active(start+29999+599999));
  TEST_ASSERT_FALSE(wake.active(start+29999+600000));
  wake.extend(0x90000000u,3000);
  TEST_ASSERT_TRUE(wake.active(0x90000000u+2999));
  TEST_ASSERT_FALSE(wake.active(0x90000000u+3000));
}

void deadlines_preserve_steps_and_recording_across_wrap() {
  TEST_ASSERT_EQUAL(38000,napUs(1000,1000,1000));
  TEST_ASSERT_EQUAL(8000,napUs(1990,1990,1000));
  TEST_ASSERT_EQUAL(0,napUs(2000,1999,1000));
  TEST_ASSERT_EQUAL(0,napUs(1000,960,1000));
  TEST_ASSERT_EQUAL(0,napUs(1000,965,1000));
  TEST_ASSERT_EQUAL(18000,napUs(10,UINT32_MAX-9,UINT32_MAX-499));
  Motion m;
  for(uint32_t t=0;t<=3040;t+=40) m.sample(UINT32_MAX-1000+t,0,0,1,false);
  TEST_ASSERT_TRUE(m.quiet(2040));
}
void light_time_keeps_fractions_and_early_wake() {
  Stats s{};
  for (int i=0;i<250;++i) s.add(38000,34000);
  TEST_ASSERT_EQUAL(8,s.lightS);
  TEST_ASSERT_EQUAL(500000,s.remainderUs);
  s.add(38000,1800);
  s.add(38000,999999);
  s.add(0,9999);
  s.add(38000,-1);
  TEST_ASSERT_EQUAL(539800,s.remainderUs);
  TEST_ASSERT_EQUAL(252,s.naps);
}
void first_two_steps_survive_quiet_rebase() {
  steps::Detector d;
  for (unsigned t=0;t<=6000;t+=40) d.feed(0,0,1,t);
  d.setCount(100);
  d.afterQuietCamp();
  d.feed(0,0,1.4f,40);
  TEST_ASSERT_TRUE(d.recentPeak(50));
  TEST_ASSERT_EQUAL(100,d.count());
  for(unsigned t=80;t<560;t+=40) d.feed(0,0,1,t);
  TEST_ASSERT_TRUE(d.feed(0,0,1.4f,560));
  TEST_ASSERT_EQUAL(102,d.count());
  TEST_ASSERT_FALSE(d.recentPeak(2601));
}
void simulated_night_preserves_sampling_cadence_and_returns_to_gps() {
  logic::PowerLogic power;
  steps::Detector detector;
  Stats stats{};
  unsigned saved=0;
  uint32_t nextLog=0, nextBeacon=0;
  for (uint32_t sec=0;sec<8*3600;++sec) {
    TEST_ASSERT_TRUE(power.update(sec,70,detector.count())==logic::CAMP);
    if (sec==nextLog) { ++saved; nextLog+=power.logIntervalS(); }
    bool beacon=sec==nextBeacon;
    if (beacon) {
      nextBeacon+=power.beaconIntervalS(30);
      if (sec) detector.afterQuietCamp();
    }
    for (unsigned i=0;i<25;++i) {
      const uint32_t now=sec*1000+i*40;
      detector.feed(0,0,1,now);
      if (beacon || sec<3) continue;
      const uint32_t nap=napUs(now+2,now,sec*1000);
      TEST_ASSERT_TRUE(now+2+nap/1000 < (sec+1)*1000);
      stats.add(nap,nap);
    }
  }
  TEST_ASSERT_EQUAL(480,saved);
  TEST_ASSERT_EQUAL(0,detector.count());
  TEST_ASSERT_GREATER_THAN(7*3600,stats.lightS);
  const unsigned end=8*3600;
  for (unsigned t=0;t<6500;t+=40) {
    detector.feed(0,0,t%520==0 ? 1.4f : 1.0f, end*1000+t);
    if (t%1000==0) power.update(end+t/1000,70,detector.count());
  }
  TEST_ASSERT_TRUE(power.gpsContinuous(logic::GPS_ALWAYS));
  TEST_ASSERT_EQUAL(10,power.logIntervalS());
  // The final peak occurs between the sixth and seventh second ticks.
  for (unsigned t=7;t<307;++t)
    TEST_ASSERT_TRUE(power.update(end+t,70,detector.count())==logic::MOVING);
  TEST_ASSERT_TRUE(power.update(end+307,70,detector.count())==logic::CAMP);
}
}
int main() {
  UNITY_BEGIN();
  RUN_TEST(controller_is_parked_once_per_radio_window);
  RUN_TEST(never_timer_only_during_normal_polling_recording);
  RUN_TEST(previous_sleep_paths_are_retained);
  RUN_TEST(stillness_requires_fresh_uninterrupted_samples);
  RUN_TEST(expired_wake_timer_never_reactivates_after_weeks_of_uptime);
  RUN_TEST(deadlines_preserve_steps_and_recording_across_wrap);
  RUN_TEST(light_time_keeps_fractions_and_early_wake);
  RUN_TEST(first_two_steps_survive_quiet_rebase);
  RUN_TEST(simulated_night_preserves_sampling_cadence_and_returns_to_gps);
  return UNITY_END();
}
