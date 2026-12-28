#pragma once
#include <math.h>

namespace coordinate {
struct Dms {
  unsigned degrees, minutes, seconds, tenths;
  char hemisphere;
};

// Round once, before splitting the parts. This also handles 59'59.99".
inline bool split(double value, bool latitude, Dms& out) {
  if (!isfinite(value) || fabs(value) > (latitude ? 90.0 : 180.0)) return false;
  const unsigned units = unsigned(lround(fabs(value) * 36000));
  out.degrees = units / 36000;
  out.minutes = units / 600 % 60;
  out.seconds = units / 10 % 60;
  out.tenths = units % 10;
  out.hemisphere = latitude ? (value < 0 ? 'S' : 'N') : (value < 0 ? 'W' : 'E');
  return true;
}
struct DecimalMinutes {
  unsigned degrees, minutes, thousandths;
  char hemisphere;
};

inline bool splitMinutes(double value, bool latitude, DecimalMinutes& out) {
  if (!isfinite(value) || fabs(value) > (latitude ? 90.0 : 180.0)) return false;
  const unsigned units = unsigned(lround(fabs(value) * 60000));
  out.degrees = units / 60000;
  out.minutes = units / 1000 % 60;
  out.thousandths = units % 1000;
  out.hemisphere = latitude ? (value < 0 ? 'S' : 'N') : (value < 0 ? 'W' : 'E');
  return true;
}
} // namespace coordinate
