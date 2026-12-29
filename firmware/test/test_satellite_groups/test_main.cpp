#include <unity.h>
#include "nmea.h"
#include <cstdio>
#include <initializer_list>

void setUp() {}
void tearDown() {}

namespace {
const char* used = "GPGSA,A,3,03,06,09,12,15,18,,,,,,,1.6,0.8,1.3,1";
const char* single = "GPGSV,1,1,01,03,40,100,41,0";
const char* first = "GPGSV,2,1,05,03,40,100,29,06,40,100,42,09,40,100,41,12,40,100,42,0";
const char* last = "GPGSV,2,2,05,15,40,100,38,0";

void parse(nmea::Parser& p, const char* text, uint32_t ms) {
  char line[115]{};
  TEST_ASSERT_NOT_EQUAL(0, nmea::buildCommand(text,line,sizeof(line)));
  TEST_ASSERT_TRUE(p.parseLine(line,ms));
}

void different_system_cannot_publish_half_a_group() {
  nmea::Parser p;
  parse(p,used,0);
  parse(p,single,100);
  parse(p,first,200);
  parse(p,"BDGSV,1,1,01,22,45,200,35,0",250);
  TEST_ASSERT_EQUAL(2,p.satCount());
  TEST_ASSERT_EQUAL(41,p.sat(0).snr);
  TEST_ASSERT_FALSE(p.snrFresh(0,250));
  parse(p,last,300);
  TEST_ASSERT_EQUAL(6,p.satCount());
  TEST_ASSERT_EQUAL(29,p.sat(0).snr);
  TEST_ASSERT_TRUE(p.snrFresh(0,300));
  parse(p,last,400);
  TEST_ASSERT_EQUAL(6,p.satCount());
  TEST_ASSERT_FALSE(p.snrFresh(0,400));
}

void corrupt_group_is_never_used_for_signal_quality() {
  for (const char* tail : {"2,2,05,15,40,100,-1,0", "2,2,05,15,40,100,297,0",
      "2,2,05,15,40,100,41x,0", "2,2x,05,15,40,100,41,0", "2,2,06,15,40,100,41,0",
      "2,2,05,15,40,100", "2,2,05,03,40,100,41,0", "2,2,05,15,40,100,41,1"}) {
    nmea::Parser p;
    parse(p,used,0);
    parse(p,first,100);
    char body[96];
    snprintf(body,sizeof(body),"GPGSV,%s",tail);
    parse(p,body,200);
    TEST_ASSERT_FALSE_MESSAGE(p.snrFresh(0,200),tail);
    TEST_ASSERT_EQUAL(0,p.satCount());
    parse(p,single,300);
    TEST_ASSERT_TRUE(p.snrFresh(0,300));
  }
}

void identifiers_do_not_wrap_and_empty_signal_remains_supported() {
  nmea::Parser p;
  parse(p,"GPGSA,A,3,259,06,09,12,15,18,,,,,,,1.6,0.8,1.3,1",0);
  parse(p,single,1);
  TEST_ASSERT_FALSE(p.sat(0).used);
  parse(p,used,2);
  parse(p,"GPGSV,1,1,01,03,40,100,",3);
  TEST_ASSERT_EQUAL(1,p.satCount());
  TEST_ASSERT_EQUAL(0,p.sat(0).snr);
  TEST_ASSERT_TRUE(p.sat(0).used);
  parse(p,"GPGSV,1,1,00",4);
  TEST_ASSERT_EQUAL(0,p.satCount());
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(different_system_cannot_publish_half_a_group);
  RUN_TEST(corrupt_group_is_never_used_for_signal_quality);
  RUN_TEST(identifiers_do_not_wrap_and_empty_signal_remains_supported);
  return UNITY_END();
}
