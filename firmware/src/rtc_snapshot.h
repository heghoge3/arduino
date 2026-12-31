#pragma once
#include <stdint.h>
#include <string.h>
#include <type_traits>

// Protect the transient copy of Persist only. Never include a CRC in a
// POINT, a tracking file or NVS. Both checksum passes read ordinary RAM.
namespace rtcsnapshot {
template <class State, size_t N, class Crc>
inline void save(const State& live, uint8_t (&rtc)[N], uint32_t& check, Crc crc) {
  static_assert(std::is_trivially_copyable<State>::value && sizeof(State)==N, "RTC layout");
  const auto tag = crc(0, reinterpret_cast<const uint8_t*>(&live), N);
  memcpy(rtc, &live, N);
  check = tag;
}

// The destination is scratch until validation succeeds. Do not inspect
// a copied bool, object or queue element if the bytes failed validation.
template <class State, size_t N, class Crc>
inline bool load(State& live, const uint8_t (&rtc)[N], uint32_t check, Crc crc, uint32_t magic) {
  static_assert(std::is_trivially_copyable<State>::value && sizeof(State)==N, "RTC layout");
  static_assert(sizeof(live.campBuf)/sizeof(live.campBuf[0]) ==
                sizeof(live.campCsv)/sizeof(live.campCsv[0]), "camp arrays must match");
  memcpy(&live, rtc, N);
  return crc(0, reinterpret_cast<const uint8_t*>(&live), N)==check &&
         live.magic==magic && live.campN <= sizeof(live.campBuf)/sizeof(live.campBuf[0]);
}
}  // namespace rtcsnapshot
