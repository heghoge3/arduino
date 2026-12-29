#include <unity.h>
#include <initializer_list>
#include <math.h>
#include "kilometer_bell.h"
#include "sound_player.h"

void setUp() {}
void tearDown() {}

namespace {
using walking::KilometerBell;

KilometerBell walkingTo(double end=999.75,uint32_t start=0,uint32_t steps=0) {
  KilometerBell bell;
  for (uint32_t i=0;i<8;++i)
    TEST_ASSERT_FALSE(bell.observe(1,start+i*1000,steps+i,end+i-8,end+i-7));
  return bell;
}

void exact_boundary_uses_status_integer_metres_across_rollover() {
  for (uint32_t origin:{0u,UINT32_MAX-7620,UINT32_MAX-30}) {
    auto bell=walkingTo(999.99,origin);
    TEST_ASSERT_TRUE(bell.observe(1,origin+8000,8,999.99,1000));
    TEST_ASSERT_FALSE(bell.observe(1,origin+9000,9,1000,1000.0001));
    for (unsigned i=1;i<=2000;++i)
      TEST_ASSERT_EQUAL(i%1000==0,bell.observe(1,origin+9000+1000*i,9+i,999.0001+i,1000.0001+i));
  }
}

void jumps_rewinds_and_invalid_values_are_consumed() {
  for (double delta:{.249,18.,18.001,1100.,1000000.}) {
    auto bell=walkingTo();
    TEST_ASSERT_EQUAL(delta==18,bell.observe(1,8000,8,999.75,999.75+delta));
    TEST_ASSERT_FALSE(bell.observe(1,9000,9,999.75+delta,992));
    for (unsigned i=0;i<9;++i) {
      // Only a genuinely new crossing after the rewind can sound.
      TEST_ASSERT_EQUAL(delta<.25 && i==7,bell.observe(1,10000+i*1000,10+i,992+i,993+i));
    }
  }
  for (double v:{double(NAN),double(INFINITY),-1.,4294967296.}) {
    auto bell=walkingTo();
    TEST_ASSERT_FALSE(bell.observe(1,8000,8,999.75,v));
    TEST_ASSERT_FALSE(bell.observe(1,9000,9,999.75,1000));
  }
}

void no_signal_on_load_pause_change_reset_or_stall() {
  KilometerBell first;
  TEST_ASSERT_FALSE(first.observe(1,8000,100,999.75,1000));
  for (uint32_t id:{0u,2u}) TEST_ASSERT_FALSE(walkingTo().observe(id,8000,8,999.75,1000));
  for (uint32_t count:{0u,6u,16u}) TEST_ASSERT_FALSE(walkingTo().observe(1,8000,count,999.75,1000));
  TEST_ASSERT_FALSE(walkingTo(999.75,0,UINT32_MAX-7).observe(1,8000,0,999.75,1000));
  TEST_ASSERT_FALSE(walkingTo().observe(1,7000,8,999.75,1000));
  TEST_ASSERT_FALSE(walkingTo().observe(1,10001,8,999.75,1000));
  TEST_ASSERT_FALSE(walkingTo().observe(1,8000,8,990,1000));
  auto paused=walkingTo();
  paused.interrupt();
  TEST_ASSERT_FALSE(paused.observe(1,8000,8,999.75,1000));
}

void no_signal_from_drift_or_one_late_step() {
  auto bell=walkingTo();
  for (unsigned i=8;i<17;++i) TEST_ASSERT_FALSE(bell.observe(1,i*1000,7,999.75,999.75));
  TEST_ASSERT_FALSE(bell.observe(1,17000,8,999.75,1000));
  TEST_ASSERT_FALSE(walkingTo().observe(1,8501,7,999.75,1000));
  KilometerBell one;
  TEST_ASSERT_FALSE(one.observe(1,0,0,999,999));
  TEST_ASSERT_FALSE(one.observe(1,1000,6,999,1000));
}

void near_recovery_boundary_is_skipped_only_once() {
  for (unsigned restored:{899,900,974,999,1000}) {
    KilometerBell bell;
    bell.restored(1,restored);
    for (unsigned m=restored;m<=2000;++m) {
      bool expected=m==2000 || (m==1000 && restored<900);
      TEST_ASSERT_EQUAL(expected,bell.observe(1,m*1000,m,m-1,m));
    }
  }
}

void optional_bell_yields_to_every_existing_sound() {
  using namespace polimer_sounds;
  for (unsigned i=0;i<=unsigned(Id::Clap);++i) {
    const Id other=Id(i);
    if (other==Id::Count || other==Id::Kilometer) continue;
    Player p;
    p.request(other,0,0);
    p.request(Id::Kilometer,0,1);
    TEST_ASSERT_TRUE(p.active()==other);
    p.update(5000);
    TEST_ASSERT_FALSE(p.busy());
    for (unsigned ms:{0u,30u,48u,103u}) {
      p.request(Id::Kilometer,0,0);
      p.update(ms);
      TEST_ASSERT_FALSE(p.rgb());
      p.request(other,0,ms);
      TEST_ASSERT_TRUE(p.active()==other);
      p.stop();
    }
  }
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(exact_boundary_uses_status_integer_metres_across_rollover);
  RUN_TEST(jumps_rewinds_and_invalid_values_are_consumed);
  RUN_TEST(no_signal_on_load_pause_change_reset_or_stall);
  RUN_TEST(no_signal_from_drift_or_one_late_step);
  RUN_TEST(near_recovery_boundary_is_skipped_only_once);
  RUN_TEST(optional_bell_yields_to_every_existing_sound);
  return UNITY_END();
}
