#include <unity.h>
#include <initializer_list>
#include <math.h>
#include "kilometer_hint.h"

void setUp() {}
void tearDown() {}
static void boundariesAgreeWithStatus() {
  for (unsigned km : {0u, 1u, 9u, 10u, 98u, 99u, 642u, 998u}) {
    for (unsigned m=0;m<1000;m++) {
      const auto hint=walking::approaching(km*1000+m+.99,true);
      TEST_ASSERT_EQUAL_UINT(m<700 ? 0u : km+1,hint.km);
      TEST_ASSERT_EQUAL_UINT(m<700 ? 0u : 1000-m,hint.left);
      TEST_ASSERT_FALSE(walking::approaching(km*1000+m,false).km);
    }
  }
}
static void limitsAndUnknownCounters() {
  for (double d : {double(NAN),double(INFINITY),-1.,0.,699.999,1000.,999999.,1000000.,1e80})
    TEST_ASSERT_FALSE(walking::approaching(d,true).km);
  auto hint=walking::approaching(700.,true);
  TEST_ASSERT_EQUAL_UINT(1,hint.km);
  TEST_ASSERT_EQUAL_UINT(300,hint.left);
}
int main() {
  UNITY_BEGIN();
  RUN_TEST(boundariesAgreeWithStatus);
  RUN_TEST(limitsAndUnknownCounters);
  return UNITY_END();
}
