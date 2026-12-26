#pragma once
#include "mpu_identity.h"

namespace mpu {

struct Axes {
  int16_t x, y, z;
  bool operator!=(const Axes& b) const { return x != b.x || y != b.y || z != b.z; }
  bool valid() const {
    return (x || y || z) && !(x == -1 && y == -1 && z == -1);
  }
  float normSquared(float scale) const {
    return (float(x)*x + float(y)*y + float(z)*z) / (scale*scale);
  }
};

// 0x72 is not a documented MPU6050 identity. The assembled GY-521 on 0x69
// may use the same data registers. Never enable gyro, temperature or MOT
// based on this check. Leave full-scale settings as found on the board.
class Accel72 {
 public:
  bool ready() const { return ready_; }
  const char* result() const { return result_; }
  float scale() const { return scale_; }
  uint8_t power() const { return power_; }
  uint8_t config() const { return config_; }
  uint8_t plausible() const { return plausible_; }
  bool sampled() const { return sampled_; }
  const Axes& lastSample() const { return last_; }

  // While counting steps, timer-only wakeups would miss the transition
  // from a stationary camp to walking. Keep the existing low-power override.
  bool needsPolling(bool recording, bool lowPower) const {
    return ready_ && recording && !lowPower;
  }

  template<class Bus> bool begin(Bus& bus, const Identity& id) {
    *this = Accel72{};
    if (!id.candidate72()) return false;
    uint8_t standby;
    if (!bus.reg(0x6b, power_) || !bus.reg(0x6c, standby) || !bus.reg(0x1c, config_))
      return fail("READ_CONFIG");
    // Reject reset, cycle, reserved/invalid clock selections, disabled
    // accelerometer axes, self-test or an unexpected high-pass filter.
    if ((power_ & 0xb0) || (power_ & 7) > 5 || (standby & 0xf8) || (config_ & 0xe7))
      return fail("MAP");
    scale_ = float(16384 >> (config_ >> 3));
    const uint8_t awake = power_ & ~0x40;
    if (power_ != awake) {
      if (!bus.setPower(awake)) return fail("WAKE_WRITE");
      bus.waitMs(50);
    }
    uint8_t value;
    if (!bus.reg(0x6b, value) || value != awake ||
        !bus.reg(IdentityRegister, value) || value != 0x72 ||
        !bus.reg(0x1c, value) || value != config_) return reject(bus, "READBACK");

    Axes first{};
    bool changed = false;
    for (unsigned i = 0; i < 6; ++i) {
      if (i) bus.waitMs(12);
      Axes a;
      if (!bus.axes(a)) return reject(bus, "READ_AXES");
      last_ = a;
      sampled_ = true;
      if (!a.valid()) continue;
      const float g2 = a.normSquared(scale_);
      if (g2 < 0.70f*0.70f || g2 > 1.35f*1.35f) continue;
      if (!plausible_) first = a;
      else if (a != first) changed = true;
      ++plausible_;
    }
    if (plausible_ < 4) return reject(bus, "GRAVITY");
    if (!changed) return reject(bus, "FROZEN");
    result_ = "OK";
    ready_ = true;
    return true;
  }

  template<class Bus> bool recheck(Bus& bus) {
    uint8_t cfg, power;
    if (ready_ && bus.reg(0x1c, cfg) && cfg == config_ &&
        bus.reg(0x6b, power) && power == (power_ & ~0x40) &&
        bus.axes(last_) && last_.valid()) return true;
    result_ = "RECHECK";
    stop(bus);
    return false;
  }

  template<class Bus> void stop(Bus& bus) {
    if (ready_ && !restore(bus)) result_ = "RESTORE";
    ready_ = false;
  }

 private:
  bool fail(const char* why) { result_ = why; return false; }
  template<class Bus> bool restore(Bus& bus) {
    if (!(power_ & 0x40)) return true;
    uint8_t id;
    return bus.reg(IdentityRegister, id) && id == 0x72 && bus.setPower(power_);
  }
  template<class Bus> bool reject(Bus& bus, const char* why) {
    return fail(restore(bus) ? why : "RESTORE");
  }
  const char* result_ = "NOT_TESTED";
  float scale_ = 16384;
  uint8_t power_ = 0xff, config_ = 0xff, plausible_ = 0;
  Axes last_{};
  bool ready_ = false, sampled_ = false;
};
}
