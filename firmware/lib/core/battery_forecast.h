#pragma once

#include <cmath>
#include <initializer_list>
#include <stdint.h>
#include "sleep_power.h"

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

// Load-side shunt. Bluetooth overlaps either activity. Missing samples,
// including failed sleep conversions, never stand for zero current.
enum class Forecast : uint8_t { Missing = 0, Learning = 1, Rising = 2, Ready = 3 };

struct RuntimeEstimate {
  Forecast state;
  float hours;
};

struct LoadMean {
  float ma = 0;
  uint32_t ms = 0;
  static constexpr uint32_t window = 1800000;
  void add(float current, uint32_t dt) {
    // One deep sleep can be longer than the entire smoothing window.
    if (dt >= window) { ms = window; ma = current; return; }
    ms = ms + dt > window ? window : ms + dt;
    ma += (current - ma) * (float(dt) / ms);
  }
  bool valid(float minimum = 1.0f) const {
    return ms == 0 ? ma == 0 : ms <= window && ma >= minimum && ma <= 3200;
  }
  uint16_t tenths() const { return ms >= 60000 ? uint16_t(lroundf(ma * 10)) : 0; }
};

// Exact layout of the previous NVS blob. Keep it readable after an OTA.
struct LegacyLoadProfile {
  uint32_t version = 1;
  LoadMean all, moving, resting, bluetooth;
};

// Only valid, measured time advances this window. A phone session, a new
// hike and a clock correction are not boundaries. Store one mean per hour,
// plus the exact integral for the hour in progress, not 86400 samples.
struct DayMean {
  static constexpr uint32_t hourMs = 3600000;
  static constexpr uint8_t hours = 24;
  double partialMaMs = 0;
  float history[hours] = {};
  uint32_t partialMs = 0;
  uint8_t count = 0, next = 0;

  void add(float ma, uint32_t dt) {
    while (dt) {
      const uint32_t remaining = hourMs - partialMs;
      const uint32_t span = dt < remaining ? dt : remaining;
      partialMaMs += double(ma) * span;
      partialMs += span;
      dt -= span;
      if (partialMs == hourMs) {
        history[next] = float(partialMaMs / hourMs);
        next = (next + 1) % hours;
        if (count < hours) ++count;
        partialMaMs = 0;
        partialMs = 0;
      }
    }
  }

  uint32_t durationMs() const {
    return count * hourMs + (count < hours ? partialMs : 0);
  }
  float averageMa() const {
    if (!durationMs()) return 0;
    double sum = partialMaMs;
    for (uint8_t i = 0; i < count; ++i) {
      // Fade out the oldest hour as the new partial hour replaces it.
      const uint32_t expired = count == hours && i == next ? partialMs : 0;
      sum += double(history[i]) * (hourMs - expired);
    }
    return float(sum / durationMs());
  }
  uint16_t tenths() const {
    return durationMs() >= 60000 ? uint16_t(lroundf(averageMa() * 10)) : 0;
  }
  bool valid() const {
    if (count > hours || next >= hours || (count < hours && next != count) ||
        partialMs >= hourMs || !std::isfinite(partialMaMs) ||
        partialMaMs < 0.1 * partialMs || partialMaMs > 3200.0 * partialMs) return false;
    for (uint8_t i = 0; i < count; ++i)
      if (!(history[i] >= 0.1f && history[i] <= 3200)) return false;
    return true;
  }
};

struct LoadProfile {
  uint32_t version = 2;
  DayMean all;
  LoadMean moving, resting, bluetooth;
};

static_assert(sizeof(LoadProfile)==144 && sizeof(LegacyLoadProfile)==36,
              "profile layout must stay compatible with 0.1.64 and 0.1.62");

class DischargeAverage {
 public:
  // Return only the charge delivered to the load in this measured interval.
  float observe(float current, uint32_t dt, bool moving, bool ble,
                float voltage, uint8_t percent) {
    measured_ = false;
    if (!std::isfinite(current) || current < 1 || current > 3200 ||
        !dt || dt > 5000 || !(voltage >= 2 && voltage <= 4.5f) || percent > 100) return 0;
    measured_ = true;
    // No CHRG input on this board. Suppress the forecast during a voltage
    // step / sustained rise without claiming to detect a charger.
    // Quantise the change at the INA219 shunt resolution (10 uV).
    // For example, 4.197 V - 4.117 V can round below 80 mV in float.
    const bool step = previousV_ > 0 && voltage > previousV_ &&
        lroundf((voltage - previousV_) * 100000.0f) >= 8000;
    if (step || restPercent(voltage) >= percent + 5)
      settleMs_ = 120000;
    else
      settleMs_ = settleMs_ > dt ? settleMs_ - dt : 0;
    previousV_ = voltage;
    addLoad(current, dt);
    (moving ? profile_.moving : profile_.resting).add(current, dt);
    if (ble) profile_.bluetooth.add(current, dt);
    if (freshMs_ < 60000) freshMs_ += dt;
    if (dirtyMs_ < 900000) dirtyMs_ += dt;
    return current * dt / 3600000.0f;
  }

  // Extrapolate a completed one-shot shunt conversion only across its own
  // deep cycle. Light sleep is already covered by the normal one-second tick.
  // Do not advance awake warm-up, voltage settling or BLE exposure in sleep.
  float observeDeep(float ma, uint32_t ms) {
    if (!std::isfinite(ma) || ma < 0.1f || ma >= 400 || ms < 100 || ms > sleep_power::MaxMs)
      return 0;
    addLoad(ma, ms);
    profile_.resting.add(ma, ms);
    if (dirtyMs_ < 900000) dirtyMs_ += ms;
    return ma * ms / 3600000.0f;
  }

  Forecast state() const {
    if (!measured_) return Forecast::Missing;
    if (settleMs_) return Forecast::Rising;
    if (freshMs_ < 60000) return Forecast::Learning;
    return Forecast::Ready;
  }
  float averageMa() const { return profile_.all.averageMa(); }
  float hoursLeft(uint8_t percent, uint32_t capacityMah) const {
    if (state() != Forecast::Ready || percent > 100 || !(forecastMa_ > 0)) return 0;
    return capacityMah * (percent / 100.0f) / forecastMa_;
  }
  // BLE reports tenths of an hour in 16 bits. A long sleep with a very
  // low load can exceed that range. LCD and phone must agree when the
  // estimate cannot be represented, without discarding the measured load.
  RuntimeEstimate runtime(uint8_t percent, uint32_t capacityMah) const {
    const float h=hoursLeft(percent,capacityMah);
    if (percent>100 || !std::isfinite(h) || h>UINT16_MAX/10.0f)
      return {Forecast::Missing,0.0f};
    return {state(),h};
  }
  const LoadProfile& profile() const { return profile_; }
  bool restore(const LoadProfile& p) {
    if (p.version != 2 || !p.all.valid() || p.all.durationMs() < 60000 ||
        !p.moving.valid() || !p.resting.valid(0.1f) || !p.bluetooth.valid()) return false;
    *this = DischargeAverage();
    profile_ = p;
    // Keep actual exposure for the daily mean, including after power-off.
    // The short mode-specific diagnostics still relearn after a restart.
    for (auto mean : {&profile_.moving, &profile_.resting, &profile_.bluetooth})
      if (mean->ms > 300000) mean->ms = 300000;
    saved_ = true;
    return true;
  }
  bool restoreLegacy(const LegacyLoadProfile& p) {
    if (p.version != 1 || !p.all.valid(0.1f) || p.all.ms < 60000) return false;
    LoadProfile migrated;
    // The old EMA represents at most 30 minutes. Never seed a fictitious day.
    migrated.all.add(p.all.ma, p.all.ms);
    migrated.moving = p.moving;
    migrated.resting = p.resting;
    migrated.bluetooth = p.bluetooth;
    return restore(migrated);
  }
  // Part of the RTC state, never part of either persistent data format.
  // Leave the original intact across timer wakes, even at explicit OFF.
  void keepStoredProfile() { protectStored_ = true; }
  bool needsSave(bool shutdown) const {
    return !protectStored_ && dirtyMs_ && profile_.all.durationMs() >= 60000 && (shutdown || !saved_ || dirtyMs_ >= 900000);
  }
  void checkpointAttempted() { dirtyMs_ = 0; saved_ = true; }

 private:
  void addLoad(float ma, uint32_t dt) {
    profile_.all.add(ma, dt);
    // Refresh the time estimate at most once per measured minute. Keep
    // charge, low-battery controls and diagnostic currents live at all times.
    sinceForecastMs_ += dt;
    if (sinceForecastMs_ >= 60000) {
      forecastMa_ = averageMa();
      sinceForecastMs_ = 0;
    }
  }
  float forecastMa_ = 0;
  uint32_t sinceForecastMs_ = 0;
  LoadProfile profile_;
  float previousV_ = 0;
  uint32_t freshMs_ = 0, settleMs_ = 0, dirtyMs_ = 0;
  bool measured_ = false, saved_ = false, protectStored_ = false;
};

}  // namespace battery
