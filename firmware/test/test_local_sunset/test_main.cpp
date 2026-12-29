#include <unity.h>
#include "local_sunset.h"

void setUp() {}
void tearDown() {}

static void julyTwoSunsets() {
  sun::LocalSunset s;
  // Murmansk, 2026-07-25. The setting around midnight belongs to the previous
  // solar afternoon, then there is a second sunset near the end of the day.
  const auto early=s.at(1784926860,68.97,33.07,180);
  const auto late=s.at(1784928000,68.97,33.07,180);
  TEST_ASSERT_UINT32_WITHIN(120,1784926983,early);
  TEST_ASSERT_UINT32_WITHIN(120,1785012760,late);
  TEST_ASSERT_EQUAL_UINT32(early,s.at(1784926860,68.97,33.07,180));
}

static void midnightAndZoneChange() {
  sun::LocalSunset s;
  const auto day=s.at(1781967540,35.681,139.76,540); // Tokyo 23:59
  const auto next=s.at(1781967600,35.681,139.76,540);
  TEST_ASSERT_UINT32_WITHIN(90,1781949590,day);
  TEST_ASSERT_UINT32_WITHIN(90,1782036001,next);
  TEST_ASSERT_EQUAL_UINT32(day,s.at(1781967600,35.681,139.76,0));
  TEST_ASSERT_EQUAL_UINT32(next,s.at(1781967600,35.681,139.76,540));
  TEST_ASSERT_EQUAL_UINT32(day,s.at(1781967540,35.681,139.76,540));
}

static void dateLineAndFractionalZone() {
  sun::LocalSunset s;
  TEST_ASSERT_UINT32_WITHIN(90,1782105379,s.at(1782117000,21.31,-157.86,-600));
  TEST_ASSERT_UINT32_WITHIN(90,1798086569,s.at(1798086900,1.872,-157.427,840));
  TEST_ASSERT_UINT32_WITHIN(90,1798783088,s.at(1798794600,-13.829,-171.761,780));
  TEST_ASSERT_UINT32_WITHIN(90,2214130727u,s.at(2214081900u,27.716,85.314,345)); // leap day in 2040
  TEST_ASSERT_UINT32_WITHIN(90,4102379357u,s.at(4102322400u,10,180,720));
  TEST_ASSERT_UINT32_WITHIN(90,4102465789u,s.at(4102484400u,10,-180,-720));
}

static void positionAndNoEvent() {
  sun::LocalSunset s;
  TEST_ASSERT_EQUAL_UINT32(0,s.at(1797850800,78.223,15.646,60));
  TEST_ASSERT_EQUAL_UINT32(0,s.at(1782036000,78.223,15.646,120));
  const auto a=s.at(1782036000,50,5,120);
  const auto b=s.at(1782036000,51,5,120);
  TEST_ASSERT_TRUE(a && b && a!=b);
  TEST_ASSERT_EQUAL_UINT32(b,s.at(1782036010,51.00002,4.999973,120));
  TEST_ASSERT_EQUAL_UINT32(0,s.at(1782036010,NAN,4.99,120));
  TEST_ASSERT_EQUAL_UINT32(0,s.at(1782036010,51,5,841));
  TEST_ASSERT_EQUAL_UINT32(0,s.at(0,51,5,120));
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(julyTwoSunsets);
  RUN_TEST(midnightAndZoneChange);
  RUN_TEST(dateLineAndFractionalZone);
  RUN_TEST(positionAndNoEvent);
  return UNITY_END();
}
