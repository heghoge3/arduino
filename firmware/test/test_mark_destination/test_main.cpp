#include <unity.h>
#include "hike_menu.h"
#include "screen_return.h"

using hike::Menu;
using hike::Page;
using screeninput::Button;
void setUp() {}
void tearDown() {}

void search_skips_unlocated_marks_and_accepts_prime_meridian() {
  unsigned reads = 0;
  auto result = marks::recentDestination(99, [&](uint32_t i, proto::Mark& m) {
    ++reads;
    m.id = i + 1;
    if (i == 96) m.lat7 = 500000000;
    return true;
  });
  TEST_ASSERT_EQUAL(3, reads);
  TEST_ASSERT_EQUAL(97, result.id);
  TEST_ASSERT_EQUAL_INT32(500000000, result.position.lat7);
  TEST_ASSERT_EQUAL_INT32(0, result.position.lon7);
}

void no_unbounded_sd_walk_or_use_of_invalid_history() {
  unsigned reads = 0;
  auto result = marks::recentDestination(UINT16_MAX, [&](uint32_t i, proto::Mark& m) {
    ++reads;
    m.id = i + 1;
    return true;
  });
  TEST_ASSERT_EQUAL(marks::SEARCH_LIMIT, reads);
  TEST_ASSERT_EQUAL(0, result.id);
  for (int bad = 0; bad <= 4; ++bad) {
    result = marks::recentDestination(3, [&](uint32_t i, proto::Mark& m) {
      m.id = i + 1;
      m.lon7 = -100000;
      if (i == 2) {
        if (bad == 0) return false;
        if (bad == 1) m.id = 0;
        if (bad == 2) m.lon7 = 1800000001;
        if (bad == 3) m.type = 7;
        if (bad == 4) m.lon7 = 0;
      } else if (bad == 4) m.id = 3;
      return true;
    });
    TEST_ASSERT_EQUAL(0, result.id);
  }
}

void optional_read_only_mark_does_not_replace_the_target_or_return_page() {
  Menu menu;
  menu.page = Page::Track;
  menu.hasTarget = true;
  auto down = [&]() { TEST_ASSERT_EQUAL(Button::NONE, menu.input(Button::B_SHORT,hike::ACTIVE)); };
  down();
  TEST_ASSERT_EQUAL(Page::Target, menu.page);
  down();
  TEST_ASSERT_EQUAL(Page::Return, menu.page);
  TEST_ASSERT_EQUAL(Page::Path, menu.next());
  menu.waypoint.id = 42;
  menu.waypoint.position = {1000, 0};
  down();
  TEST_ASSERT_EQUAL(Page::MarkRoute, menu.page);
  TEST_ASSERT_TRUE(menu.navigationPage());
  TEST_ASSERT_TRUE(menu.hasTarget);
  TEST_ASSERT_FALSE(hike::ScreenReturn::safe(menu.page));
  auto copy = menu;
  copy.menu(hike::ACTIVE);
  TEST_ASSERT_EQUAL(Page::Path, copy.item(copy.selected,hike::ACTIVE));
  down();
  TEST_ASSERT_EQUAL(Page::Path, menu.page);
  menu.home();
  TEST_ASSERT_EQUAL(0, menu.waypoint.id);
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(search_skips_unlocated_marks_and_accepts_prime_meridian);
  RUN_TEST(no_unbounded_sd_walk_or_use_of_invalid_history);
  RUN_TEST(optional_read_only_mark_does_not_replace_the_target_or_return_page);
  return UNITY_END();
}
