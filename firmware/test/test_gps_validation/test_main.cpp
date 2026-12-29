#include <unity.h>
#include "nmea.h"
#include "spoof.h"
#include <cstdio>

void setUp() {}
void tearDown() {}

namespace {
const char* rmc = "GNRMC,120000.000,A,5900.0000,N,02900.0000,E,0,0,111126,,,A";
const char* gga = "GNGGA,120000.000,5900.0000,N,02900.0000,E,1,08,0.8,70,M,0,M,,";

void receive(nmea::Parser& parser, const char* body, uint32_t ms) {
  char line[128];
  TEST_ASSERT_NOT_EQUAL(0, nmea::buildCommand(body,line,sizeof(line)));
  bool complete=false;
  for (auto c=line; *c; ++c) complete |= parser.feed(*c,ms);
  TEST_ASSERT_TRUE(complete);
}

bool usable(const nmea::Parser& parser, uint32_t ms) {
  const auto& f=parser.fix();
  return f.valid && parser.qualityFresh(ms) && f.satsUsed>=4 && f.hdop>0 && f.hdop<=5;
}

void repeated_rmc_is_not_a_new_measurement() {
  nmea::Parser p;
  nmea::FixWindow w;
  receive(p,rmc,0);
  receive(p,gga,0);
  TEST_ASSERT_TRUE(w.take(p,10));
  for (unsigned ms=1000; ms<20000; ms+=1000) {
    receive(p,rmc,ms);
    receive(p,gga,ms);
    TEST_ASSERT_EQUAL_UINT32(1,p.validFixes());
    TEST_ASSERT_EQUAL(ms<3000,w.fresh(p,ms));
    if (ms>=3000) TEST_ASSERT_FALSE(usable(p,ms));
  }
  TEST_ASSERT_FALSE(w.take(p,20000)); // duplicate in a delayed UART batch
  receive(p,"GNRMC,120020,A,5900.0000,N,02900.0000,E,0,0,111126,,,A",20000);
  receive(p,"GNGGA,120020,5900.0000,N,02900.0000,E,1,08,0.8,70,M,0,M,,",20000);
  TEST_ASSERT_EQUAL_UINT32(2,p.validFixes());
  TEST_ASSERT_TRUE(w.take(p,20010));
  TEST_ASSERT_TRUE(usable(p,20010));
}

void subsecond_fixes_and_midnight_remain_distinct() {
  nmea::Parser p;
  receive(p,"GNRMC,235959.100,A,5900,N,02900,E,0,0,111126,,,A",UINT32_MAX-900);
  receive(p,"GNRMC,235959.700,A,5900,N,02900,E,0,0,111126,,,A",UINT32_MAX-300);
  receive(p,"GNRMC,000000,A,5900,N,02900,E,0,0,121126,,,A",0);
  receive(p,"GNGGA,235959.700,5900,N,02900,E,1,09,0.8,-7.3,M,0,M,,",5);
  TEST_ASSERT_EQUAL_UINT32(3,p.validFixes());
  TEST_ASSERT_TRUE(usable(p,10));
  TEST_ASSERT_TRUE(p.fix().altValid);
  TEST_ASSERT_FLOAT_WITHIN(.01,-7.3,p.fix().altM);
  p.reset();
  receive(p,"GNRMC,000000,A,5900,N,02900,E,0,0,121126,,,A",100);
  TEST_ASSERT_EQUAL_UINT32(1,p.validFixes());
}

void malformed_or_non_satellite_gga_never_authorizes_a_position() {
  const char* fields[]={"6,08,1.1","7,08,1.1","8,08,1.1","257,08,1.1","1x,08,1.1",
                        "1,-1,1.1","1,260,1.1","1,08x,1.1","1,08,1.1x","1,08,1e0"};
  for (auto field:fields) {
    nmea::Parser p;
    receive(p,rmc,100);
    receive(p,gga,100);
    TEST_ASSERT_TRUE(usable(p,100));
    char body[96];
    snprintf(body,sizeof(body),"GNGGA,120000,5900,N,02900,E,%s,70,M,0,M,,",field);
    receive(p,body,110);
    TEST_ASSERT_FALSE_MESSAGE(usable(p,110),field);
  }
}

void invalid_altitude_cannot_become_zero_or_another_unit() {
  const char* values[]={"bad,M","nan,M","inf,M","71.2x,M","237,F"};
  for (auto value:values) {
    nmea::Parser p;
    receive(p,rmc,100);
    char body[96];
    snprintf(body,sizeof(body),"GNGGA,120000,5900,N,02900,E,1,08,0.8,%s,0,M,,",value);
    receive(p,body,120);
    TEST_ASSERT_TRUE(usable(p,120)); // horizontal position remains independent
    TEST_ASSERT_FALSE_MESSAGE(p.fix().altValid,value);
  }
}

void malformed_time_is_not_a_valid_epoch() {
  const char* times[]={"120000junk","120000.","120000.1.2","120000.3x"};
  for (auto time:times) {
    nmea::Parser p;
    char body[96];
    snprintf(body,sizeof(body),"GNRMC,%s,A,5900,N,02900,E,0,0,111126,,,A",time);
    receive(p,body,100);
    receive(p,gga,120);
    TEST_ASSERT_FALSE_MESSAGE(p.fix().timeValid,time);
    TEST_ASSERT_FALSE_MESSAGE(usable(p,120),time);
    receive(p,rmc,130);
    snprintf(body,sizeof(body),"GNGGA,%s,5900,N,02900,E,1,08,0.8,70,M,0,M,,",time);
    receive(p,body,140);
    TEST_ASSERT_FALSE_MESSAGE(usable(p,140),time);
  }
}

void non_satellite_rmc_modes_cannot_use_an_old_gga() {
  const char* modes[]={"E","M","S","N"};
  for (auto mode:modes) {
    nmea::Parser p;
    receive(p,gga,100);
    char body[96];
    snprintf(body,sizeof(body),"GNRMC,120000,A,5900,N,02900,E,0,0,111126,,,%s",mode);
    receive(p,body,120);
    TEST_ASSERT_FALSE_MESSAGE(usable(p,120),mode);
  }
}

void delayed_sentence_does_not_replace_a_newer_measurement() {
  nmea::Parser p;
  receive(p,rmc,1000);
  receive(p,gga,1000);
  const uint32_t utc=p.fix().utc;
  receive(p,"GNRMC,115959,A,5901,N,02900,E,0,0,111126,,,A",1100);
  TEST_ASSERT_EQUAL_UINT32(1,p.validFixes());
  TEST_ASSERT_EQUAL_UINT32(utc,p.fix().utc);
  TEST_ASSERT_DOUBLE_WITHIN(.000001,59,p.fix().lat);
  TEST_ASSERT_TRUE(usable(p,1101));
  receive(p,"GNRMC,120000,V,,,,,,,111126,,,N",1200);
  receive(p,rmc,1300);
  TEST_ASSERT_FALSE(usable(p,1300)); // invalidated measurement cannot be revived
  receive(p,"GNRMC,120001,A,5900,N,02900,E,0,0,111126,,,A",2000);
  TEST_ASSERT_TRUE(usable(p,2000));
}

void repeated_rmc_cannot_confirm_a_quarantined_jump() {
  nmea::Parser p;
  nmea::FixWindow w;
  spoof::Detector detector;
  spoof::Input in{};
  in.lat=59; in.lon=29;
  TEST_ASSERT_FALSE(detector.check(in).spoof);
  detector.setPhone(60,30,20,1);
  detector.setPhoneEvidence(0,1);
  unsigned checked=0;
  for (unsigned s=1; s<=31; ++s) {
    // A frozen receiver repeats its 12:00:01 measurement for twenty seconds.
    unsigned second=s<=20?1:s;
    char body[96];
    const uint32_t count=p.validFixes();
    snprintf(body,sizeof(body),"GNRMC,1200%02u,A,6000,N,03000,E,0,0,111126,,,A",second);
    receive(p,body,s*1000);
    snprintf(body,sizeof(body),"GNGGA,1200%02u,6000,N,03000,E,1,08,0.8,70,M,0,M,,",second);
    receive(p,body,s*1000);
    if (p.validFixes()==count) continue;
    TEST_ASSERT_TRUE(w.take(p,s*1000));
    TEST_ASSERT_TRUE(usable(p,s*1000));
    in.now=s; in.lat=p.fix().lat; in.lon=p.fix().lon;
    auto r=detector.check(in);
    ++checked;
    TEST_ASSERT_EQUAL(s<31,r.uncertain);
    TEST_ASSERT_EQUAL(s==31,r.segmentStart);
  }
  TEST_ASSERT_EQUAL_UINT32(12,checked);
}

void decimal_fields_do_not_wrap_or_use_partial_numbers() {
  nmea::Parser p;
  receive(p,"GNRMC,120000,A,5900,N,02900,E,20x,1e2,111126,,,A",0);
  TEST_ASSERT_TRUE(p.fix().valid);
  TEST_ASSERT_FLOAT_WITHIN(.001,0,p.fix().speedKmh);
  TEST_ASSERT_FLOAT_WITHIN(.001,0,p.fix().courseDeg);
  receive(p,"GPGSA,A,259,03,06,09,12,15,18,,,,,,,1.6,0.8,1.3,1",1);
  TEST_ASSERT_FALSE(p.verticalQualityFresh(1));
  receive(p,"GPGSA,A,3,03,06,09,12,15,18,,,,,,,1.6,0.8,1.3x,1",2);
  TEST_ASSERT_TRUE(p.fix().haveVdop);
  TEST_ASSERT_TRUE(p.fix().vdop>4);
}

void utc_handles_the_signed_32_bit_boundary() {
  TEST_ASSERT_EQUAL_UINT32(2147483648u,nmea::toUnix(2038,1,19,3,14,8));
  TEST_ASSERT_EQUAL_UINT32(4102444799u,nmea::toUnix(2099,12,31,23,59,59));
}

void coordinate_boundaries_are_exact() {
  nmea::Parser p;
  receive(p,"GNRMC,120000,A,9000,S,18000,W,0,0,111126,,,A",1);
  TEST_ASSERT_TRUE(p.fix().valid);
  TEST_ASSERT_DOUBLE_WITHIN(.000001,-90,p.fix().lat);
  TEST_ASSERT_DOUBLE_WITHIN(.000001,-180,p.fix().lon);
  receive(p,"GNRMC,120001,A,9000.00000000000001,N,02900,E,0,0,111126,,,A",2);
  TEST_ASSERT_FALSE(p.fix().valid);
  receive(p,"GNRMC,120002,A,5900,N,18000.00000000000001,E,0,0,111126,,,A",3);
  TEST_ASSERT_FALSE(p.fix().valid);
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(repeated_rmc_is_not_a_new_measurement);
  RUN_TEST(subsecond_fixes_and_midnight_remain_distinct);
  RUN_TEST(malformed_or_non_satellite_gga_never_authorizes_a_position);
  RUN_TEST(invalid_altitude_cannot_become_zero_or_another_unit);
  RUN_TEST(malformed_time_is_not_a_valid_epoch);
  RUN_TEST(non_satellite_rmc_modes_cannot_use_an_old_gga);
  RUN_TEST(delayed_sentence_does_not_replace_a_newer_measurement);
  RUN_TEST(repeated_rmc_cannot_confirm_a_quarantined_jump);
  RUN_TEST(decimal_fields_do_not_wrap_or_use_partial_numbers);
  RUN_TEST(utc_handles_the_signed_32_bit_boundary);
  RUN_TEST(coordinate_boundaries_are_exact);
  return UNITY_END();
}
