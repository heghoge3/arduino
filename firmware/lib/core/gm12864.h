#pragma once
#include <stdint.h>
#include <string.h>

// GM12864-59N IIC. The vendor's 0x7e is the write byte, not a 7-bit address.
namespace gm12864 {
constexpr uint8_t Address = 0x3f;
constexpr unsigned FrameBytes = 128 * 8;

template<class Bus> bool command(Bus& bus, uint8_t value) {
  return bus.write(0x00, &value, 1);
}

template<class Bus> bool initialize(Bus& bus) {
  // TZT GM12864-59N-4Piic, normal orientation. Only the 16 defined commands.
  constexpr uint8_t sequence[] = {
    0xe2, 0x2c, 0x2e, 0x2f, 0xf8, 0x00, 0xa2, 0x24,
    0x81, 0x31, 0xa2, 0xa0, 0xc8, 0xa6, 0x40, 0xaf
  };
  for (uint8_t value : sequence) {
    if (!command(bus, value)) return false;
    if (value == 0xe2) bus.pauseMs(10);
    if (value >= 0x2c && value <= 0x2f) bus.pauseMs(5);
  }
  return true;
}

// U8g2 full buffer in R0, bit 0 at top. Column counter advances on data writes.
using BeforePage = void (*)(uint8_t page);
template<class Bus> bool frame(Bus& bus, const uint8_t* pixels, BeforePage beforePage=nullptr,
                              const uint8_t* previous=nullptr) {
  if (!pixels) return false;
  constexpr uint8_t chunk = 16;
  for (uint8_t page = 0; page < 8; ++page) {
    // At most one contiguous span per page. Keep the 16-byte boundaries
    // and existing bus budget even for a checkerboard of changed pixels.
    unsigned first=0, end=128;
    if (previous && !beforePage) {
      const unsigned row=128*page;
      while (first<end && !memcmp(previous+row+first,pixels+row+first,chunk)) first+=chunk;
      if (first==end) continue;
      while (end>first+chunk && !memcmp(previous+row+end-chunk,pixels+row+end-chunk,chunk)) end-=chunk;
    }
    if (beforePage) beforePage(page); // between transactions, with the bus idle
    if (!command(bus, 0xb0 | page) || !command(bus, 0x10 | (first>>4)) || !command(bus, 0x00))
      return false;
    for (unsigned x = first; x < end; x += chunk)
      if (!bus.write(0x40, pixels + 128 * page + x, chunk)) return false;
  }
  return true;
}

// One synchronous init or frame on a single-master, open-drain bus. SDA is
// always released during ACK. Only this LCD transport can continue on NACK.
template<class Pins> class SoftwareBus {
 public:
  explicit SoftwareBus(Pins& pins) : p_(pins), started_(pins.nowUs()) {}
  void pauseMs(unsigned ms) { p_.pauseMs(ms); }
  uint16_t addressAcks() const { return addressAcks_; }

  bool write(uint8_t control, const uint8_t* bytes, uint8_t size) {
    if (uint32_t(p_.nowUs() - started_) >= 250000 || !p_.scl() || !p_.sda()) return false;
    p_.waitUs(5);
    if (!p_.scl() || !p_.sda()) return false;
    p_.sdaLow(true); // START
    p_.waitUs(5);
    if (p_.sda()) return release();
    p_.sclLow(true);
    if (!send(Address << 1, true) || !send(control, false)) return release();
    for (uint8_t i = 0; i < size; ++i)
      if (!send(bytes[i], false)) return release();
    p_.sdaLow(true);
    p_.waitUs(5);
    if (!raiseClock()) return release();
    p_.waitUs(5);
    p_.sdaLow(false); // STOP
    p_.waitUs(5);
    return p_.sda() && p_.scl();
  }

 private:
  bool release() {
    p_.sdaLow(false);
    p_.sclLow(false);
    return false;
  }
  bool raiseClock() {
    if (p_.scl()) return false; // could not pull SCL low
    p_.sclLow(false);
    for (unsigned i = 0; i < 100; ++i) {
      if (p_.scl()) return true;
      p_.waitUs(1);
    }
    return false;
  }
  bool send(uint8_t value, bool address) {
    for (uint8_t bit = 0x80; bit; bit >>= 1) {
      const bool high = value & bit;
      p_.sdaLow(!high);
      p_.waitUs(5);
      if (!raiseClock()) return false;
      p_.waitUs(4);
      if (p_.sda() != high) return false; // contention or stuck wire
      p_.sclLow(true);
    }
    p_.sdaLow(false);
    p_.waitUs(5);
    if (!raiseClock()) return false;
    p_.waitUs(4);
    if (address && !p_.sda()) ++addressAcks_;
    p_.sclLow(true);
    return true;
  }
  Pins& p_;
  const uint32_t started_;
  uint16_t addressAcks_ = 0;
};
}
