// Закат и восход офлайн (алгоритм NOAA, около минуты в средних широтах) — для экрана устройства.
// Тот же расчёт, что в приложении (astro/SunCalc.kt).
#pragma once
#include <stdint.h>

namespace sun {

// Время события в UTC (Unix-с). dayUtc задаёт номинальную дату солнечного полудня.
// Само событие может попасть на соседние календарные сутки UTC.
// rising — восход, иначе заход. altitudeDeg: −0,833 закат, −6 конец гражданских сумерек.
// false — события нет, вход некорректен или результат вне диапазона Unix-с устройства.
bool event(uint32_t dayUtc, double lat, double lon, double altitudeDeg, bool rising, uint32_t& out);

inline bool sunset(uint32_t dayUtc, double lat, double lon, uint32_t& out) {
  return event(dayUtc, lat, lon, -0.833, false, out);
}

}  // namespace sun
