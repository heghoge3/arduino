#pragma once

#include <cmath>
#include <stdint.h>

namespace battery {

// Voltage curve for a resting cell. While charging this is only an upper
// target. The load-side shunt cannot measure current into the battery.
inline uint8_t restPercent(float v) {
  static const float V[] = {3.30f, 3.50f, 3.62f, 3.68f, 3.72f, 3.75f, 3.79f, 3.84f, 3.90f, 3.97f, 4.05f, 4.15f};
  static const uint8_t P[] = {0, 5, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
  if (!std::isfinite(v) || v <= V[0]) return 0;
  for (int i = 1; i < 12; i++) {
    if (v <= V[i]) return P[i - 1] + (uint8_t)((v - V[i - 1]) / (V[i] - V[i - 1]) * (P[i] - P[i - 1]));
  }
  return 100;
}

// Retained in RTC memory across deep sleep. Accumulate only
// intervals bracketed by two higher readings. No credit for time at rest
// before plugging in, a missing sample, a pause or a clock discontinuity.
class Level {
 public:
  void interrupt() { previous_ = Unknown; riseS_ = 0; }

  uint8_t observe(uint8_t raw, uint32_t nowS, uint32_t stepS) {
    if (estimate_ == Unknown) estimate_ = raw;
    if (raw <= estimate_) {
      riseS_ = 0;
      // Apply drops immediately, even if the cable is plugged back in on
      // the very next sample. Report zero at once, but do not anchor to
      // one isolated zero that would take hours to recover from.
      if (raw != 0 || previous_ == 0) estimate_ = raw;
    } else if (previous_ != Unknown && previous_ > estimate_ && nowS >= lastS_) {
      const uint32_t dt = nowS - lastS_;
      // Long sleeps must not produce a multi-point jump on wake.
      riseS_ += dt > stepS ? stepS : dt;
      if (riseS_ >= stepS) {
        ++estimate_;
        riseS_ -= stepS;
        if (estimate_ == raw) riseS_ = 0;
      }
    } else {
      riseS_ = 0;
    }
    lastS_ = nowS;
    previous_ = raw;
    return raw < estimate_ ? raw : estimate_;
  }

 private:
  static constexpr uint8_t Unknown = 255;
  uint8_t estimate_ = Unknown, previous_ = Unknown;
  uint32_t lastS_ = 0, riseS_ = 0;
};

// Weighted estimate from awake measurements with the radio off. The nominal
// current has one minute of weight until measurements take over.
class DischargeAverage {
 public:
  void observe(float milliamps, uint32_t elapsedMs, bool autonomous) {
    if (!autonomous || !std::isfinite(milliamps) || milliamps < 1.0f ||
        elapsedMs == 0 || elapsedMs > 5000) return;
    observedMs_ = std::fmin(observedMs_ + elapsedMs, 30.0f * 60.0f * 1000.0f);
    averageMa_ += (milliamps - averageMa_) * elapsedMs / observedMs_;
  }

  float averageMa() const { return averageMa_; }
  float hoursLeft(uint8_t percent, uint32_t capacityMah) const {
    return capacityMah * percent / 100.0f / averageMa_;
  }

 private:
  float observedMs_ = 60.0f * 1000.0f;
  float averageMa_ = 30.0f;
};

}  // namespace battery
