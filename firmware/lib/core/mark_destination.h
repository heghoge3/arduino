#pragma once

#include "hike_navigation.h"

namespace marks {

// UI-only snapshot, never persisted as a target or restored from a bookmark.
struct Destination {
  uint16_t id = 0;
  navigation::Coordinate position{};
};

constexpr uint32_t SEARCH_LIMIT = 32;

// Search only the most recent verified records. Do not silently jump over
// corrupted history or treat the MARK (0,0) sentinel as a destination.
template<class Read>
Destination recentDestination(uint32_t count, Read read) {
  Destination result{};
  if (count > UINT16_MAX) return result;
  uint32_t previous = uint32_t(UINT16_MAX) + 1;
  for (uint32_t n = 0; n < count && n < SEARCH_LIMIT; ++n) {
    const uint32_t index = count - 1 - n;
    proto::Mark mark{};
    if (!read(index, mark) || mark.id <= index || mark.id >= previous || mark.type > 6)
      return result;
    previous = mark.id;
    if (!mark.lat7 && !mark.lon7) continue;
    const navigation::Coordinate pos{mark.lat7, mark.lon7};
    if (!pos.valid()) return result;
    result.id = mark.id;
    result.position = pos;
    break;
  }
  return result;
}
}  // namespace marks
