#include "sun.h"

#include <math.h>

namespace sun {

namespace {

constexpr double RAD = M_PI / 180.0;

double geomMeanLong(double t) {
  double l0 = fmod(280.46646 + t * (36000.76983 + t * 0.0003032), 360.0);
  return l0 < 0 ? l0 + 360.0 : l0;
}
double geomMeanAnomaly(double t) { return 357.52911 + t * (35999.05029 - 0.0001537 * t); }
double eccentricity(double t) { return 0.016708634 - t * (0.000042037 + 0.0000001267 * t); }

double eqOfCenter(double t) {
  double m = geomMeanAnomaly(t) * RAD;
  return sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * m) * (0.019993 - 0.000101 * t) +
         sin(3 * m) * 0.000289;
}

double obliquity(double t) {
  double sec = 21.448 - t * (46.8150 + t * (0.00059 - t * 0.001813));
  double e0 = 23.0 + (26.0 + sec / 60.0) / 60.0;
  return e0 + 0.00256 * cos((125.04 - 1934.136 * t) * RAD);
}

double declination(double t) {
  double lambda = geomMeanLong(t) + eqOfCenter(t) - 0.00569 - 0.00478 * sin((125.04 - 1934.136 * t) * RAD);
  return asin(sin(obliquity(t) * RAD) * sin(lambda * RAD)) / RAD;
}

double equationOfTime(double t) {
  double eps = obliquity(t) * RAD, l0 = geomMeanLong(t) * RAD, e = eccentricity(t), m = geomMeanAnomaly(t) * RAD;
  double y = tan(eps / 2);
  y *= y;
  double eq = y * sin(2 * l0) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * l0) - 0.5 * y * y * sin(4 * l0) -
              1.25 * e * e * sin(2 * m);
  return eq / RAD * 4.0;
}

// При переходе через полярный круг высота в полдень не определяет, будет ли закат
// через 12 часов. Проверяем фактическую высоту на границах солнечных полусуток.
bool crossing(double jd0, double lat, double lon, double target, bool rising, double& minutes) {
  const auto century = [=](double m) { return (jd0 + m / 1440.0 - 2451545.0) / 36525.0; };
  const auto transit = [=](double local) {
    const double m = local - 4.0 * lon;
    return m - equationOfTime(century(m));
  };
  const double sn = sin(lat * RAD), cs = cos(lat * RAD);
  const auto above = [=](double m) {
    const double t = century(m), decl = declination(t) * RAD;
    const double ha = ((m + equationOfTime(t)) / 4.0 + lon - 180.0) * RAD;
    return sn * sin(decl) + cs * cos(decl) * cos(ha) >= target;
  };
  // У самого полюса сезонное изменение может превысить суточное.
  const bool pole = fabs(lat) > 89.0;
  const double start = transit(pole || rising ? 0.0 : 720.0);
  const double end = transit(pole || !rising ? 1440.0 : 720.0);
  const int parts = pole ? 24 : 1;
  double lo = start;
  bool prev = above(lo);
  for (int i = 1; i <= parts; ++i) {
    double hi = start + (end - start) * i / parts;
    const bool next = above(hi);
    if (next != prev && next == rising) {
      for (int n = 0; n < 16; ++n) {
        const double mid = (lo + hi) * 0.5;
        if (above(mid) == rising) hi = mid;
        else lo = mid;
      }
      minutes = (lo + hi) * 0.5;
      return true;
    }
    prev = next;
    lo = hi;
  }
  return false;
}

}  // namespace

bool event(uint32_t dayUtc, double lat, double lon, double altitudeDeg, bool rising, uint32_t& out) {
  if (!(lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180 &&
        altitudeDeg >= -90 && altitudeDeg <= 90)) return false;
  const uint32_t dayStart = dayUtc - dayUtc % 86400;
  const double jd0 = dayStart / 86400.0 + 2440587.5;
  const double target = sin(altitudeDeg * RAD), sn = sin(lat * RAD), cs = cos(lat * RAD);
  double minutes = 720.0 - 4.0 * lon;
  for (int i = 0; i < 3; i++) {
    const double t = (jd0 + minutes / 1440.0 - 2451545.0) / 36525.0;
    const double decl = declination(t) * RAD;
    const double delta = target - sn * sin(decl), range = cs * cos(decl);
    // Вне суточного диапазона с запасом на сдвиг склонения за сутки (< 0,5°).
    if (fabs(delta) > range + 0.01) return false;
    if (fabs(delta) >= 0.95 * range || fabs(lat) > 85.0) {
      if (!crossing(jd0, lat, lon, target, rising, minutes)) return false;
      break;
    }
    const double ha = acos(delta / range) / RAD;
    minutes = 720.0 - 4.0 * (lon + (rising ? ha : -ha)) - equationOfTime(t);
  }
  // Как на телефоне, показываем минуту, в которую попало событие. Для восхода
  // на предыдущих сутках UTC смещение отрицательно, поэтому нужен floor.
  const int64_t seconds = int64_t(dayStart) + int64_t(floor(minutes * 60.0));
  if (seconds < 0 || seconds > UINT32_MAX) return false;
  out = uint32_t(seconds);
  return true;
}

}  // namespace sun
