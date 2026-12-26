#include <unity.h>
#include <string>
#include "../../include/config.h"
#include "lcd_backlight.h"
#include "lcd_power.h"

struct Board {
  uint32_t ms = 0;
  bool gateOk = true, initOk = true, unsafe = false;
  uint8_t address = 0x3e, initialized = 0;
  std::string events;
  lcdbacklight::Driver<Board> gate;
  lcdpower::Controller<Board> lcd;

  Board() : gate(*this), lcd(*this, LCD_RETRY_MS) { gate.begin(); }
  uint32_t now() { return ms; }
  bool prepareOff() { return true; }
  bool releaseHold() { return true; }
  bool write(bool on) { events += on ? 'P' : 'O'; return gateOk; }
  bool powered() { return gate.on(); }
  bool powerOn() { return gate.set(true); }
  void powerOff() { gate.set(false); }
  bool settled() { return powered() && !gate.settleRemainingMs(LCD_POWER_SETTLE_MS); }
  uint8_t probe() {
    if (!settled()) unsafe = true;
    events += 'Q';
    return address;
  }
  bool nacks = false;
  bool nacksOnly() { return nacks; }
  bool initializeSoft() {
    if (!settled()) unsafe = true;
    events += 'F';
    return initOk;
  }
  bool initialize(uint8_t a) {
    if (!settled()) unsafe = true;
    events += 'I';
    initialized = a;
    return initOk;
  }
};

void setUp() {}
void tearDown() {}

void boot_uses_existing_power_and_waits_once() {
  Board b;
  b.powerOn(); // setup enables the gate before the UI exists
  b.ms = 300;
  b.powerOn();
  TEST_ASSERT_EQUAL_UINT32(200, b.gate.settleRemainingMs(LCD_POWER_SETTLE_MS));
  b.ms = 499;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  TEST_ASSERT_EQUAL_UINT8(0, b.lcd.attempts());
  TEST_ASSERT_FALSE(b.lcd.probeDue());
  b.ms = 500;
  TEST_ASSERT_TRUE(b.lcd.probeDue());
  TEST_ASSERT_TRUE(b.lcd.ensureOn());
  TEST_ASSERT_TRUE(b.lcd.ensureOn());
  TEST_ASSERT_EQUAL_UINT8(0x3e, b.initialized);
  TEST_ASSERT_EQUAL_STRING("PQI", b.events.c_str());
  TEST_ASSERT_FALSE(b.unsafe);
}

void retry_finds_slow_display_without_power_cycle() {
  Board b;
  b.address = 0;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  b.ms = 500;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  TEST_ASSERT_TRUE(b.lcd.state() == lcdpower::State::NoAddress);
  b.address = 0x3f;
  for (b.ms = 501; b.ms < 3500; ++b.ms) {
    b.lcd.ensureOn(); // splash, polling or a redraw cannot accelerate the retry
  }
  TEST_ASSERT_EQUAL_STRING("PQ", b.events.c_str());
  TEST_ASSERT_TRUE(b.lcd.probeDue());
  TEST_ASSERT_TRUE(b.lcd.ensureOn());
  TEST_ASSERT_FALSE(b.lcd.probeDue());
  TEST_ASSERT_EQUAL_STRING("PQQI", b.events.c_str());
  TEST_ASSERT_EQUAL_UINT8(0x3f, b.initialized);
  TEST_ASSERT_EQUAL_UINT8(2, b.lcd.attempts());
  TEST_ASSERT_FALSE(b.unsafe);
}

void no_address_shuts_down_after_ui_timeout() {
  Board b;
  b.address = 0; // no unique address, including two ACKs
  for (b.ms = 0; b.ms <= SCREEN_ON_MS; b.ms += 500) b.lcd.ensureOn();
  TEST_ASSERT_EQUAL_STRING("PQQ", b.events.c_str());
  TEST_ASSERT_EQUAL_UINT8(2, b.lcd.attempts());
  TEST_ASSERT_FALSE(b.lcd.probeDue());
  b.lcd.off();
  b.ms = 60000;
  TEST_ASSERT_FALSE(b.powered());
  TEST_ASSERT_FALSE(b.lcd.probeDue());
  b.lcd.off();
  TEST_ASSERT_FALSE(b.powered());
  TEST_ASSERT_EQUAL_STRING("PQQO", b.events.c_str());
}

void next_wake_probes_again_after_new_settle() {
  Board b;
  b.address = 0;
  b.powerOn();
  b.ms = 500; b.lcd.ensureOn();
  b.ms = 3500; b.lcd.ensureOn();
  b.ms = SCREEN_ON_MS; b.lcd.off();
  b.address = 0x3e;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  b.ms += LCD_POWER_SETTLE_MS;
  TEST_ASSERT_TRUE(b.lcd.ensureOn());
  TEST_ASSERT_EQUAL_UINT8(1, b.lcd.attempts());
  TEST_ASSERT_EQUAL_STRING("PQQOPQI", b.events.c_str());
}

void healthy_display_sleeps_and_reinitializes_after_idle_or_reset() {
  Board b;
  b.lcd.ensureOn();
  b.ms = 500; b.lcd.ensureOn();
  b.ms = SCREEN_ON_MS; b.lcd.off();
  TEST_ASSERT_FALSE(b.powered());
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  b.ms += 500;
  TEST_ASSERT_TRUE(b.lcd.ensureOn());
  b.powerOff(); // external reset path
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  b.ms += 500;
  TEST_ASSERT_TRUE(b.lcd.ensureOn());
  TEST_ASSERT_EQUAL_STRING("PQIOPQIOPQI", b.events.c_str());
  TEST_ASSERT_FALSE(b.unsafe);
}

void shutdown_cancels_pending_settle_and_retry() {
  for (unsigned ms : {100u, 500u}) {
    Board b;
    b.address = 0;
    b.lcd.ensureOn();
    b.ms = ms; b.lcd.ensureOn();
    b.lcd.off();
    b.ms += 5000;
    TEST_ASSERT_FALSE(b.lcd.probeDue());
    TEST_ASSERT_FALSE(b.powered());
    TEST_ASSERT_EQUAL_STRING(ms == 100 ? "PO" : "PQO", b.events.c_str());
  }
}

void retry_and_settle_survive_millis_wrap() {
  for (uint32_t start : {UINT32_MAX - 100u, UINT32_MAX - 1000u}) {
    Board b;
    b.ms = start;
    b.address = 0;
    b.lcd.ensureOn();
    b.ms += 499; TEST_ASSERT_FALSE(b.lcd.probeDue());
    ++b.ms; b.lcd.ensureOn();
    b.ms += 2999; TEST_ASSERT_FALSE(b.lcd.probeDue());
    ++b.ms; TEST_ASSERT_TRUE(b.lcd.probeDue());
    b.lcd.ensureOn();
    TEST_ASSERT_EQUAL_STRING("PQQ", b.events.c_str());
    TEST_ASSERT_FALSE(b.unsafe);
  }
}

void failed_gate_never_probes_or_initializes() {
  Board b;
  b.gateOk = false;
  b.lcd.ensureOn();
  b.ms = 5000;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  TEST_ASSERT_TRUE(b.lcd.state() == lcdpower::State::GateFailed);
  TEST_ASSERT_EQUAL_STRING("PO", b.events.c_str());
  TEST_ASSERT_FALSE(b.powered());
}

void failed_init_shuts_supply_down() {
  Board b;
  b.initOk = false;
  b.lcd.ensureOn();
  b.ms = 500;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  TEST_ASSERT_FALSE(b.powered());
  b.ms += 5000;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  TEST_ASSERT_TRUE(b.lcd.state() == lcdpower::State::InitFailed);
  TEST_ASSERT_EQUAL_STRING("PQIO", b.events.c_str());
}

void clean_nack_pair_starts_soft_immediately_and_sleeps() {
  Board b;
  b.address = 0;
  b.nacks = true;
  for (unsigned wake = 0; wake < 2; ++wake) {
    TEST_ASSERT_FALSE(b.lcd.ensureOn());
    b.ms += LCD_POWER_SETTLE_MS;
    TEST_ASSERT_TRUE(b.lcd.ensureOn());
    TEST_ASSERT_TRUE(b.lcd.state() == lcdpower::State::SoftReady);
    TEST_ASSERT_EQUAL(1, b.lcd.attempts());
    b.ms += LCD_RETRY_MS;
    TEST_ASSERT_FALSE(b.lcd.probeDue());
    TEST_ASSERT_TRUE(b.lcd.ensureOn());
    b.lcd.off();
    TEST_ASSERT_FALSE(b.powered());
  }
  TEST_ASSERT_EQUAL_STRING("PQFOPQFO", b.events.c_str());
  TEST_ASSERT_FALSE(b.unsafe);
}

void ambiguous_or_timeout_blocks_soft_even_if_retry_nacks() {
  Board b;
  b.address = 0;
  b.lcd.ensureOn();
  b.ms = 500;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  b.nacks = true;
  b.ms = 3500;
  TEST_ASSERT_FALSE(b.lcd.ensureOn());
  TEST_ASSERT_TRUE(b.lcd.state() == lcdpower::State::NoAddress);
  TEST_ASSERT_FALSE(b.lcd.probeDue());
  TEST_ASSERT_EQUAL_STRING("PQQ", b.events.c_str());
}

void software_failure_stops_until_next_wake() {
  for (bool frame : {false, true}) {
    Board b;
    b.address = 0;
    b.nacks = true;
    b.initOk = frame;
    b.lcd.ensureOn();
    b.ms = 500;
    TEST_ASSERT_EQUAL(frame, b.lcd.ensureOn());
    if (frame) b.lcd.txFailed();
    b.ms = 10000;
    TEST_ASSERT_FALSE(b.lcd.ensureOn());
    TEST_ASSERT_TRUE(b.lcd.state() == lcdpower::State::TxFailed);
    TEST_ASSERT_FALSE(b.powered());
    TEST_ASSERT_EQUAL_STRING("PQFO", b.events.c_str());
  }
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(boot_uses_existing_power_and_waits_once);
  RUN_TEST(retry_finds_slow_display_without_power_cycle);
  RUN_TEST(no_address_shuts_down_after_ui_timeout);
  RUN_TEST(next_wake_probes_again_after_new_settle);
  RUN_TEST(healthy_display_sleeps_and_reinitializes_after_idle_or_reset);
  RUN_TEST(shutdown_cancels_pending_settle_and_retry);
  RUN_TEST(retry_and_settle_survive_millis_wrap);
  RUN_TEST(failed_gate_never_probes_or_initializes);
  RUN_TEST(failed_init_shuts_supply_down);
  RUN_TEST(clean_nack_pair_starts_soft_immediately_and_sleeps);
  RUN_TEST(ambiguous_or_timeout_blocks_soft_even_if_retry_nacks);
  RUN_TEST(software_failure_stops_until_next_wake);
  return UNITY_END();
}
