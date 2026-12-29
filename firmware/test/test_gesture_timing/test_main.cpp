#include <unity.h>
#include <initializer_list>
#include <cstdio>
#include "screen_input.h"

using screeninput::Button;
using screeninput::Controls;

void setUp() {}
void tearDown() {}

static Button releaseAfter(unsigned firstPoll,unsigned releaseAt,bool upper,uint32_t base=0) {
  Controls c(15000,30,1500);
  c.begin(base,true); c.show(base);
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,base+100));
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,base+firstPoll));
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,base+releaseAt));
  const Button result=c.poll(false,false,base+releaseAt+30);
  TEST_ASSERT_FALSE(c.held());
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,base+releaseAt+60));
  return result;
}

void late_release_cannot_become_short_or_confirm() {
  for (bool upper : {false,true}) {
    TEST_ASSERT_EQUAL(upper?Button::A_SHORT:Button::B_SHORT,releaseAfter(130,1629,upper));
    TEST_ASSERT_EQUAL(Button::NONE,releaseAfter(130,1630,upper));
    TEST_ASSERT_EQUAL(Button::NONE,releaseAfter(130,1700,upper,UINT32_MAX-900));
    // Processing the down debounce was delayed by a display transfer.
    TEST_ASSERT_EQUAL(Button::NONE,releaseAfter(230,1660,upper));
    TEST_ASSERT_EQUAL(Button::NONE,releaseAfter(630,1880,upper,UINT32_MAX-90));
  }
}

void contact_bounce_at_threshold_cannot_trigger_long_action() {
  for (bool upper : {false,true}) {
    Controls c(15000,30,1500);
    c.begin(0,true); c.show(0);
    c.poll(upper,!upper,100); c.poll(upper,!upper,130);
    c.poll(false,false,1620);
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,1630));
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,1640));
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,1670));
    c.poll(upper,!upper,1800); c.poll(upper,!upper,1830);
    c.poll(false,false,1900);
    TEST_ASSERT_EQUAL(upper?Button::A_SHORT:Button::B_SHORT,c.poll(false,false,1930));
  }
}

void uninterrupted_or_recovered_hold_fires_once() {
  for (bool upper : {false,true}) for (bool bounce : {false,true}) {
    Controls c(15000,30,1500);
    c.begin(0,true); c.show(0);
    c.poll(upper,!upper,100); c.poll(upper,!upper,130);
    if (bounce) {
      c.poll(false,false,1620);
      TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,1630));
      TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,1659));
    }
    TEST_ASSERT_EQUAL(upper?Button::A_LONG:Button::B_LONG,c.poll(upper,!upper,bounce?1660:1630));
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,5000));
    c.poll(false,false,5500);
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,5530));
  }
}

void two_taps_separated_by_a_slow_poll_never_merge() {
  unsigned bad=0,total=0;
  for (bool upper : {false,true}) for (unsigned gap : {30u,31u,50u,100u,250u,1000u}) {
    for (unsigned first : {60u,200u,500u,1050u,1250u,1400u,1499u}) {
      for (uint32_t base : {0u,UINT32_MAX-400u}) {
        Controls c(15000,30,1500);
        c.begin(base,true); c.show(base);
        c.poll(upper,!upper,base+100); c.poll(upper,!upper,base+130);
        const uint32_t up=base+130+first;
        TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,up));
        // Release was observed once. An LCD/SD transaction delayed the
        // next poll until the second contact was already down.
        const uint32_t next=up+gap;
        const auto second=c.poll(upper,!upper,next);
        const auto down=c.poll(upper,!upper,next+30);
        const auto almost=c.poll(upper,!upper,next+1529);
        const auto confirmed=c.poll(upper,!upper,next+1530);
        const auto expected=upper?Button::A_LONG:Button::B_LONG;
        ++total;
        if (second!=Button::NONE || down!=Button::NONE || almost!=Button::NONE || confirmed!=expected) ++bad;
        TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,next+1600));
        TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,next+1630));
        TEST_ASSERT_FALSE(c.held());
      }
    }
  }
  std::printf("two separate contacts: %u unexpected timings in %u cases\n",bad,total);
  TEST_ASSERT_EQUAL_UINT32(0,bad);
}

void resumed_tap_is_not_a_hold_or_a_second_command() {
  for (bool upper : {false,true}) {
    Controls c(15000,30,1500);
    c.begin(0,true); c.show(0);
    c.poll(upper,!upper,100); c.poll(upper,!upper,130);
    c.poll(false,false,1600);
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,1700));
    TEST_ASSERT_EQUAL_UINT32(0,c.lowerHeldMs(1700));
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,1730));
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,1800));
    TEST_ASSERT_EQUAL(upper?Button::A_SHORT:Button::B_SHORT,c.poll(false,false,1830));
    // Once a long action has fired, keep ignoring that key until a
    // debounced release, including a delayed second sample.
    c.poll(upper,!upper,2000); c.poll(upper,!upper,2030);
    TEST_ASSERT_EQUAL(upper?Button::A_LONG:Button::B_LONG,c.poll(upper,!upper,3530));
    c.poll(false,false,3600); c.poll(upper,!upper,3700);
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,!upper,5400));
    c.poll(false,false,5500);
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,5530));
  }
}

int main(int,char**) {
  UNITY_BEGIN();
  RUN_TEST(two_taps_separated_by_a_slow_poll_never_merge);
  RUN_TEST(resumed_tap_is_not_a_hold_or_a_second_command);
  RUN_TEST(late_release_cannot_become_short_or_confirm);
  RUN_TEST(contact_bounce_at_threshold_cannot_trigger_long_action);
  RUN_TEST(uninterrupted_or_recovered_hold_fires_once);
  return UNITY_END();
}
