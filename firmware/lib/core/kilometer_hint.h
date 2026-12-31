#pragma once
#include <stdint.h>

namespace walking {
// Only the final approach replaces the mountain on the path page.
// STATUS and the optional bell both truncate to the last complete metre.
// The 128px screen has room for up to 999 km. Pixel coverage is tested with U8g2.
struct KilometerHint {
  uint16_t km;
  uint16_t left;
};

inline KilometerHint approaching(double distance, bool walking) {
  if (!walking || !(distance >= 0 && distance < 999000.0)) return {};
  const uint32_t metres = uint32_t(distance);
  const uint32_t left = 1000 - metres % 1000;
  if (left > 300) return {};
  return {uint16_t(metres / 1000 + 1),uint16_t(left)};
}
}
