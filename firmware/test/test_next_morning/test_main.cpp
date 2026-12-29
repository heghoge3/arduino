#include <unity.h>
#include <initializer_list>
#include "next_morning.h"
#include "hike_menu.h"

void setUp() {}
void tearDown() {}

static void winterDawnAndMinuteBoundary() {
  sun::NextMorning calc;
  const auto today=calc.at(1798495200,59.94,30.31,180);
  TEST_ASSERT_FALSE(today.tomorrow);
  TEST_ASSERT_UINT32_WITHIN(30,1798527692u,today.rise);
  TEST_ASSERT_UINT32_WITHIN(30,1798524268u,today.light);
  const uint32_t end=today.rise/60*60+59;
  TEST_ASSERT_EQUAL_UINT32(today.rise,calc.at(end,59.94,30.31,180).rise);
  const auto tomorrow=calc.at(end+1,59.94,30.31,180);
  TEST_ASSERT_TRUE(tomorrow.tomorrow);
  TEST_ASSERT_UINT32_WITHIN(30,1798614078u,tomorrow.rise);
  TEST_ASSERT_EQUAL_UINT32(today.rise,calc.at(1798495200,59.94,30.31,180).rise);
}

static void dateLineAndNewTimezone() {
  sun::NextMorning calc;
  const auto island=calc.at(1798480000,1.87,-157.43,840);
  TEST_ASSERT_UINT32_WITHIN(60,1798561884u,island.rise);
  TEST_ASSERT_TRUE(island.light < island.rise && island.light > 0);
  const auto tokyo=calc.at(1798495200,35.68,139.76,540);
  TEST_ASSERT_TRUE(tokyo.tomorrow);
  TEST_ASSERT_UINT32_WITHIN(30,1798581008u,tokyo.rise);
  TEST_ASSERT_FALSE(calc.at(1798495200,35.68,139.76,120).tomorrow);
  TEST_ASSERT_FALSE(calc.at(1798556400,35.68,139.76,540).tomorrow);
}

static void neverInventDawnOrReuseStaleCoordinates() {
  sun::NextMorning calc;
  const auto summer=calc.at(1782043200,64.14,-21.94,0);
  TEST_ASSERT_UINT32_WITHIN(60,1782096934u,summer.rise);
  TEST_ASSERT_EQUAL_UINT32(0,summer.light);
  TEST_ASSERT_EQUAL_UINT32(0,calc.at(1782043200,78.223,15.646,60).rise);
  TEST_ASSERT_EQUAL_UINT32(0,calc.at(1797847200,78.223,15.646,60).rise);
  TEST_ASSERT_EQUAL_UINT32(0,calc.at(0,0,0,0).rise);
  TEST_ASSERT_EQUAL_UINT32(0,calc.at(1782043200,NAN,0,0).rise);
  TEST_ASSERT_EQUAL_UINT32(0,calc.at(1782043200,0,181,0).rise);
  TEST_ASSERT_EQUAL_UINT32(0,calc.at(1782043200,0,0,841).rise);
  TEST_ASSERT_EQUAL_UINT32(0,calc.at(UINT32_MAX,59.9,30.3,180).rise);
}

static void weatherKeysKeepTheExistingGroupAndReturnToItsMenuItem() {
  using hike::Page;
  using Key=screeninput::Button;
  for (auto phase : {hike::ACTIVE, hike::RECOVERY, hike::ENDED, hike::ERROR}) {
    hike::Menu menu;
    menu.recording=phase==hike::ACTIVE;
    menu.page=Page::Sunset;
    TEST_ASSERT_TRUE(menu.next()==Page::Sunrise);
    TEST_ASSERT_TRUE(menu.input(Key::B_SHORT,phase)==Key::NONE);
    TEST_ASSERT_TRUE(menu.page==Page::Sunrise);
    TEST_ASSERT_TRUE(menu.next()==Page::Weather);
    TEST_ASSERT_TRUE(menu.input(Key::A_SHORT,phase)==Key::NONE);
    TEST_ASSERT_TRUE(menu.page==Page::List && menu.item(menu.selected,phase)==Page::Weather);
    menu.page=Page::Sunrise;
    TEST_ASSERT_TRUE(menu.input(Key::B_SHORT,phase)==Key::NONE && menu.page==Page::Weather);
    menu.page=Page::Sunrise;
    TEST_ASSERT_TRUE(menu.input(Key::A_LONG,phase)==Key::NONE && menu.page==Page::Home);
  }
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(winterDawnAndMinuteBoundary);
  RUN_TEST(dateLineAndNewTimezone);
  RUN_TEST(neverInventDawnOrReuseStaleCoordinates);
  RUN_TEST(weatherKeysKeepTheExistingGroupAndReturnToItsMenuItem);
  return UNITY_END();
}
