#include <unity.h>
#include <initializer_list>
#include "screen_input.h"

using screeninput::Button;
using screeninput::Controls;

void setUp() {}
void tearDown() {}

void either_button_wakes_without_action() {
  for (bool a : {false, true}) {
    Controls c(15000, 30, 1500);
    c.begin(0, true);
    c.poll(a, !a, 100);
    TEST_ASSERT_FALSE(c.pressed());
    TEST_ASSERT_EQUAL(Button::NONE, c.poll(a, !a, 130));
    TEST_ASSERT_TRUE(c.active());
    TEST_ASSERT_FALSE(c.pressed()); // no BLE reconnect on the wake-only press
    TEST_ASSERT_EQUAL(Button::NONE, c.poll(a, !a, 5000)); // long wake is not a command
    TEST_ASSERT_FALSE(c.pressed());
    c.poll(false, false, 5010);
    TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 5040));
    c.poll(a, !a, 5100); c.poll(a, !a, 5130);
    TEST_ASSERT_TRUE(c.pressed());
    c.poll(false, false, 5200);
    TEST_ASSERT_EQUAL(a ? Button::A_SHORT : Button::B_SHORT, c.poll(false, false, 5230));
  }
}

void inactivity_and_rollover() {
  Controls c(15000, 30, 1500);
  const uint32_t start = UINT32_MAX - 500;
  c.begin(start, true); c.show(start);
  c.poll(false, false, start + 14999);
  TEST_ASSERT_TRUE(c.active());
  c.poll(false, false, start + 15000);
  TEST_ASSERT_FALSE(c.active());
  c.poll(true, false, start + 16000); c.poll(true, false, start + 16030);
  c.poll(false, false, start + 16100); c.poll(false, false, start + 16130);
  c.poll(false, false, start + 31129);
  TEST_ASSERT_TRUE(c.active());
  c.poll(false, false, start + 31130);
  TEST_ASSERT_FALSE(c.active());
}

void deep_sleep_wake_and_both_buttons_are_consumed() {
  Controls c(15000, 30, 1500);
  c.begin(4000, true, Button::B_SHORT);
  TEST_ASSERT_TRUE(c.active());
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(true, true, 5000));
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(true, true, 9000));
  c.poll(false, true, 9010);
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, true, 12000));
  c.poll(false, false, 12010);
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 12040));
  TEST_ASSERT_FALSE(c.held());
  // The button may have been released before setup finished.
  c.begin(4000, true, Button::A_SHORT);
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 4030));
  TEST_ASSERT_TRUE(c.active());
  TEST_ASSERT_FALSE(c.held());
}

void bounce_and_long_press_on_visible_screen() {
  Controls c(15000, 30, 1500);
  c.begin(0, true); c.show(0);
  c.poll(true, false, 100); c.poll(false, false, 110);
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 140));
  c.poll(false, true, 200); c.poll(false, true, 230);
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, true, 1729));
  TEST_ASSERT_EQUAL(Button::B_LONG, c.poll(false, true, 1730));
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, true, 3000));
  c.poll(false, false, 3010);
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 3040));
  c.poll(false, false, 18039); TEST_ASSERT_TRUE(c.active());
  c.poll(false, false, 18040); TEST_ASSERT_FALSE(c.active());
}

void headless_controls_keep_actions() {
  Controls c(15000, 30, 1500);
  c.begin(0, false);
  c.poll(true, false, 100); c.poll(true, false, 130);
  c.poll(false, false, 200);
  TEST_ASSERT_EQUAL(Button::A_SHORT, c.poll(false, false, 230));
  TEST_ASSERT_FALSE(c.active());
  c.begin(4000, false, Button::B_SHORT);
  c.poll(false, false, 4000);
  TEST_ASSERT_EQUAL(Button::B_SHORT, c.poll(false, false, 4030));
}

void ota_does_not_freeze_timeout_or_queue_button_actions() {
  Controls c(15000, 30, 1500);
  c.begin(0, true); c.show(0);
  c.poll(false, false, 15000, true);
  TEST_ASSERT_FALSE(c.active());
  c.poll(true, false, 15100, true);
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(true, false, 15130, true));
  TEST_ASSERT_FALSE(c.pressed());
  TEST_ASSERT_TRUE(c.active());
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(true, false, 18000, true));
  // OTA ends with A still held. Its release must not start/end a hike.
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(true, false, 18010));
  c.poll(false, false, 18100);
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 18130));
  TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 18160));
  c.poll(false, false, 33160);
  TEST_ASSERT_FALSE(c.active());
}

void blocked_short_gesture_is_consumed_even_without_display() {
  for (bool display : {false, true}) {
    Controls c(15000, 30, 1500);
    c.begin(0, display); c.show(0);
    c.poll(false, true, 100, true);
    TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, true, 130, true));
    c.poll(false, false, 200); // OTA ends before release is debounced.
    TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 230));
    TEST_ASSERT_EQUAL(Button::NONE, c.poll(false, false, 260));
    c.poll(false, true, 300); c.poll(false, true, 330);
    c.poll(false, false, 400);
    TEST_ASSERT_EQUAL(Button::B_SHORT, c.poll(false, false, 430));
  }
}

void key_test_reports_both_debounced_inputs_without_menu_actions() {
  Controls c(15000,30,1500);
  c.begin(0,true);
  uint32_t t=0;
  for (uint8_t mask : {1,0,2,3,0}) {
    TEST_ASSERT_EQUAL(Button::NONE, c.poll(mask&1,mask&2,t,true));
    TEST_ASSERT_EQUAL(Button::NONE, c.poll(mask&1,mask&2,t+40,true));
    TEST_ASSERT_EQUAL_UINT8(mask,c.downMask());
    TEST_ASSERT_FALSE(c.pressed());
    t+=100;
  }
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,600));
}

void press_during_first_frame_is_also_wake_only() {
  Controls c(15000,30,1500);
  for (bool upper : {true,false}) {
    c.begin(0,true);
    c.show(0);
    c.waitForRelease(); // physical key now down, not yet sampled by poll()
    for (unsigned t : {500,540,2200}) {
      TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,t));
      TEST_ASSERT_FALSE(c.pressed());
      TEST_ASSERT_EQUAL(0,c.lowerHeldMs(t));
    }
    c.poll(false,false,2300); c.poll(false,false,2330);
    c.poll(upper,!upper,2400); c.poll(upper,!upper,2430);
    TEST_ASSERT_TRUE(c.pressed());
    c.poll(false,false,2500);
    TEST_ASSERT_EQUAL(upper ? Button::A_SHORT : Button::B_SHORT,c.poll(false,false,2530));
  }
}

void overlapping_gestures_cannot_confirm() {
  Controls c(15000,30,1500);
  c.begin(0,true); c.show(0);
  c.poll(false,true,100); c.poll(false,true,130);
  TEST_ASSERT_EQUAL_UINT32(800,c.lowerHeldMs(930));
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(true,true,1000));
  TEST_ASSERT_EQUAL_UINT32(0,c.lowerHeldMs(1000));
  c.poll(true,true,1040);
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,true,1500));
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,true,1540));
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,true,2000));
  c.poll(false,false,2010); c.poll(false,false,2050);
  TEST_ASSERT_FALSE(c.held());
  // A release in the last debounce interval is still a short press.
  c.poll(false,true,3000); c.poll(false,true,3030);
  c.poll(false,false,4529);
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,4530));
  TEST_ASSERT_EQUAL(Button::B_SHORT,c.poll(false,false,4560));
}

int main(int, char**) {
  UNITY_BEGIN();
  RUN_TEST(press_during_first_frame_is_also_wake_only);
  RUN_TEST(overlapping_gestures_cannot_confirm);
  RUN_TEST(key_test_reports_both_debounced_inputs_without_menu_actions);
  RUN_TEST(either_button_wakes_without_action);
  RUN_TEST(inactivity_and_rollover);
  RUN_TEST(deep_sleep_wake_and_both_buttons_are_consumed);
  RUN_TEST(bounce_and_long_press_on_visible_screen);
  RUN_TEST(headless_controls_keep_actions);
  RUN_TEST(ota_does_not_freeze_timeout_or_queue_button_actions);
  RUN_TEST(blocked_short_gesture_is_consumed_even_without_display);
  return UNITY_END();
}
