#include <unity.h>
#include "nmea.h"
#include <cstdio>

void setUp() {}
void tearDown() {}

namespace {
void receive(nmea::Parser& p,const char* time,uint32_t ms) {
  char body[96],line[112];
  snprintf(body,sizeof(body),"GNRMC,%s,A,5000,N,02000,E,0,0,210926,,,A",time);
  TEST_ASSERT_TRUE(nmea::buildCommand(body,line,sizeof(line)));
  TEST_ASSERT_TRUE(p.parseLine(line,ms));
  snprintf(body,sizeof(body),"GNGGA,%s,5000,N,02000,E,1,09,0.8,20,M,0,M,,",time);
  TEST_ASSERT_TRUE(nmea::buildCommand(body,line,sizeof(line)));
  TEST_ASSERT_TRUE(p.parseLine(line,ms));
}

void a_frozen_receiver_cannot_warm_up_across_pulses() {
  nmea::Parser p;
  receive(p,"120000",1000);
  TEST_ASSERT_TRUE(p.qualityFresh(1000));
  for (uint32_t t=16000;t<=600000;t+=15000) {
    p.resetForPowerCycle();
    TEST_ASSERT_FALSE(p.fix().valid);
    TEST_ASSERT_EQUAL_UINT32(UINT32_MAX,p.messageAge(0,t));
    receive(p,"120000",t);
    TEST_ASSERT_EQUAL_UINT32(0,p.validFixes());
    TEST_ASSERT_FALSE(p.qualityFresh(t));
  }
  receive(p,"121000",601000);
  TEST_ASSERT_TRUE(p.qualityFresh(601000));
}

void delayed_replay_is_rejected_but_midnight_and_new_fractions_work() {
  nmea::Parser p;
  receive(p,"235959.500",UINT32_MAX-900);
  p.resetForPowerCycle();
  receive(p,"235958",10);
  TEST_ASSERT_FALSE(p.qualityFresh(10));
  receive(p,"235959.600",20);
  TEST_ASSERT_TRUE(p.qualityFresh(20));
  p.resetForPowerCycle();
  receive(p,"000000",1000);
  TEST_ASSERT_TRUE(p.qualityFresh(1000));
  p.reset();
  receive(p,"000000",2000);
  TEST_ASSERT_TRUE(p.qualityFresh(2000));
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(a_frozen_receiver_cannot_warm_up_across_pulses);
  RUN_TEST(delayed_replay_is_rejected_but_midnight_and_new_fractions_work);
  return UNITY_END();
}
