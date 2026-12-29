#pragma once
#include <math.h>
#include <string.h>
#include "compass.h"

namespace qmc {
constexpr uint8_t Address = 0x2c;
constexpr uint8_t ChipId = 0x80;
constexpr uint8_t Normal50Hz = 0x05;  // CTRL1: OSR 8, ODR 50 Hz, normal
constexpr uint8_t Range2G = 0x0c;     // CTRL2: ±2 gauss, set/reset enabled

enum class Result { Ok, WrongId, Io, Waiting, Overflow, Invalid, Config };

template<class Bus> bool standby(Bus& bus) {
  uint8_t value;
  if (!bus.read(0x00, &value, 1) || value != ChipId) return false;
  return bus.read(0x0a, &value, 1) && ((value & 3) == 0 ||
         (bus.write(0x0a, 0) && bus.read(0x0a, &value, 1) && !(value & 3)));
}

// Bus is bound to 0x2c. No writes, even to the mode register, before ID.
template<class Bus> Result start(Bus& bus) {
  uint8_t id, mode, range;
  if (!bus.read(0x00, &id, 1)) return Result::Io;
  if (id != ChipId) return Result::WrongId;
  if (!standby(bus) || !bus.write(0x0b, Range2G) || !bus.write(0x0a, Normal50Hz) ||
      !bus.read(0x0b, &range, 1) || !bus.read(0x0a, &mode, 1) ||
      (range & 0x0f) != Range2G || mode != Normal50Hz) {
    standby(bus);
    return Result::Config;
  }
  return Result::Ok;
}

template<class Bus> Result read(Bus& bus, float m[3]) {
  uint8_t status, data[6];
  if (!bus.read(0x09, &status, 1)) return Result::Io;
  if (!(status & 3)) return Result::Waiting;
  // Drain all six bytes even on overflow to release the previous sample.
  if (!bus.read(0x01, data, 6)) return Result::Io;
  if (status & 2) return Result::Overflow;
  for (unsigned i = 0; i < 3; ++i) {
    m[i] = int16_t(data[2*i] | (uint16_t(data[2*i+1]) << 8));
    if (fabsf(m[i]) >= 32760) return Result::Overflow;
  }
  if ((m[0] == 0 && m[1] == 0 && m[2] == 0) ||
      (m[0] == -1 && m[1] == -1 && m[2] == -1)) return Result::Invalid;
  return Result::Ok;
}

// Write the inactive slot, read it back, then switch the active key. The
// single legacy calibration remains untouched on the first successful save.
template<class Store> bool readSlot(Store& store, uint8_t slot, compass::Calibration& cal) {
  const char* key = slot == 1 ? "calA" : slot == 2 ? "calB" : "cal";
  compass::Calibration tmp{};
  if (slot > 2 || store.getBytes(key, &tmp, sizeof(tmp)) != sizeof(tmp) ||
      !compass::valid(tmp)) return false;
  cal = tmp;
  return true;
}
template<class Store> bool load(Store& store, compass::Calibration& cal) {
  const uint8_t slot=store.activeSlot();
  // An empty legacy namespace is normal. Preferences::getBytes logs
  // a missing key as an error. This probe never selects a write slot.
  return (slot!=0 || store.isKey("cal")) && readSlot(store, slot, cal);
}
template<class Store> bool save(Store& store, const compass::Calibration& cal) {
  if (!compass::valid(cal)) return false;
  const uint8_t current = store.activeSlot();
  if (current > 2) return false;
  // A retry after a lost final acknowledgement need not switch slots again.
  compass::Calibration tmp{};
  if (current && readSlot(store, current, tmp) && !memcmp(&tmp, &cal, sizeof(cal))) return true;
  const uint8_t slot = current == 1 ? 2 : 1;
  const char* key = slot == 1 ? "calA" : "calB";
  return store.putBytes(key, &cal, sizeof(cal)) == sizeof(cal) &&
         readSlot(store, slot, tmp) && !memcmp(&tmp, &cal, sizeof(cal)) &&
         store.putUChar("active", slot) == 1 && store.activeSlot() == slot;
}

enum class Mode { Idle, Preview, Calibration, Display };
enum class Check { Ready, NotActive, Timeout, Stale, More, Rotate, Level, Field };
class Session {
 public:
  void begin(Mode mode, uint32_t now);
  void stop() { mode_ = Mode::Idle; angle_ = NAN; }
  bool active() const { return mode_ != Mode::Idle; }
  bool calibrating() const { return mode_ == Mode::Calibration; }
  bool expired(uint32_t now) const {
    const uint32_t limit = calibrating() ? 180000u : mode_ == Mode::Display ? 60000u : 20000u;
    return active() && elapsed(now) >= limit;
  }
  uint32_t elapsed(uint32_t now) const { return now - started_; }
  bool stalled(uint32_t now) const { return active() && now - last_ >= 1500; }
  bool fresh(uint32_t now) const { return active() && !expired(now) && now - last_ < 300; }
  uint32_t samples() const { return recorder_.samples(); }
  uint8_t axes() const { return axes_; }
  bool level() const { return flatCount_ >= 10; }
  void invalidate();
  void add(uint32_t now, const float m[3], const float* gravity,
           const compass::Calibration& cal, float offset, bool inverted);
  Check candidate(uint32_t now, compass::Calibration& output) const;
  float angle(uint32_t now) const {
    return fresh(now) ? angle_ : NAN;
  }
 private:
  Mode mode_ = Mode::Idle;
  uint32_t started_ = 0, last_ = 0;
  uint8_t axes_ = 0, flatCount_ = 0;
  float angle_ = NAN, gravity_[3]{}, mag_[3]{};
  compass::Recorder recorder_;
};
}
