#pragma once

#include <math.h>
#include "sun.h"

namespace sun {

struct Morning {
  uint32_t rise = 0;
  uint32_t light = 0;
  bool tomorrow = false;
};

// Only queried by the LCD. Cache the first remaining sunrise for the current minute.
// A civil date can include zero or two rises near the polar circles.
class NextMorning {
 public:
  Morning at(uint32_t now, double lat, double lon, int16_t tzMin) {
    if (!now || !(lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180) ||
        tzMin < -840 || tzMin > 840) return {};
    constexpr int64_t day = 86400;
    const int32_t zone = tzMin * 60;
    const int32_t date = (int64_t(now) + zone + day) / day - 1;
    const uint32_t minute = now / 60;
    if (date == date_ && tzMin == tz_ && fabs(lat - lat_) < .001 && fabs(lon - lon_) < .001 &&
        minute >= firstMinute_ && (!cached_.rise || minute <= cached_.rise / 60)) return cached_;

    date_ = date;
    tz_ = tzMin;
    lat_ = lat;
    lon_ = lon;
    firstMinute_ = minute;
    cached_ = {};
    const int64_t start = date * day - zone;
    const int64_t center = start + day / 2 + int64_t(lon * 240);
    // Adjacent solar dates handle both sides of the date line. Inspect in increasing
    // order, including events shortly before/after midnight in the selected zone.
    for (int i = -1; i <= 2; ++i) {
      const int64_t sample = center + i * day;
      if (sample < 0 || sample > UINT32_MAX) continue;
      uint32_t rise;
      if (!event(uint32_t(sample), lat, lon, -.833, true, rise) || rise / 60 < minute ||
          rise >= start + 2 * day || rise < start) continue;
      cached_.rise = rise;
      cached_.tomorrow = rise >= start + day;
      uint32_t light;
      if (event(uint32_t(sample), lat, lon, -6.0, true, light) && light < rise &&
          light >= start + (cached_.tomorrow ? day : 0)) cached_.light = light;
      break;
    }
    return cached_;
  }

 private:
  double lat_ = 0, lon_ = 0;
  int32_t date_ = -2;
  int16_t tz_ = 0;
  uint32_t firstMinute_ = 0;
  Morning cached_{};
};

}  // namespace sun
