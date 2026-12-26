#pragma once
#include <stdint.h>

namespace mpu {
constexpr uint8_t Address = 0x69;  // AD0 high. 0x68 is reserved for the RTC.
constexpr uint8_t IdentityRegister = 0x75;

struct Identity {
  bool ack = false;
  bool read = false;
  uint8_t who = 0;
  uint8_t matches72 = 0;
  bool conflict = false;
  bool candidate72() const { return matches72 == 3 && read && who == 0x72; }
  bool recognized() const { return read && !conflict && (who & 0x7e) == 0x68; }
};

// Never infer a compatible register map from an ACK alone. The pointer
// selection is the only write attempted before the sensor is identified.
template<class Bus>
Identity identify(Bus& bus) {
  Identity result;
  for (unsigned attempt = 0; attempt < 3; ++attempt) {
    if (attempt) bus.wait();
    if (!bus.probe(Address)) continue;
    result.ack = true;
    uint8_t id;
    if (!bus.read(Address, IdentityRegister, attempt == 2, id)) continue;
    if (result.read && result.who != id) result.conflict = true;
    result.read = true;
    result.who = id;
    if (id == 0x72) ++result.matches72;
    if (result.recognized()) break;
  }
  return result;
}
}
