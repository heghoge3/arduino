#pragma once

#include <math.h>
#include "sun.h"

namespace sun {

// Только для экрана. Кэш в ОЗУ, без записи в RTC, NVS или журнал.
class LocalSunset {
 public:
  uint32_t at(uint32_t now, double lat, double lon, int16_t tzMin) {
    if (!now || !(lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180) ||
        tzMin < -840 || tzMin > 840) return 0;
    constexpr int64_t day = 86400;
    const int32_t zone = tzMin * 60;
    const int32_t date = (int64_t(now) + zone + day) / day - 1;
    // Не пересчитываем на каждом кадре из-за дрожания GPS. Смещение около 100 м
    // по широте, смена местной даты или часового пояса сбрасывают кэш.
    if (date != date_ || tzMin != tz_ || fabs(lat - lat_) >= 0.001 || fabs(lon - lon_) >= 0.001) {
      date_ = date;
      tz_ = tzMin;
      lat_ = lat;
      lon_ = lon;
      first_ = last_ = 0;
      const int64_t start = date * day - zone;
      // Полдень по часам в шкале среднего солнечного времени. У линии перемены
      // дат его дата может отличаться от UTC и от гражданской даты.
      const int64_t center = start + day / 2 + int64_t(lon * 240);
      for (int i = -1; i <= 1; ++i) {
        const int64_t sample = center + i * day;
        uint32_t t;
        if (sample < 0 || sample > UINT32_MAX || !sunset(uint32_t(sample), lat, lon, t) ||
            t < start || t >= start + day) continue;
        if (!first_ || t < first_) first_ = t;
        if (t > last_) last_ = t;
      }
    }
    // В высоких широтах возможны два захода в одну местную дату.
    return now < first_ ? first_ : last_;
  }

 private:
  double lat_ = 0, lon_ = 0;
  int32_t date_ = -2;
  int16_t tz_ = 0;
  uint32_t first_ = 0, last_ = 0;
};

}  // namespace sun
