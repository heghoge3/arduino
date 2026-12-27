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
  auto result = marks::recentDestinations(99, [&](uint32_t i, proto::Mark& m) {
    ++reads;
    m.id = i + 1;
    if (i <= 96) m.lat7 = 500000000;
    return true;
  });
  TEST_ASSERT_EQUAL(5, reads);
  TEST_ASSERT_EQUAL(97, result.current().id);
  TEST_ASSERT_EQUAL_INT32(500000000, result.current().position.lat7);
  TEST_ASSERT_EQUAL_INT32(0, result.current().position.lon7);
}

void no_unbounded_sd_walk_or_use_of_invalid_history() {
  unsigned reads = 0;
  auto result = marks::recentDestinations(UINT16_MAX, [&](uint32_t i, proto::Mark& m) {
    ++reads;
    m.id = i + 1;
    return true;
  });
  TEST_ASSERT_EQUAL(marks::SEARCH_LIMIT, reads);
  TEST_ASSERT_EQUAL(0, result.current().id);
  for (int bad = 0; bad <= 4; ++bad) {
    result = marks::recentDestinations(3, [&](uint32_t i, proto::Mark& m) {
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
    TEST_ASSERT_EQUAL(0, result.current().id);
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
  menu.recent.entries[0].id = 42;
  menu.recent.entries[0].position = {1000, 0};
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
  TEST_ASSERT_EQUAL(0, menu.recent.entries[0].id);
}

void recent_route_is_bounded_and_frozen_through_three_stops() {
  Menu menu;
  uint32_t top=65535;
  unsigned reads=0;
  menu.recent=marks::recentDestinations(top,[&](uint32_t i,proto::Mark& m) {
    ++reads;
    m.id=i+1;
    if (i%2==0) m.lon7=-123456789;
    return true;
  });
  TEST_ASSERT_EQUAL(5,reads);
  menu.page=Page::Return;
  top=1; // unrelated later changes cannot switch the destination
  for (unsigned i=0; i<3; ++i) {
    TEST_ASSERT_EQUAL(Page::MarkRoute,menu.next());
    TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::B_SHORT,hike::ACTIVE));
    TEST_ASSERT_EQUAL(Page::MarkRoute,menu.page);
    TEST_ASSERT_EQUAL(65535-i*2,menu.recent.current().id);
    TEST_ASSERT_EQUAL(i==2 ? 0 : 65533-i*2,menu.recent.nextId());
    TEST_ASSERT_EQUAL(5,reads);
  }
  TEST_ASSERT_EQUAL(Page::Path,menu.next());
  TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::B_SHORT,hike::ACTIVE));
  TEST_ASSERT_EQUAL(Page::Path,menu.page);
  menu.home();
  TEST_ASSERT_EQUAL(0,menu.recent.current().id);
  TEST_ASSERT_EQUAL(0,menu.recent.nextId());
}

void broken_record_stops_history_but_keeps_verified_newer_locations() {
  unsigned reads=0;
  auto batch=marks::recentDestinations(9,[&](uint32_t i,proto::Mark& m) {
    ++reads;
    m.id=i+1;
    m.lon7=1;
    return i!=6;
  });
  TEST_ASSERT_EQUAL(3,reads);
  TEST_ASSERT_EQUAL(9,batch.current().id);
  TEST_ASSERT_EQUAL(8,batch.nextId());
  TEST_ASSERT_TRUE(batch.advance());
  TEST_ASSERT_FALSE(batch.advance());
  TEST_ASSERT_EQUAL(8,batch.current().id);
  TEST_ASSERT_EQUAL(0,batch.nextId());
}

void preset_recognition_is_exact_and_never_scans_past_text_length() {
  using marks::Landmark;
  proto::Mark m{};
  m.type=6;
  auto check=[&](const char* label,Landmark expected) {
    m.textLen=strlen(label);
    memcpy(m.text,label,m.textLen);
    TEST_ASSERT_TRUE(marks::landmark(m)==expected);
  };
  check("Вода · Родник",Landmark::Water);
  check("Лагерь",Landmark::Camp);
  check("Развилка · Дорога",Landmark::Fork);
  check("Вид",Landmark::View);
  check("Риск",Landmark::Risk);
  check("Видно с горы",Landmark::Other);
  check("Вода · ",Landmark::Other);
  check("Далеко · Вода",Landmark::Other);
  m.type=0;
  check("Вода",Landmark::Other);
  m.type=6;
  m.textLen=255;
  TEST_ASSERT_TRUE(marks::landmark(m)==Landmark::Other);
}

void frozen_landmarks_keep_categories_when_sd_buffer_changes() {
  auto batch=marks::recentDestinations(2,[](uint32_t i,proto::Mark& m) {
    m.id=i+1;
    m.lat7=123;
    m.type=6;
    m.textLen=strlen(i ? "Вода" : "Лагерь");
    memcpy(m.text,i ? "Вода" : "Лагерь",m.textLen);
    return true;
  });
  TEST_ASSERT_TRUE(batch.current().kind==marks::Landmark::Water);
  TEST_ASSERT_TRUE(batch.advance());
  TEST_ASSERT_TRUE(batch.current().kind==marks::Landmark::Camp);
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(preset_recognition_is_exact_and_never_scans_past_text_length);
  RUN_TEST(frozen_landmarks_keep_categories_when_sd_buffer_changes);
  RUN_TEST(recent_route_is_bounded_and_frozen_through_three_stops);
  RUN_TEST(broken_record_stops_history_but_keeps_verified_newer_locations);
  RUN_TEST(search_skips_unlocated_marks_and_accepts_prime_meridian);
  RUN_TEST(no_unbounded_sd_walk_or_use_of_invalid_history);
  RUN_TEST(optional_read_only_mark_does_not_replace_the_target_or_return_page);
  return UNITY_END();
}
