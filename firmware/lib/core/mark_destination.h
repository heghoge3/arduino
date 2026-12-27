#pragma once

#include "hike_navigation.h"
#include <string.h>

namespace marks {

enum class Landmark : uint8_t { Other, Water, Camp, Fork, View, Risk };

// Android sends the preset as TEXT, with an optional " · " separator.
// Do not infer a category from arbitrary substrings or render personal notes.
inline Landmark landmark(const proto::Mark& mark) {
  if (mark.type != 6 || mark.textLen > proto::MAX_TEXT) return Landmark::Other;
  const auto matches=[&](const char* label) {
    const size_t n=strlen(label);
    const char separator[]=" · ";
    return mark.textLen >= n && !memcmp(mark.text,label,n) &&
        (mark.textLen==n || (mark.textLen>n+sizeof(separator)-1 &&
         !memcmp(mark.text+n,separator,sizeof(separator)-1)));
  };
  if (matches("Вода")) return Landmark::Water;
  if (matches("Лагерь")) return Landmark::Camp;
  if (matches("Развилка")) return Landmark::Fork;
  if (matches("Вид")) return Landmark::View;
  if (matches("Риск")) return Landmark::Risk;
  return Landmark::Other;
}

// UI-only snapshot, never persisted as a target or restored from a bookmark.
struct Destination {
  uint16_t id = 0;
  navigation::Coordinate position{};
  Landmark kind = Landmark::Other;
};

constexpr uint32_t SEARCH_LIMIT = 32;

// One immutable batch per visit. Advancing happens entirely in RAM, even
// if a subsequent MARK arrives over BLE or the SD card goes away.
struct Recent {
  static constexpr uint8_t capacity = 3;
  Destination entries[capacity]{};
  const Destination& current() const { return entries[cursor]; }
  const Destination* next() const {
    return cursor+1 < capacity && entries[cursor+1].id ? &entries[cursor+1] : nullptr;
  }
  uint16_t nextId() const { return next() ? next()->id : 0; }
  bool advance() {
    if (!nextId()) return false;
    ++cursor;
    return true;
  }
 private:
  uint8_t cursor = 0;
};

// Search only the most recent verified records. Do not silently jump over
// corrupted history or treat the MARK (0,0) sentinel as a destination.
template<class Read>
Recent recentDestinations(uint32_t count, Read read) {
  Recent result{};
  uint8_t found = 0;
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
    auto& point = result.entries[found++];
    point.id = mark.id;
    point.position = pos;
    point.kind = landmark(mark);
    if (found == Recent::capacity) break;
  }
  return result;
}
}  // namespace marks
