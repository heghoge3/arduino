#include <unity.h>
#include <initializer_list>
#include "screen_input.h"

using screeninput::Button;
using screeninput::Controls;

void setUp() {}
void tearDown() {}

static void held(unsigned mask,unsigned initial,bool blocked,uint32_t seconds) {
  Controls c(seconds*1000,30,1500);
  const uint32_t base=UINT32_MAX-4000;
  c.begin(base,true,initial==2?Button::B_SHORT:Button::NONE);
  if (initial==1) c.show(base);
  const bool upper=mask&1,lower=mask&2;
  for (uint32_t t : {100,130,1629,1630,1800}) {
    const auto event=c.poll(upper,lower,base+t,blocked);
    if (!blocked && initial==1 && t==1630 && mask!=3)
      TEST_ASSERT_EQUAL(upper?Button::A_LONG:Button::B_LONG,event);
    else TEST_ASSERT_EQUAL(Button::NONE,event);
  }
  TEST_ASSERT_TRUE(c.active());
  const uint32_t expires=base+1630+seconds*1000;
  c.poll(upper,lower,expires-1,blocked);
  TEST_ASSERT_TRUE(c.active());
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,lower,expires,blocked));
  TEST_ASSERT_FALSE(c.active());
  TEST_ASSERT_TRUE(c.held());
  TEST_ASSERT_EQUAL_UINT8(mask,c.downMask());
  TEST_ASSERT_FALSE(c.pressed());
  // Neither OTA ending nor a second key can wake the rail during this hold.
  for (uint32_t t : {2000,300000,3600000}) {
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(upper,lower,expires+t,true));
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(true,true,expires+t+10));
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(true,true,expires+t+40,true));
    TEST_ASSERT_FALSE(c.active());
    TEST_ASSERT_TRUE(c.held());
  }
  const uint32_t end=expires+3601000;
  for (uint32_t t : {0,30,60}) TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,end+t));
  TEST_ASSERT_FALSE(c.active());
  TEST_ASSERT_FALSE(c.held());
  for (uint32_t t : {100,130}) TEST_ASSERT_EQUAL(Button::NONE,c.poll(true,false,end+t));
  TEST_ASSERT_TRUE(c.active());
  TEST_ASSERT_FALSE(c.pressed());
  for (uint32_t t : {200,230}) TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,false,end+t));
  c.poll(false,true,end+300); c.poll(false,true,end+330);
  c.poll(false,false,end+400);
  TEST_ASSERT_EQUAL(Button::B_SHORT,c.poll(false,false,end+430));
}
void stuck_press_eventually_turns_off_the_screen() {
  for (unsigned seconds : {10,15,30,60})
    for (unsigned mask : {1,2,3})
      for (unsigned initial : {0,1,2})
        for (bool blocked : {false,true}) held(mask,initial,blocked,seconds);
}
void normal_hold_near_timeout_is_not_truncated() {
  Controls c(10000,30,1500);
  c.begin(0,true); c.show(0);
  c.poll(false,true,9990);
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,true,10000));
  TEST_ASSERT_TRUE(c.active());
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,true,10020));
  TEST_ASSERT_EQUAL(Button::B_LONG,c.poll(false,true,11520));
  c.poll(false,false,12000); c.poll(false,false,12030);
  c.poll(false,false,22029); TEST_ASSERT_TRUE(c.active());
  c.poll(false,false,22030); TEST_ASSERT_FALSE(c.active());
}
void explicit_display_activity_still_renews_timeout() {
  Controls c(10000,30,1500);
  c.begin(0,true); c.show(0);
  for (unsigned t=0;t<=170000;t+=20) {
    c.show(t);
    TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,true,t,true));
    TEST_ASSERT_TRUE(c.active());
  }
  TEST_ASSERT_EQUAL(Button::NONE,c.poll(false,true,180000,true));
  TEST_ASSERT_FALSE(c.active());
}
int main(int,char**) {
  UNITY_BEGIN();
  RUN_TEST(stuck_press_eventually_turns_off_the_screen);
  RUN_TEST(normal_hold_near_timeout_is_not_truncated);
  RUN_TEST(explicit_display_activity_still_renews_timeout);
  return UNITY_END();
}
