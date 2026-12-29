#include <unity.h>
#include "nmea.h"
#include <cstdio>

void setUp() {}
void tearDown() {}

namespace {
void receive(nmea::Parser& p,const char* body,unsigned ms) {
  char line[120];
  TEST_ASSERT_TRUE(nmea::buildCommand(body,line,sizeof(line)));
  TEST_ASSERT_TRUE(p.parseLine(line,ms));
}
constexpr auto origin="GNRMC,120000,A,5000,N,02000,E,0,0,210926,,,A";
constexpr auto quality="GNGGA,120000,5000,N,02000,E,1,08,0.9,37,M,0,M,,";

void malformed_gga_cannot_confirm_an_rmc() {
  const char* invalid[]={"5100,N,02000,E", "5000,S,02000,E", "5000,N,02000,W",
                         "5000,N,02060,E", "5000,X,02000,E", "5000,N,18001,E",
                         "bad,N,02000,E", "5000,N,,", ",,,"};
  for (const char* fields:invalid) {
    nmea::Parser p;
    receive(p,origin,50);
    receive(p,quality,70);
    TEST_ASSERT_TRUE(p.qualityFresh(80));
    char body[96];
    snprintf(body,sizeof(body),"GNGGA,120000,%s,1,12,0.7,300,M,0,M,,",fields);
    receive(p,body,100);
    TEST_ASSERT_FALSE_MESSAGE(p.qualityFresh(101),fields);
    receive(p,quality,120);
    TEST_ASSERT_TRUE(p.qualityFresh(121));
  }
}

void matching_times_do_not_resolve_a_position_conflict_in_either_order() {
  nmea::Parser p;
  receive(p,quality,1000);
  receive(p,"GNRMC,120001,A,5100,N,02000,E,0,0,210926,,,A",1100);
  TEST_ASSERT_FALSE(p.qualityFresh(1110));
  receive(p,"GNGGA,120001,5100,N,02000,E,1,08,0.9,37,M,0,M,,",1150);
  TEST_ASSERT_TRUE(p.qualityFresh(1160));
  p.reset();
  receive(p,origin,2000);
  TEST_ASSERT_FALSE(p.qualityFresh(2000));
}

void adjacent_measurements_allow_transit_but_not_remote_quality() {
  nmea::Parser p;
  receive(p,origin,50);
  receive(p,"GNGGA,115959.1,5000.167,N,02000,E,1,08,0.9,37,M,0,M,,",100);
  TEST_ASSERT_TRUE(p.qualityFresh(101)); // 309.5 m
  receive(p,"GNGGA,115959.1,5000.168,N,02000,E,1,08,0.9,37,M,0,M,,",120);
  TEST_ASSERT_FALSE(p.qualityFresh(121)); // 311.3 m
}

void near_pole_and_date_line_pairs_are_local() {
  nmea::Parser p;
  receive(p,"GNRMC,235959,A,0000,N,17959.990,E,0,0,210926,,,A",100);
  receive(p,"GNGGA,000000,0000,S,17959.990,W,1,08,0.9,37,M,0,M,,",120);
  TEST_ASSERT_TRUE(p.qualityFresh(150));
  receive(p,"GNRMC,000001,A,8959.94,N,00000,W,0,0,220926,,,A",1100);
  receive(p,"GNGGA,000001,8959.94,N,18000,E,1,08,0.9,37,M,0,M,,",1120);
  TEST_ASSERT_TRUE(p.qualityFresh(1130)); // 222 m across the pole
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(malformed_gga_cannot_confirm_an_rmc);
  RUN_TEST(matching_times_do_not_resolve_a_position_conflict_in_either_order);
  RUN_TEST(adjacent_measurements_allow_transit_but_not_remote_quality);
  RUN_TEST(near_pole_and_date_line_pairs_are_local);
  return UNITY_END();
}
