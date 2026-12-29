#pragma once
#include <stddef.h>

struct Preferences {
  static bool trusted, writable;
  static unsigned writes;
  bool begin(const char*,bool) { return true; }
  bool getBool(const char*,bool) const { return trusted; }
  size_t putBool(const char*,bool value) {
    if (!writable) return 0;
    ++writes;
    trusted=value;
    return 1;
  }
};
