#pragma once

#include <stdint.h>

namespace walking {

// Observe the live counter sent in STATUS. Never replay a boundary crossed
// by loading a track, a jump, an alarm, a disabled setting or a rewind.
class KilometerBell {
 public:
  void interrupt() { consecutive_ = false; }

  // The SD track can lag by a regular 60 s log at walking speed.
  // Skip a boundary within 100 m of a distance rebuilt after power loss.
  // Never apply this margin to ordinary sleep or a manual pause.
  void restored(uint32_t hike, double meters) {
    interrupt();
    if (!(meters >= 0 && meters < 4294967296.0)) return;
    const uint32_t m=uint32_t(meters);
    const uint32_t limit=m/1000 + (m%1000 >= 900);
    if (hike != hike_ || limit > highKm_) highKm_=limit;
    hike_=hike;
  }

  bool observe(uint32_t hike, uint32_t ms, uint32_t steps, double before, double now) {
    // Includes non-finite and out-of-range values before integer conversion.
    if (!hike || !(now >= 0 && now < 4294967296.0)) { interrupt(); return false; }
    if (hike != hike_) {
      hike_ = hike;
      highKm_ = 0;
      interrupt();
    }

    const uint32_t km = uint32_t(now) / 1000;
    const bool crossed = km > highKm_;
    if (crossed) highKm_ = km;
    // The GPS distance advances in chunks once movement exceeds max(5 m,
    // 3 * HDOP). Allow a walking stride beyond that threshold, never a leap.
    const bool continuous = consecutive_ && before == meters_ && now >= before &&
        now - before <= 18 && ms != lastMs_ && ms - lastMs_ <= 3000 &&
        steps >= lastSteps_ && steps - lastSteps_ <= 8 && ms - stepMs_ <= 3000;
    const bool walking = continuous && lastSteps_ != startSteps_ && steps - startSteps_ >= 6;
    if (!continuous) startSteps_ = steps;
    if (!continuous || steps != lastSteps_) stepMs_ = ms;
    consecutive_ = true;
    lastSteps_ = steps;
    lastMs_ = ms;
    meters_ = now;
    return crossed && walking && ms - stepMs_ <= 1500;
  }

 private:
  double meters_ = 0;
  uint32_t hike_ = 0, highKm_ = 0;
  uint32_t startSteps_ = 0, lastSteps_ = 0, stepMs_ = 0, lastMs_ = 0;
  bool consecutive_ = false;
};

} // namespace walking
