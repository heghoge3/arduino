#include <unity.h>
#include <math.h>
#include "sun.h"

void setUp() {}
void tearDown() {}

static void polarTransition() {
  // Independent estimates from USNO mean anomaly + sidereal hour angle, to two minutes.
  uint32_t t;
  TEST_ASSERT_TRUE(sun::sunset(1784678400,68.97,33.07,t)); // Murmansk, 2026-07-22 UTC
  TEST_ASSERT_UINT32_WITHIN(120,1784756087,t);
  TEST_ASSERT_TRUE(sun::event(1779321600,68.97,33.07,-0.833,true,t));
  TEST_ASSERT_UINT32_WITHIN(120,1779314640,t); // previous UTC date
  TEST_ASSERT_TRUE(sun::event(1778544000,-77.841,166.68,-6,true,t));
  TEST_ASSERT_UINT32_WITHIN(120,1778545446,t);
  TEST_ASSERT_TRUE(sun::event(1778544000,-77.841,166.68,-6,false,t));
  TEST_ASSERT_UINT32_WITHIN(120,1778548416,t);
}

static void poleAndPolarNight() {
  uint32_t t;
  TEST_ASSERT_TRUE(sun::event(1773792000,90,0,-0.833,true,t));
  TEST_ASSERT_UINT32_WITHIN(900,1773835463,t); // seasonal crossing
  TEST_ASSERT_FALSE(sun::sunset(1784678400,90,0,t));
  TEST_ASSERT_FALSE(sun::sunset(1797811200,78.223,15.646,t));
}

static void invalidInputKeepsOutput() {
  uint32_t t=42;
  TEST_ASSERT_FALSE(sun::sunset(1784678400,NAN,0,t));
  TEST_ASSERT_FALSE(sun::sunset(1784678400,0,INFINITY,t));
  TEST_ASSERT_FALSE(sun::sunset(1784678400,90.01,0,t));
  TEST_ASSERT_FALSE(sun::sunset(1784678400,0,-180.01,t));
  TEST_ASSERT_FALSE(sun::event(1784678400,0,0,NAN,true,t));
  TEST_ASSERT_EQUAL_UINT32(42,t);
}

static void epochBoundary() {
  uint32_t t=42;
  TEST_ASSERT_FALSE(sun::event(0,0,180,-0.833,true,t));
  TEST_ASSERT_FALSE(sun::sunset(UINT32_MAX,0,-180,t));
  TEST_ASSERT_EQUAL_UINT32(42,t);
  TEST_ASSERT_TRUE(sun::sunset(4102358400u,10,180,t)); // 2099-12-31
  TEST_ASSERT_UINT32_WITHIN(120,4102379357u,t);
}

static void sameDisplayedMinuteAsAndroid() {
  // SunCalc timestamps end in 59.5..59.999 s. Rounding to the nearest
  // second would advance the HH:mm label to the next minute.
  uint32_t t;
  TEST_ASSERT_TRUE(sun::sunset(1769904000,59.9386,30.3141,t));
  TEST_ASSERT_EQUAL_UINT32(1769955179u/60,t/60);
  TEST_ASSERT_TRUE(sun::event(1780444800,35.681,139.76,-0.833,true,t));
  TEST_ASSERT_EQUAL_UINT32(1780428359u/60,t/60); // previous UTC date
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(polarTransition);
  RUN_TEST(poleAndPolarNight);
  RUN_TEST(invalidInputKeepsOutput);
  RUN_TEST(epochBoundary);
  RUN_TEST(sameDisplayedMinuteAsAndroid);
  return UNITY_END();
}
