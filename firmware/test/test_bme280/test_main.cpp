#include <unity.h>
#include "bme280.h"

namespace {

// Register-level model for both BME addresses. No I2C or physical sensors.
struct Bus {
  uint8_t reg[256] = {};
  uint8_t expectedAddress = 0x76;
  unsigned elapsed = 0, transfers = 0, failAt = 0, resetCount = 0, frames = 0;
  unsigned busyStatus = 0, busyMeasurement = 0;
  bool badTrim = false, powerLoss = false;
  Bus() {
    reg[0xd0] = 0x60;
    const int tp[] = {27504,26435,-1000,36477,-10685,3024,2855,140,-7,15500,-14600,6000};
    for (unsigned i = 0; i < 12; ++i) {
      reg[0x88 + 2*i] = uint8_t(tp[i]);
      reg[0x89 + 2*i] = uint8_t(uint16_t(tp[i]) >> 8);
    }
    reg[0xa1] = 75;
    reg[0xe1] = 106; reg[0xe2] = 1;
    reg[0xe4] = 20; reg[0xe5] = 0x2e; reg[0xe6] = 3; reg[0xe7] = 30;
    adc(519888, 415148, 30000);
  }
  void adc(unsigned t, unsigned p, unsigned h) {
    reg[0xf7] = p >> 12; reg[0xf8] = p >> 4; reg[0xf9] = p << 4;
    reg[0xfa] = t >> 12; reg[0xfb] = t >> 4; reg[0xfc] = t << 4;
    reg[0xfd] = h >> 8; reg[0xfe] = h;
  }
  bool write(uint8_t addr, uint8_t index, uint8_t value) {
    if (++transfers == failAt || addr != expectedAddress) return false;
    if (index == 0xe0 && value == 0xb6) {
      ++resetCount;
      reg[0xf2] = reg[0xf4] = reg[0xf5] = 0;
    } else if (index == 0xf4 && value == 0x4d) {
      if (reg[0xf2] != 1 || reg[0xf5] != 0) return false;
      reg[index] = 0x4c;
      if (powerLoss) reg[0xf2] = 0;
    } else if (index == 0xf5 || index == 0xf2) reg[index] = value;
    else return false;
    return true;
  }
  bool read(uint8_t addr, uint8_t index, uint8_t* out, uint8_t count) {
    if (++transfers == failAt || addr != expectedAddress) return false;
    std::memcpy(out, reg + index, count);
    if (index == 0xf3 && busyStatus) { --busyStatus; out[0] = 1; }
    if (index == 0xf2 && busyMeasurement) { --busyMeasurement; out[1] = 8; out[2] = 0x4d; }
    if (index == 0x88 && badTrim) { out[1] ^= 1; badTrim = false; }
    if (index == 0xf7 && count == 8) ++frames;
    return true;
  }
  void waitMs(unsigned ms) { elapsed += ms; }
};

void same_compensation_in_cold_warm_and_hot_conditions() {
  bme280::Device dev;
  Bus bus;
  bme280::Reading out;
  struct Vector { unsigned t, p, h; float temperature, pressure, humidity; };
  const Vector vectors[] = {
    {519888,415148,30000,25.08f,1006.53284f,47.51465f},
    {330000,480000,31000,-34.81f,815.31274f,50.53418f},
    {450000,480000,31000,3.13f,865.22650f,52.31738f},
    {700000,480000,31000,81.15f,971.48718f,54.20313f},
  };
  for (const auto& v : vectors) {
    bus.adc(v.t,v.p,v.h);
    TEST_ASSERT_TRUE(dev.measure(bus, 0x76, out));
    TEST_ASSERT_FLOAT_WITHIN(0.001f,v.temperature,out.temperatureC);
    TEST_ASSERT_FLOAT_WITHIN(0.001f,v.pressure,out.pressureHpa);
    TEST_ASSERT_FLOAT_WITHIN(0.001f,v.humidity,out.humidity);
  }
  TEST_ASSERT_EQUAL_UINT(1,bus.resetCount);
  TEST_ASSERT_EQUAL_UINT(4,bus.frames);
  TEST_ASSERT_EQUAL_UINT(58,bus.elapsed);
  bus.expectedAddress = 0x77;
  TEST_ASSERT_TRUE(dev.measure(bus, 0x77, out));
  TEST_ASSERT_EQUAL_UINT(2,bus.resetCount);
}

void any_failed_transfer_rejects_the_whole_measurement_and_recovers() {
  for (bool warmed : {false,true}) {
    for (unsigned failure = 1; failure <= (warmed ? 4u : 12u); ++failure) {
      bme280::Device dev;
      Bus bus;
      bme280::Reading out;
      if (warmed) TEST_ASSERT_TRUE(dev.measure(bus,0x76,out));
      out = {1,2,3};
      bus.failAt = bus.transfers + failure;
      TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
      TEST_ASSERT_EQUAL_FLOAT(1,out.temperatureC);
      TEST_ASSERT_EQUAL_FLOAT(2,out.pressureHpa);
      TEST_ASSERT_EQUAL_FLOAT(3,out.humidity);
      unsigned previous = bus.resetCount;
      TEST_ASSERT_TRUE(dev.measure(bus,0x76,out));
      TEST_ASSERT_EQUAL_UINT(previous + 1,bus.resetCount);
      TEST_ASSERT_FLOAT_WITHIN(0.001f,1006.53284f,out.pressureHpa);
    }
  }
}

void initialization_and_conversion_have_bounded_retries() {
  for (unsigned init : {0,4,5,10000}) {
    for (unsigned sample : {0,4,11,12,10000}) {
      bme280::Device dev;
      Bus bus;
      bme280::Reading out;
      bus.busyStatus = init;
      bus.busyMeasurement = sample;
      const bool valid = init < 5 && sample < 12;
      TEST_ASSERT_EQUAL(valid,dev.measure(bus,0x76,out));
      TEST_ASSERT_TRUE(bus.elapsed <= 60 && bus.transfers <= 27);
      TEST_ASSERT_EQUAL_UINT(valid ? 1 : 0,bus.frames);
      bus.busyStatus = bus.busyMeasurement = 0;
      TEST_ASSERT_TRUE(dev.measure(bus,0x76,out));
    }
  }
}

void partial_calibration_power_loss_and_broken_frames_are_rejected() {
  bme280::Device dev;
  Bus bus;
  bme280::Reading out;
  bus.reg[0xd0] = 0x58;
  TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  TEST_ASSERT_EQUAL_UINT(0,bus.resetCount);
  bus.reg[0xd0] = 0x60;
  bus.badTrim = true;
  TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  bus.powerLoss = true;
  TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  bus.powerLoss = false;
  for (unsigned i : {0x88,0x8e,0xe1}) {
    bus = Bus();
    bus.reg[i] = bus.reg[i+1] = 0;
    TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  }
  bus = Bus();
  bus.adc(0,0,0);
  TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  bus.adc(0xfffff,0xfffff,0xffff);
  TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  bus.adc(0x80000,0x80000,0x8000);
  TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  bus.adc(519888,0,30000);
  TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  bus.adc(0,415148,30000);
  TEST_ASSERT_FALSE(dev.measure(bus,0x76,out));
  bus.adc(519888,415148,30000);
  TEST_ASSERT_TRUE(dev.measure(bus,0x76,out));
}

}  // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(same_compensation_in_cold_warm_and_hot_conditions);
  RUN_TEST(any_failed_transfer_rejects_the_whole_measurement_and_recovers);
  RUN_TEST(initialization_and_conversion_have_bounded_retries);
  RUN_TEST(partial_calibration_power_loss_and_broken_frames_are_rejected);
  return UNITY_END();
}
