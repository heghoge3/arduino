#include <unity.h>
#include <cmath>
#include <cstring>
#include "battery_forecast.h"
#include "charge_counter.h"

namespace {
void hiking_day_and_short_wake_intervals() {
  battery::ChargeCounter meter{};
  battery::DischargeAverage avg;
  float used=0;
  double expected=0;
  for(unsigned day=0;day<7;++day) {
    for(unsigned t=0;t<28800;++t) {
      const float ma=45+(t%30<3?36:0)+(t%30<2?32:0);
      meter.add(used,avg.observe(ma,1000,true,t%30<2,3.90f,70));
      expected+=ma/3600.0;
    }
    for(unsigned i=0;i<960;++i) {
      battery::ChargeCounter wake{};
      std::memcpy(&wake,&meter,sizeof(wake));
      wake.add(used,avg.observeDeep(3,59750));
      wake.add(used,avg.observe(55,250,false,false,3.90f,70));
      expected+=(3*59750+55*250)/3600000.0;
      meter=wake;
    }
    TEST_ASSERT_FLOAT_WITHIN(.001f,float(expected),used);
  }
}

void tiny_intervals_survive_a_high_previous_total() {
  battery::ChargeCounter meter{};
  battery::DischargeAverage avg;
  float used=4600;
  for(unsigned i=0;i<86400;++i) {
    const auto previous=used;
    meter.add(used,avg.observe(2,1000,false,false,3.90f,70));
    TEST_ASSERT_TRUE(used>=previous);
  }
  TEST_ASSERT_FLOAT_WITHIN(.001f,4648,used);
}

void no_credit_for_missing_intervals_or_previous_hikes() {
  battery::ChargeCounter meter{};
  float used=8192;
  for(float carry : {-0.0004f,0.0001f}) {
    meter.carry=carry;
    for(float missing : {0.f,-1.f,NAN,INFINITY}) meter.add(used,missing);
    TEST_ASSERT_EQUAL_FLOAT(8192,used);
    TEST_ASSERT_EQUAL_FLOAT(carry,meter.carry);
  }
  meter.carry=-.0004f;
  meter.add(used,.00001f);
  TEST_ASSERT_EQUAL_FLOAT(8192,used);
  used=0; // new hike
  meter.add(used,.00001f);
  TEST_ASSERT_EQUAL_FLOAT(.00001f,used);
  for(float stale : {NAN,1.f,INFINITY}) {
    meter.carry=stale;
    used=46;
    meter.add(used,.25f);
    TEST_ASSERT_EQUAL_FLOAT(46.25f,used);
  }
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(hiking_day_and_short_wake_intervals);
  RUN_TEST(tiny_intervals_survive_a_high_previous_total);
  RUN_TEST(no_credit_for_missing_intervals_or_previous_hikes);
  return UNITY_END();
}
