#include <unity.h>
#include <vector>
#include "gm12864.h"

void setUp() {}
void tearDown() {}

namespace {
// Decode actual SDA/SCL edges. The slave may pull SDA down only for bit 9.
struct Pins {
  uint32_t us = 0;
  bool data = true, clock = true, ack = false, stuckData = false, stuckClock = false;
  unsigned stretch = 0, bits = 0, starts = 0, stops = 0;
  unsigned holdClockAt = 0, holdDataAt = 0, stretchAt = 0;
  uint8_t byte = 0;
  std::vector<uint8_t> bytes;

  void pauseMs(unsigned ms) { us += ms * 1000; }
  void waitUs(unsigned t) { us += t; if (stretch && t == 1) --stretch; }
  uint32_t nowUs() { return us; }
  bool scl() { return clock && !stuckClock && !stretch; }
  bool sda() { return data && !stuckData && !(ack && clock && bits && bits % 9 == 0); }
  void sdaLow(bool low) {
    if (clock && data && low) { ++starts; bits = 0; }
    if (clock && !data && !low) ++stops;
    data = !low;
  }
  void sclLow(bool low) {
    if (!low && !clock) {
      ++bits;
      if (bits == stretchAt) stretch = 25;
      if (bits == holdClockAt) stuckClock = true;
      if (bits == holdDataAt) stuckData = true;
      if (bits % 9 == 0) {
        TEST_ASSERT_TRUE(data);
        bytes.push_back(byte);
        byte = 0;
      } else if (bits % 9 == 1) byte = data;
      else byte = (byte << 1) | data;
    }
    clock = !low;
  }
};
using Bus = gm12864::SoftwareBus<Pins>;

void exact_init_with_or_without_ack() {
  const uint8_t sequence[] = {0xe2,0x2c,0x2e,0x2f,0xf8,0x00,0xa2,0x24,
                              0x81,0x31,0xa2,0xa0,0xc8,0xa6,0x40,0xaf};
  for (bool ack : {true, false}) {
    Pins pins;
    pins.ack = ack;
    Bus bus(pins);
    TEST_ASSERT_TRUE(gm12864::initialize(bus));
    TEST_ASSERT_EQUAL(16, pins.starts);
    TEST_ASSERT_EQUAL(16, pins.stops);
    TEST_ASSERT_EQUAL(48, pins.bytes.size());
    TEST_ASSERT_EQUAL(ack ? 16 : 0, bus.addressAcks());
    TEST_ASSERT_GREATER_OR_EQUAL(25000, pins.us);
    unsigned i = 0;
    for (uint8_t cmd : sequence) {
      TEST_ASSERT_EQUAL_HEX8(0x7e, pins.bytes[i++]);
      TEST_ASSERT_EQUAL_HEX8(0, pins.bytes[i++]);
      TEST_ASSERT_EQUAL_HEX8(cmd, pins.bytes[i++]);
    }
  }
}

void full_frame_uses_eight_pages_without_ack() {
  Pins pins;
  pins.us = UINT32_MAX - 1000; // crosses micros() wrap
  Bus bus(pins);
  uint8_t pixels[1024];
  for (unsigned i = 0; i < sizeof pixels; ++i) pixels[i] = i ^ (i >> 8);
  TEST_ASSERT_TRUE(gm12864::frame(bus, pixels));
  TEST_ASSERT_EQUAL(0, bus.addressAcks());
  TEST_ASSERT_EQUAL(88, pins.starts);
  TEST_ASSERT_EQUAL(88, pins.stops);
  TEST_ASSERT_EQUAL(8 * (9 + 8 * 18), pins.bytes.size());
  unsigned i = 0, pixel = 0;
  for (int page = 0; page < 8; ++page) {
    for (int command : {0xb0 | page, 0x10, 0}) {
      TEST_ASSERT_EQUAL_HEX8(0x7e, pins.bytes[i++]);
      TEST_ASSERT_EQUAL_HEX8(0, pins.bytes[i++]);
      TEST_ASSERT_EQUAL_HEX8(command, pins.bytes[i++]);
    }
    for (int block = 0; block < 8; ++block) {
      TEST_ASSERT_EQUAL_HEX8(0x7e, pins.bytes[i++]);
      TEST_ASSERT_EQUAL_HEX8(0x40, pins.bytes[i++]);
      TEST_ASSERT_EQUAL_HEX8_ARRAY(pixels + pixel, &pins.bytes[i], 16);
      i += 16; pixel += 16;
    }
  }
  TEST_ASSERT_EQUAL(1024, pixel);
  TEST_ASSERT_TRUE(pins.sda() && pins.scl());
}

void periodic_frame_addresses_each_dirty_chunk() {
  uint8_t old[1024]{}, pixels[1024]{};
  for (unsigned index=0;index<1024;++index) {
    Pins pins;
    pins.ack=(index&1)!=0;
    Bus bus(pins);
    pixels[index]=0x5a;
    TEST_ASSERT_TRUE(gm12864::frame(bus,pixels,nullptr,old));
    TEST_ASSERT_EQUAL(4,pins.starts);
    TEST_ASSERT_EQUAL(4,pins.stops);
    TEST_ASSERT_EQUAL(27,pins.bytes.size());
    TEST_ASSERT_EQUAL_HEX8(0xb0 | (index/128),pins.bytes[2]);
    TEST_ASSERT_EQUAL_HEX8(0x10 | ((index%128)/16),pins.bytes[5]);
    TEST_ASSERT_EQUAL_HEX8(0,pins.bytes[8]);
    TEST_ASSERT_EQUAL_HEX8(0x40,pins.bytes[10]);
    TEST_ASSERT_EQUAL_HEX8_ARRAY(pixels+(index/16)*16,&pins.bytes[11],16);
    pixels[index]=0;
  }
  Pins pins;
  Bus bus(pins);
  TEST_ASSERT_TRUE(gm12864::frame(bus,pixels,nullptr,old));
  TEST_ASSERT_EQUAL(0,pins.starts);
  pixels[0]=pixels[127]=pixels[1023]=1;
  TEST_ASSERT_TRUE(gm12864::frame(bus,pixels,nullptr,old));
  TEST_ASSERT_EQUAL(15,pins.starts); // one full page and one chunk
}

void busy_lines_and_expired_budget_prevent_start() {
  for (unsigned error = 0; error < 3; ++error) {
    Pins pins;
    Bus bus(pins);
    pins.stuckClock = error == 0;
    pins.stuckData = error == 1;
    if (error == 2) pins.us = 250000;
    TEST_ASSERT_FALSE(gm12864::initialize(bus));
    TEST_ASSERT_EQUAL(0, pins.starts);
  }
}

void bounded_clock_stretch_preserves_bytes() {
  Pins pins;
  pins.stretchAt = 2;
  Bus bus(pins);
  TEST_ASSERT_TRUE(gm12864::command(bus, 0xa0));
  TEST_ASSERT_EQUAL(0, pins.stretch);
  TEST_ASSERT_EQUAL(3, pins.bytes.size());
  TEST_ASSERT_EQUAL_HEX8(0x7e, pins.bytes[0]);
  TEST_ASSERT_EQUAL_HEX8(0xa0, pins.bytes[2]);
  TEST_ASSERT_EQUAL(1, pins.stops);
}

void clock_timeout_and_contention_release_outputs() {
  for (bool clock : {true, false}) {
    Pins pins;
    if (clock) pins.holdClockAt = 9;
    else pins.holdDataAt = 2; // second address bit should be high
    Bus bus(pins);
    TEST_ASSERT_FALSE(gm12864::initialize(bus));
    TEST_ASSERT_TRUE(pins.data && pins.clock);
    TEST_ASSERT_EQUAL(1, pins.starts);
    TEST_ASSERT_LESS_THAN(300, pins.us);
  }
}

struct Reject {
  unsigned count = 0;
  void pauseMs(unsigned) {}
  bool write(uint8_t, const uint8_t*, uint8_t) { return ++count != 5; }
};
void strict_transport_aborts_on_write_error() {
  Reject init, frame;
  uint8_t pixels[1024]{};
  TEST_ASSERT_FALSE(gm12864::initialize(init));
  TEST_ASSERT_EQUAL(5, init.count);
  TEST_ASSERT_FALSE(gm12864::frame(frame, pixels));
  TEST_ASSERT_EQUAL(5, frame.count);
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(exact_init_with_or_without_ack);
  RUN_TEST(full_frame_uses_eight_pages_without_ack);
  RUN_TEST(periodic_frame_addresses_each_dirty_chunk);
  RUN_TEST(busy_lines_and_expired_budget_prevent_start);
  RUN_TEST(bounded_clock_stretch_preserves_bytes);
  RUN_TEST(clock_timeout_and_contention_release_outputs);
  RUN_TEST(strict_transport_aborts_on_write_error);
  return UNITY_END();
}
