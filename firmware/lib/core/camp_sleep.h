#pragma once
#include <stdint.h>

namespace campsleep {

constexpr uint32_t SampleMs = 40;
constexpr uint32_t QuietMs = 3000;
constexpr uint32_t RadioSleepUs = 30000;

enum class Action { Awake, Deep, ParkRadio, Light };

// Bluetooth OFF only means that advertising has stopped. A brief, ordinary
// RTC wake clears an initialized controller once, never on each sample.
struct Conditions {
  bool resting, idle, recording, lowPower, hasAccel, pollOnly;
  bool safeCamp, quiet, radioStarted, radioSettled;
};

inline Action choose(const Conditions& c) {
  if (!c.resting || !c.idle) return Action::Awake;
  if (!c.recording || c.lowPower) return Action::Deep;
  // A transient failure of the 0x72 recheck must not select a long timer sleep.
  if (!c.hasAccel) return Action::Awake;
  if (!c.pollOnly) return Action::Deep;
  if (!c.safeCamp || !c.quiet) return Action::Awake;
  if (!c.radioStarted) return Action::Light;
  return c.radioSettled ? Action::ParkRadio : Action::Awake;
}

// Keep the first candidate step and its confirmation in the same run. Also
// stay awake for a change in orientation even if it doesn't produce steps.
class Motion {
 public:
  void reset() { seen_ = false; }
  void sample(uint32_t now, float x, float y, float z, bool step) {
    const float dx=x-x_, dy=y-y_, dz=z-z_;
    if (!seen_ || step || now-last_ > 200 || dx*dx+dy*dy+dz*dz > 0.06f*0.06f) {
      since_=now;
      x_=x; y_=y; z_=z;
    }
    last_=now;
    seen_=true;
  }
  bool quiet(uint32_t now) const {
    return seen_ && now-last_ < SampleMs && now-since_ >= QuietMs;
  }
 private:
  bool seen_=false;
  uint32_t since_=0, last_=0;
  float x_=0, y_=0, z_=0;
};

// Compute both deadlines again after I2C/SD work, using unsigned millis deltas.
inline uint32_t napUs(uint32_t now, uint32_t sample, uint32_t tick) {
  const uint32_t accelAge=now-sample, tickAge=now-tick;
  if (accelAge>=SampleMs || tickAge>=1000) return 0;
  const uint32_t a=SampleMs-accelAge, b=1000-tickAge;
  const uint32_t ms=a<b ? a : b;
  return ms>=6 ? (ms-2)*1000 : 0;
}

struct Stats {
  uint32_t naps, remainderUs, lightS, parks, failures;
  // Only successful light-sleep calls. An early GPIO wake counts its actual
  // duration, and time spent running after wake is never added to the request.
  uint32_t add(uint32_t requestUs, int64_t elapsedUs) {
    if (elapsedUs<=0 || !requestUs) return 0;
    ++naps;
    remainderUs+=elapsedUs>requestUs ? requestUs : uint32_t(elapsedUs);
    const uint32_t seconds=remainderUs/1000000;
    remainderUs%=1000000;
    lightS+=seconds;
    return seconds;
  }
};

} // namespace campsleep
