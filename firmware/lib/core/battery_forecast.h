#pragma once

#include <cmath>
#include <stdint.h>

namespace battery {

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

 private:
  float observedMs_ = 60.0f * 1000.0f;
  float averageMa_ = 30.0f;
};

}  // namespace battery
