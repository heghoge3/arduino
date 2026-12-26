#include <unity.h>
#include <initializer_list>
#include "compass_page.h"
#include "hike_menu.h"

void setUp() {}
void tearDown() {}

namespace {
using screeninput::Button;
using compasspage::Action;
using compasspage::State;
using compasspage::View;

void compass_selectable_without_hike_changes() {
  for (const auto phase : {hike::IDLE,hike::ACTIVE,hike::ENDED,hike::RECOVERY,hike::ERROR}) {
    for (bool power : {false,true}) {
      hike::Menu menu;
      menu.powerAvailable = power;
      TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::B_SHORT,phase));
      TEST_ASSERT_EQUAL(hike::Page::Compass,menu.page);
      menu.menu(phase);
      TEST_ASSERT_EQUAL(hike::Page::Compass,menu.item(menu.selected,phase));
      TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::A_SHORT,phase));
      TEST_ASSERT_EQUAL(hike::Page::Compass,menu.page);
      menu.home();
      menu.input(Button::A_SHORT,phase);
      unsigned compass=0, data=0, pair=0, shutdown=0;
      for (unsigned i=0; i<menu.count(phase); ++i) {
        const auto a=menu.item(menu.selected,phase);
        if (a==hike::Page::Compass) ++compass;
        if (a==hike::Page::Home) ++data;
        if (a==hike::Page::Phone) ++pair;
        if (a==hike::Page::Power) ++shutdown;
        TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::B_SHORT,phase));
        TEST_ASSERT_FALSE(menu.confirming());
      }
      TEST_ASSERT_EQUAL(1,compass);
      TEST_ASSERT_EQUAL(1,data);
      TEST_ASSERT_EQUAL(1,pair);
      TEST_ASSERT_EQUAL(power && phase!=hike::ERROR,shutdown);
      TEST_ASSERT_EQUAL(0,menu.selected);
    }
  }
}

void only_ready_frame_offers_save() {
  View view;
  view.state=State::Collecting;
  for (auto check : {qmc::Check::More, qmc::Check::Rotate, qmc::Check::Stale,
                     qmc::Check::Level, qmc::Check::Field, qmc::Check::Timeout, qmc::Check::Ready}) {
    view.check=check;
    TEST_ASSERT_TRUE(view.action(Button::A_SHORT)==(check==qmc::Check::Ready ? Action::Save : Action::None));
    TEST_ASSERT_TRUE(view.action(Button::A_LONG)==Action::None);
    TEST_ASSERT_TRUE(view.action(Button::B_SHORT)==Action::Cancel);
    TEST_ASSERT_TRUE(view.action(Button::B_LONG)==Action::Menu);
  }
}

void preview_pause_and_failure_actions() {
  View view;
  for (auto state : {State::Uncalibrated,State::Bearing,State::Level,State::Field}) {
    view.state=state;
    TEST_ASSERT_TRUE(view.action(Button::A_SHORT)==Action::Start);
    TEST_ASSERT_TRUE(view.action(Button::B_SHORT)==Action::Menu);
    TEST_ASSERT_TRUE(view.action(Button::B_LONG)==Action::Menu);
    TEST_ASSERT_TRUE(view.action(Button::A_LONG)==Action::None);
  }
  for (auto state : {State::Paused,State::UsbBusy,State::Waiting}) {
    view.state=state;
    TEST_ASSERT_TRUE(view.action(Button::A_SHORT)==Action::None);
    TEST_ASSERT_TRUE(view.action(Button::B_SHORT)==Action::Menu);
  }
  for (auto state : {State::Timeout,State::Failed,State::Missing,State::Stopped,State::NoAccel}) {
    view.state=state;
    TEST_ASSERT_TRUE(view.action(Button::A_SHORT)==Action::Retry);
    TEST_ASSERT_TRUE(view.action(Button::B_SHORT)==Action::Menu);
  }
}

void compass_dial_north_and_wrap() {
  TEST_ASSERT_EQUAL(0,compasspage::roundedBearing(359.8f));
  TEST_ASSERT_EQUAL(359,compasspage::roundedBearing(359.4f));
  TEST_ASSERT_EQUAL_STRING("Север",compasspage::direction(338));
  TEST_ASSERT_EQUAL_STRING("Север",compasspage::direction(22));
  TEST_ASSERT_EQUAL_STRING("Северо-восток",compasspage::direction(23));
  TEST_ASSERT_EQUAL_STRING("Запад",compasspage::direction(270));
  TEST_ASSERT_EQUAL(-17,compasspage::north(0,17).y);
  TEST_ASSERT_EQUAL(-17,compasspage::north(90,17).x);
  TEST_ASSERT_EQUAL(17,compasspage::north(180,17).y);
  TEST_ASSERT_EQUAL(17,compasspage::north(270,17).x);
  for (unsigned i=0;i<360;++i) {
    const auto p=compasspage::north(i,17);
    TEST_ASSERT_FLOAT_WITHIN(0.71f,17.0f,sqrtf(p.x*p.x+p.y*p.y));
  }
}

void sessions_have_independent_deadlines() {
  qmc::Session s;
  const uint32_t start=UINT32_MAX-5000;
  s.begin(qmc::Mode::Display,start);
  TEST_ASSERT_FALSE(s.calibrating());
  TEST_ASSERT_FALSE(s.expired(start+20000));
  TEST_ASSERT_TRUE(s.expired(start+60000));
  s.begin(qmc::Mode::Preview,start);
  TEST_ASSERT_TRUE(s.expired(start+20000));
  s.begin(qmc::Mode::Calibration,start);
  TEST_ASSERT_FALSE(s.expired(start+179999));
  TEST_ASSERT_TRUE(s.expired(start+180000));
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(compass_selectable_without_hike_changes);
  RUN_TEST(only_ready_frame_offers_save);
  RUN_TEST(preview_pause_and_failure_actions);
  RUN_TEST(compass_dial_north_and_wrap);
  RUN_TEST(sessions_have_independent_deadlines);
  return UNITY_END();
}
