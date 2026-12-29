#include <unity.h>
#include <initializer_list>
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

int main(int,char**) {
  UNITY_BEGIN();
  RUN_TEST(late_release_cannot_become_short_or_confirm);
  RUN_TEST(contact_bounce_at_threshold_cannot_trigger_long_action);
  RUN_TEST(uninterrupted_or_recovered_hold_fires_once);
  return UNITY_END();
}
