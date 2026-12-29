#pragma once
#include <stdint.h>

namespace sleep_power {

// The main loop may run every 2 ms. If the INA219 stops acknowledging
// normal-mode configuration, leave the bus available for other sensors.
class InaRestore {
 public:
  static constexpr uint32_t RetryMs = 250;

  void reset() { waiting_ = false; }

  template <class Sensor>
  bool apply(Sensor& sensor, uint32_t ms) {
    if (waiting_ && uint32_t(ms - lastAttempt_) < RetryMs) return false;
    sensor.setCalibration_16V_400mA();
    waiting_ = !sensor.success();
    if (waiting_) lastAttempt_ = ms;
    return !waiting_;
  }

 private:
  uint32_t lastAttempt_ = 0;
  bool waiting_ = false;
};

}  // namespace sleep_power
