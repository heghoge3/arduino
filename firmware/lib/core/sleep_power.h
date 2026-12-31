#pragma once

#include <cmath>
#include <stdint.h>

namespace sleep_power {

// INA219, same R100 shunt and range as setCalibration_16V_400mA.
// 16 V, +/-40 mV, 12-bit bus, 128 shunt samples, triggered shunt + bus.
// The ADC stops after one conversion (~69 ms). The result survives until
// the next configuration write, so it must be read before ina.begin().
constexpr uint16_t Config = (3u << 7) | (15u << 3) | 3u;
constexpr uint32_t MaxMs = 3600000;

inline float estimateMa(uint16_t config, uint16_t bus, uint16_t shunt) {
  // CNVR must be set, OVF clear. A reset, truncated read, floating input,
  // negative current, zero and full-scale clipping are not sleep samples.
  const uint32_t mv = (bus >> 3) * 4u;
  if (config != Config || (bus & 7) != 2 || mv < 2000 || mv > 4500 ||
      !shunt || shunt >= 4000) return NAN;
  return shunt * 0.1f;  // 10 uV per count / 0.1 ohm
}

struct BeforeSleep {
  uint32_t awakeMs;
  bool trigger;
};

// A short BLE restart still ends an awake interval. Account for its
// fraction of a tick, but never start a ~69 ms conversion for a 30 ms nap.
inline BeforeSleep beforeSleep(bool eligible, bool parkRadio, uint32_t sinceTickMs) {
  return {eligible && sinceTickMs < 1000 ? sinceTickMs : 0u, eligible && !parkRadio};
}

// RTC time is independent of GNSS/phone adjustments. A button can truncate
// the interval. Never count wake-up and boot latency beyond the requested nap.
struct Cycle {
  uint64_t startUs = 0;
  uint32_t plannedMs = 0;
  bool armed = false;

  // Logs follow real time, including the short radio reset and the boot
  // delay. Only the energy estimate caps this at the scheduled interval.
  uint64_t logElapsedUs(uint64_t bootUs, bool parked) const {
    if (!startUs || bootUs <= startUs || plannedMs > MaxMs || (!plannedMs && !parked)) return 0;
    const uint64_t us = bootUs - startUs;
    // Keep the existing millisecond validity window, including its last tick.
    return us >= uint64_t(plannedMs + 10001u) * 1000 ? 0u : us;
  }

  uint32_t logElapsedMs(uint64_t bootUs, bool parked) const {
    return uint32_t(logElapsedUs(bootUs, parked) / 1000);
  }

  uint32_t elapsedMs(uint64_t bootUs) const {
    const uint32_t ms = logElapsedMs(bootUs, false);
    return ms < plannedMs ? ms : plannedMs;
  }

  bool sampleReady(uint32_t ms, bool timerWake) const {
    // Very early external wakes can overlap the conversion and the bootloader.
    return armed && ms >= (timerWake ? 100u : 1000u) && ms <= plannedMs;
  }
};

}  // namespace sleep_power
