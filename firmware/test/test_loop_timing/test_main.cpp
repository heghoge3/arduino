#include <unity.h>
#include "loop_timing.h"
#include <stdio.h>
#include <string.h>
void setUp() {}
void tearDown() {}
using namespace looptiming;

void exact_zero_millis_is_a_valid_start() {
  Window w;
  TEST_ASSERT_EQUAL_UINT32(0,w.begin(0,true).total);
  w.finish(1,"FRONT");
  w.finish(3,"SENSE");
  w.finish(2051,"POINT");
  w.finish(2052,"LOG");
  const auto s=w.begin(2053,false);
  TEST_ASSERT_EQUAL_UINT32(2053,s.total);
  TEST_ASSERT_EQUAL_UINT32(2048,s.longest);
  TEST_ASSERT_EQUAL_STRING("POINT",s.stage);
  w.finish(2300,"CMD");
  const auto off=w.begin(9988,true);
  TEST_ASSERT_EQUAL_UINT32(7935,off.total);
  TEST_ASSERT_NULL(off.stage);
  TEST_ASSERT_EQUAL_UINT32(0,off.longest);
}

void no_spurious_delay_after_off_with_usb_or_motion_test() {
  Window w;
  w.begin(15,true);
  w.finish(20,"BLE");
  w.suspend();
  TEST_ASSERT_FALSE(w.detailed());
  w.finish(200005,"FRONT");
  w.suspend();
  const auto s=w.begin(9397639,true);
  TEST_ASSERT_EQUAL_UINT32(0,s.total);
  TEST_ASSERT_NULL(s.stage);
  const auto awake=w.begin(9397641,true);
  TEST_ASSERT_EQUAL_UINT32(2,awake.total);
  TEST_ASSERT_EQUAL_STRING("IDLE",awake.stage);
}

void real_gap_remains_visible_and_fits_log() {
  Window w;
  w.begin(UINT32_MAX-20,true);
  w.finish(UINT32_MAX-11,"CMD");
  w.finish(9397600,"SYNC");
  const auto s=w.begin(9397603,true);
  TEST_ASSERT_EQUAL_UINT32(9397624,s.total);
  TEST_ASSERT_EQUAL_UINT32(9397612,s.longest);
  TEST_ASSERT_EQUAL_STRING("SYNC",s.stage);
  char text[81];
  const int bytes=snprintf(text,sizeof(text),"цикл стоял %lu мс | %s %lu",
      (unsigned long)UINT32_MAX,"FRONT",(unsigned long)UINT32_MAX);
  TEST_ASSERT_TRUE(bytes>0 && bytes<=80);
}

void all_boundaries_and_maxima_survive_wrap() {
  const char* labels[]={"FRONT","SENSE","TICK","POINT","LOG","LCD","CMD","SYNC","CARD","BLE","USB","IDLE"};
  Window w;
  for (unsigned int offset=0;offset<512;offset++) {
    for (unsigned int slow=0;slow<12;slow++) {
      uint32_t t=UINT32_MAX-offset;
      w.begin(t,true);
      for (unsigned int n=0;n<12;n++) {
        t+=n==slow ? 2001 : 7;
        if (n<11) w.finish(t,labels[n]);
      }
      const auto s=w.begin(t,true);
      TEST_ASSERT_EQUAL_UINT32(2078,s.total);
      TEST_ASSERT_EQUAL_UINT32(2001,s.longest);
      TEST_ASSERT_EQUAL_STRING(labels[slow],s.stage);
    }
  }
}

int main(int,char**) {
  UNITY_BEGIN();
  RUN_TEST(exact_zero_millis_is_a_valid_start);
  RUN_TEST(no_spurious_delay_after_off_with_usb_or_motion_test);
  RUN_TEST(real_gap_remains_visible_and_fits_log);
  RUN_TEST(all_boundaries_and_maxima_survive_wrap);
  return UNITY_END();
}
