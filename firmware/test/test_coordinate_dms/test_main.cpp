#include <unity.h>
#include "coordinate_dms.h"

void setUp() {}
void tearDown() {}

void handles_rounding_and_hemispheres() {
  coordinate::Dms parts{};
  TEST_ASSERT_TRUE(coordinate::split(-59.93,true,parts));
  TEST_ASSERT_EQUAL('S',parts.hemisphere);
  TEST_ASSERT_EQUAL(59,parts.degrees);
  TEST_ASSERT_EQUAL(55,parts.minutes);
  TEST_ASSERT_EQUAL(48,parts.seconds);
  TEST_ASSERT_EQUAL(0,parts.tenths);
  TEST_ASSERT_TRUE(coordinate::split(-179.9999999,false,parts));
  TEST_ASSERT_EQUAL('W',parts.hemisphere);
  TEST_ASSERT_EQUAL(180,parts.degrees);
  TEST_ASSERT_EQUAL(0,parts.minutes+parts.seconds+parts.tenths);
  TEST_ASSERT_TRUE(coordinate::split(0,true,parts));
  TEST_ASSERT_EQUAL('N',parts.hemisphere);
  TEST_ASSERT_TRUE(coordinate::split(120.12345,false,parts));
  TEST_ASSERT_EQUAL('E',parts.hemisphere);
  TEST_ASSERT_EQUAL(7,parts.minutes);
  TEST_ASSERT_EQUAL(24,parts.seconds);
  TEST_ASSERT_EQUAL(4,parts.tenths);
}
void rejects_bad_input_and_keeps_poles() {
  coordinate::Dms parts{};
  TEST_ASSERT_TRUE(coordinate::split(90,true,parts));
  TEST_ASSERT_EQUAL(90,parts.degrees);
  TEST_ASSERT_FALSE(coordinate::split(-90.01,true,parts));
  TEST_ASSERT_FALSE(coordinate::split(180.01,false,parts));
  TEST_ASSERT_FALSE(coordinate::split(NAN,false,parts));
  TEST_ASSERT_FALSE(coordinate::split(INFINITY,true,parts));
}

void decimal_minutes_match_phone() {
  coordinate::DecimalMinutes parts{};
  TEST_ASSERT_TRUE(coordinate::splitMinutes(-59.93,true,parts));
  TEST_ASSERT_EQUAL('S',parts.hemisphere);
  TEST_ASSERT_EQUAL(59,parts.degrees);
  TEST_ASSERT_EQUAL(55,parts.minutes);
  TEST_ASSERT_EQUAL(800,parts.thousandths);
  TEST_ASSERT_TRUE(coordinate::splitMinutes(-120.12345,false,parts));
  TEST_ASSERT_EQUAL('W',parts.hemisphere);
  TEST_ASSERT_EQUAL(120,parts.degrees);
  TEST_ASSERT_EQUAL(7,parts.minutes);
  TEST_ASSERT_EQUAL(407,parts.thousandths);
}

void decimal_minutes_carry_and_bounds() {
  coordinate::DecimalMinutes parts{};
  TEST_ASSERT_TRUE(coordinate::splitMinutes(179.9999999,false,parts));
  TEST_ASSERT_EQUAL(180,parts.degrees);
  TEST_ASSERT_EQUAL(0,parts.minutes+parts.thousandths);
  TEST_ASSERT_EQUAL('E',parts.hemisphere);
  TEST_ASSERT_TRUE(coordinate::splitMinutes(0,true,parts));
  TEST_ASSERT_EQUAL('N',parts.hemisphere);
  TEST_ASSERT_FALSE(coordinate::splitMinutes(90.000001,true,parts));
  TEST_ASSERT_FALSE(coordinate::splitMinutes(-180.1,false,parts));
  TEST_ASSERT_FALSE(coordinate::splitMinutes(NAN,true,parts));
  TEST_ASSERT_FALSE(coordinate::splitMinutes(INFINITY,false,parts));
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(handles_rounding_and_hemispheres);
  RUN_TEST(rejects_bad_input_and_keeps_poles);
  RUN_TEST(decimal_minutes_match_phone);
  RUN_TEST(decimal_minutes_carry_and_bounds);
  return UNITY_END();
}
