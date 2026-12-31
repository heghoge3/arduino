#pragma once
#include <cmath>
#include <cstdio>
#include <cstddef>

namespace battery {

// Last field of the 128x64 power page. A current value of 3200 mA
// leaves 51 pixels for the estimate, including the approximation sign.
inline void timeLabel(char* text, size_t size, float hours) {
  if (!std::isfinite(hours) || hours < 0 || hours > 6553.5f) {
    std::snprintf(text,size,"-- ч");
  } else if (hours == 0) {
    std::snprintf(text,size,"Заряд!");
  } else if (hours * 60 < 1) {
    std::snprintf(text,size,"<1 мин");
  } else if (hours < 1 && lroundf(hours * 60) < 60) {
    std::snprintf(text,size,"~%u мин",unsigned(lroundf(hours * 60)));
  } else {
    // Match the rounded tenths sent over BLE when displaying whole hours.
    const unsigned h=(unsigned(lroundf(hours*10))+5)/10;
    if (h < 24) std::snprintf(text,size,"~%u ч",h);
    else if (h%24) std::snprintf(text,size,"~%uд %uч",h/24,h%24);
    else std::snprintf(text,size,"~%u д",h/24);
  }
}

}  // namespace battery
