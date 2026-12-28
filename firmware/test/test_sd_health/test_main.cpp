#include <initializer_list>
#include <unity.h>
#include "../../src/sd_health.h"

static bool initialized, present, readable;
static uint32_t space, mounts, reads;
static void ensure() {
  if (initialized) return;
  ++mounts;
  initialized = true;
}
namespace storage {
bool sdOk() { return initialized && present; }
bool readFreeMb(uint32_t& mb) {
  ++reads;
  if (!readable) return false;
  mb = space;
  return true;
}
}

void setUp() {
  initialized = false;
  present = readable = true;
  space = 15112;
  mounts = reads = 0;
}
void tearDown() {}

static void lcd_before_phone_after_sleep() {
  storage::SdHealth health;
  TEST_ASSERT_EQUAL(0, health.check(false, ensure, false, nullptr).id);
  TEST_ASSERT_FALSE(health.ok(false));
  TEST_ASSERT_EQUAL(0, mounts);
  TEST_ASSERT_EQUAL(0, reads);
  const auto lcd = health.check(true, ensure, false, nullptr);
  TEST_ASSERT_TRUE(health.ok(false));
  TEST_ASSERT_EQUAL(6, lcd.id);
  TEST_ASSERT_EQUAL(0, lcd.level);
  TEST_ASSERT_EQUAL(0, lcd.code);
  uint32_t freeMb = 0;
  const auto info = health.check(true, ensure, false, &freeMb);
  TEST_ASSERT_EQUAL(lcd.level, info.level);
  TEST_ASSERT_EQUAL(space, freeMb);
  TEST_ASSERT_EQUAL(1, mounts);
  TEST_ASSERT_EQUAL(2, reads);
}

static void faults_are_not_low_space_or_success() {
  storage::SdHealth health;
  present = false;
  uint32_t mb = 42;
  const auto missing = health.check(true, ensure, false, &mb);
  TEST_ASSERT_EQUAL(2, missing.level);
  TEST_ASSERT_EQUAL(9, missing.code);
  TEST_ASSERT_EQUAL(0, mb);
  TEST_ASSERT_EQUAL(0, reads);
  TEST_ASSERT_FALSE(health.ok(false));
}

static void status_follows_the_last_diagnostic_read() {
  storage::SdHealth health;
  uint32_t mb = 0;
  readable = false;
  TEST_ASSERT_EQUAL(9, health.check(true, ensure, false, &mb).code);
  TEST_ASSERT_FALSE(health.ok(false));
  health.check(false, ensure, false, nullptr);
  TEST_ASSERT_FALSE(health.ok(false));
  readable = true;
  TEST_ASSERT_EQUAL(0, health.check(true, ensure, false, &mb).code);
  TEST_ASSERT_TRUE(health.ok(false));
  TEST_ASSERT_FALSE(health.ok(true));
  TEST_ASSERT_EQUAL(9, health.check(true, ensure, true, &mb).code);
  TEST_ASSERT_EQUAL(space, mb);
}

static void info_and_lcd_distinguish_low_space() {
  storage::SdHealth health;
  uint32_t mb = 0;
  for (uint32_t value : {0u, 99u, 100u, 200u, 201u}) {
    space = value;
    const auto info = health.check(true, ensure, false, &mb);
    TEST_ASSERT_TRUE(health.ok(false));
    TEST_ASSERT_EQUAL(space, mb);
    TEST_ASSERT_EQUAL(space < 100 ? 2 : space <= 200 ? 1 : 0, info.level);
    TEST_ASSERT_EQUAL(space <= 200 ? 10 : 0, info.code);
    TEST_ASSERT_EQUAL(info.code, health.check(true, ensure, false, nullptr).code);
  }
  TEST_ASSERT_EQUAL(1, mounts);
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(lcd_before_phone_after_sleep);
  RUN_TEST(faults_are_not_low_space_or_success);
  RUN_TEST(status_follows_the_last_diagnostic_read);
  RUN_TEST(info_and_lcd_distinguish_low_space);
  return UNITY_END();
}
