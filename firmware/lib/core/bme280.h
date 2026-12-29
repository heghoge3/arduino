#pragma once

#include <cstdint>
#include <cstring>
#include <initializer_list>

// Bosch BME280, forced mode only. Register layout, timing and compensation
// from BST-BME280-DS002 sections 3.8, 4 and 9. Preserve the integer rounding
// used by Adafruit BME280 2.3.0 with wider intermediates for bad input.
namespace bme280 {

struct Reading {
  float temperatureC, pressureHpa, humidity;
};

class Device {
 public:
  void reset() { address_ = 0; }

  template<class Bus>
  bool measure(Bus& bus, uint8_t address, Reading& out) {
    if (address != 0x76 && address != 0x77) return false;
    const bool ready = address_ == address;
    reset();  // failed transfers always require fresh calibration
    uint8_t id;
    if (!bus.read(address, 0xd0, &id, 1) || id != 0x60) return false;
    if (!ready && !initialize(bus, address)) return false;

    // Temperature x2, pressure x4, humidity x1. Forced conversion returns
    // to sleep. The maximum specified conversion time is 18.5 ms.
    constexpr uint8_t control = (2 << 5) | (3 << 2);
    if (!bus.write(address, 0xf4, control | 1)) return false;
    bus.waitMs(12);
    for (unsigned attempt = 0; attempt < 12; ++attempt) {
      uint8_t config[4];
      if (!bus.read(address, 0xf2, config, sizeof(config))) return false;
      if ((config[0] & 7) != 1 || (config[1] & 1) || (config[2] & 0xfc) != control ||
          (config[3] & 0x1d)) return false;
      if (!(config[1] & 8) && !(config[2] & 3)) {
        uint8_t frame[8];
        if (!bus.read(address, 0xf7, frame, sizeof(frame)) || !decode(frame, out)) return false;
        address_ = address;
        return true;
      }
      bus.waitMs(1);
    }
    return false;
  }

 private:
  uint8_t address_ = 0;
  uint8_t trim_[33] = {};

  template<class Bus>
  bool initialize(Bus& bus, uint8_t addr) {
    if (!bus.write(addr, 0xe0, 0xb6)) return false;  // soft reset
    bus.waitMs(10);
    for (unsigned attempt = 0; attempt < 5; ++attempt) {
      uint8_t status;
      if (!bus.read(addr, 0xf3, &status, 1)) return false;
      if (!(status & 9)) {
        // Only copy complete, repeatable trim blocks. 0xa0 is reserved.
        uint8_t verify[33];
        for (auto block : {trim_, verify}) {
          if (!bus.read(addr, 0x88, block, 26) || !bus.read(addr, 0xe1, block + 26, 7)) return false;
        }
        if (std::memcmp(trim_, verify, 24) || std::memcmp(trim_ + 25, verify + 25, 8)) return false;
        if (!word(0) || word(0) == 65535 || !word(6) || word(6) == 65535 || !word(26)) return false;
        return bus.write(addr, 0xf5, 0) && bus.write(addr, 0xf2, 1);
      }
      bus.waitMs(5);
    }
    return false;
  }

  int64_t word(unsigned n) const { return trim_[n] | (trim_[n + 1] << 8); }
  int64_t coeff(unsigned n) const { return int16_t(word(n)); }
  static int64_t raw20(const uint8_t* v) { return (v[0] << 12) | (v[1] << 4) | (v[2] >> 4); }
  static int64_t signed12(unsigned n) { return n < 2048 ? int(n) : int(n) - 4096; }

  bool decode(const uint8_t* frame, Reading& out) const {
    const int64_t t = raw20(frame + 3), p = raw20(frame), h = (frame[6] << 8) | frame[7];
    if ((!p && !t && !h) || (p == 0xfffff && t == 0xfffff && h == 0xffff) ||
        (p == 0x80000 && t == 0x80000 && h == 0x8000)) return false;
    const int64_t a = t / 8 - 2 * word(0), b = t / 16 - word(0);
    const int64_t fine = a * coeff(2) / 2048 + (b * b / 4096 * coeff(4)) / 16384;
    const int64_t centi = (fine * 5 + 128) / 256;
    if (centi < -4000 || centi > 8500) return false;
    const float hpa = compensatePressure(p, fine);
    if (!(hpa >= 300.0f && hpa <= 1100.0f)) return false;
    out = {float(centi) / 100, hpa, compensateHumidity(h, fine)};
    return true;
  }

  float compensatePressure(int64_t p, int64_t fine) const {
    const int64_t x = fine - 128000;
    const int64_t offset = x * x * coeff(16) + x * coeff(14) * (1LL << 17) + coeff(12) * (1LL << 35);
    const int64_t gain = (1LL << 47) + x * x * coeff(10) / 256 + x * coeff(8) * 4096;
    if (gain <= 0) return 0;
    const int64_t divisor = (uint64_t(gain) * word(6)) / (1LL << 33);
    const int64_t n = (1048576 - p) * (1LL << 31) - offset;
    // Keep the pre-correction pressure below 2^18 Pa even with corrupt
    // coefficients. Split the product to avoid overflowing n * 3125.
    if (!divisor || n <= 0 || n / divisor >= (1LL << 34) / 3125) return 0;
    const int64_t base = n / divisor * 3125 + n % divisor * 3125 / divisor;
    const int64_t y = base / 8192;
    const int64_t result = base + coeff(22) * y * y / (1LL << 25) + coeff(20) * base / (1LL << 19);
    return float(result / 256 + coeff(18) * 16) / 256 / 100;
  }

  float compensateHumidity(int64_t h, int64_t fine) const {
    const int64_t h4 = signed12((trim_[29] << 4) | (trim_[30] & 15));
    const int64_t h5 = signed12((trim_[31] << 4) | (trim_[30] >> 4));
    const int64_t x = fine - 76800;
    const int64_t raw = (h * 16384 - h4 * 1048576 - h5 * x + 16384) / 32768;
    const int64_t scale = x * int8_t(trim_[32]) / 1024 * (x * trim_[28] / 2048 + 32768) / 1024;
    int64_t result = raw * (((scale + 2097152) * coeff(26) + 8192) / 16384);
    const int64_t y = result / 32768;
    result -= y * y / 128 * trim_[25] / 16;
    if (result < 0) return 0;
    if (result > 419430400) return 100;
    return float(result / 4096) / 1024;
  }
};

}  // namespace bme280
