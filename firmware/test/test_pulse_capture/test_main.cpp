#include <initializer_list>
#include <unity.h>
#include "logic.h"

void setUp() {}
void tearDown() {}

namespace {
void only_new_accepted_fixes_count() {
  logic::GpsPulse pulse;
  pulse.configure(60);
  TEST_ASSERT_FALSE(pulse.awaitingFirst());
  TEST_ASSERT_TRUE(pulse.update(100,false,false));
  for (uint32_t t=101;t<=105;++t) {
    TEST_ASSERT_TRUE(pulse.update(t,false,true)); // RMC during warm-up.
    TEST_ASSERT_TRUE(pulse.awaitingFirst());
  }
  TEST_ASSERT_TRUE(pulse.update(106,true,true));
  TEST_ASSERT_FALSE(pulse.awaitingFirst());
  TEST_ASSERT_TRUE(pulse.update(107,true,false)); // Old accepted solution.
  TEST_ASSERT_TRUE(pulse.update(108,true,true));
  TEST_ASSERT_FALSE(pulse.update(109,true,true));
  TEST_ASSERT_FALSE(pulse.awaitingFirst());
  TEST_ASSERT_FALSE(pulse.update(159,false,false));
  TEST_ASSERT_TRUE(pulse.update(160,false,false));
  TEST_ASSERT_TRUE(pulse.awaitingFirst());
}

void pause_or_camp_cancels_the_old_wait() {
  logic::GpsPulse pulse;
  pulse.configure(600);
  TEST_ASSERT_TRUE(pulse.update(10,false,false));
  TEST_ASSERT_FALSE(pulse.update(30,false,false));
  TEST_ASSERT_FALSE(pulse.update(31,false,false));
  pulse.stop();
  TEST_ASSERT_TRUE(pulse.update(40,false,false));
  TEST_ASSERT_TRUE(pulse.awaitingFirst());
  TEST_ASSERT_TRUE(pulse.update(41,true,true));
  pulse.stop();
  TEST_ASSERT_TRUE(pulse.update(42,false,false));
  TEST_ASSERT_TRUE(pulse.awaitingFirst());
}

void no_position_cannot_extend_timeout_or_restart_immediately() {
  for (uint16_t period : {15,30,60,120,300,600}) {
    logic::GpsPulse pulse;
    pulse.configure(period);
    for (unsigned t=0;t<20;++t) {
      TEST_ASSERT_TRUE(pulse.update(100+t,false,true));
      TEST_ASSERT_TRUE(pulse.awaitingFirst());
    }
    TEST_ASSERT_FALSE(pulse.update(120,false,true));
    TEST_ASSERT_FALSE(pulse.awaitingFirst());
    const uint32_t next=period<21 ? 121 : 100+period;
    for (uint32_t t=121;t<next;++t) TEST_ASSERT_FALSE(pulse.update(t,false,false));
    TEST_ASSERT_TRUE(pulse.update(next,false,false));
  }
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(only_new_accepted_fixes_count);
  RUN_TEST(pause_or_camp_cancels_the_old_wait);
  RUN_TEST(no_position_cannot_extend_timeout_or_restart_immediately);
  return UNITY_END();
}
