#pragma once

#include <cmath>
#include <cstdint>

namespace pressure {

// Only the latest timestamp is absolute, so correcting the RTC never changes
// the measured intervals. No timer wakes or writes just to maintain a trend.
class History {
 public:
  float observe(uint32_t now, float hpa, uint32_t& lastAt) {
    if (!(hpa >= 300.0f && hpa <= 1100.0f)) return NAN;
    uint32_t age = now - lastAt;
    if (count_ > Capacity || age > WindowS) count_ = 0;
    if (!count_ || age >= PeriodS) {
      if (count_ < Capacity) ++count_;
      for (int i = count_ - 1; i > 0; --i) {
        values_[i] = values_[i - 1];
        if (i > 1) intervals_[i - 1] = intervals_[i - 2];
      }
      if (count_ > 1) intervals_[0] = uint16_t(age);
      values_[0] = hpa;
      lastAt = now;
      age = 0;
    }
    // A 10-minute camp cadence can give 20-minute intervals between
    // retained samples. Use the actual time, never their ordinal number.
    for (unsigned i = 1; i < count_; ++i) {
      const uint32_t span = intervals_[i - 1];
      if (age + span == WindowS) return hpa - values_[i];
      if (age + span > WindowS) {
        if (span > 2 * PeriodS) return NAN;  // no estimate across a long outage
        const float fraction = float(WindowS - age) / span;
        return hpa - (values_[i - 1] + fraction * (values_[i] - values_[i - 1]));
      }
      age += span;
    }
    return NAN;
  }

 private:
  static constexpr uint32_t PeriodS = 15 * 60;
  static constexpr uint32_t WindowS = 3 * 60 * 60;
  static constexpr unsigned Capacity = 1 + WindowS / PeriodS;
  float values_[Capacity] = {};
  uint16_t intervals_[Capacity - 1] = {};
  uint8_t count_ = 0;
};

}  // namespace pressure
