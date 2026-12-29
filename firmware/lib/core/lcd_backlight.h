#pragma once
#include <stdint.h>

namespace lcdbacklight {

// AO3401 high-side LCD supply switch: gate LOW = ON, gate HIGH = OFF (3.3 V source).
constexpr bool levelFor(bool on) { return !on; }
// Output accepts logical ON/OFF, never LCD power itself.
// prepareOff must preload HIGH before enabling output, including while RTC-held.
template<class Output> class Driver {
 public:
  explicit Driver(Output& output) : output_(output) {}
  bool begin() {
    ready_ = false;
    on_ = false;
    held_ = false;
    if (!output_.prepareOff() || !output_.releaseHold()) return fail();
    ready_ = true;
    return true;
  }
  bool set(bool on) {
    if (!ready_) return false;
    if (held_) {
      if (!on) return true; // Keep OFF retained until a deliberate wake.
      if (!output_.prepareOff() || !output_.releaseHold()) return fail();
      held_ = false;
    }
    if (on != on_) {
      if (!output_.write(on)) return fail();
      if (on) enabledAt_ = output_.now();
      on_ = on;
    }
    return true;
  }
  bool sleep() {
    if (!ready_ || !set(false)) return false;
    // The RTC latch persists between naps until set(true) releases it.
    if (held_) return true;
    if (!output_.holdOff()) return fail();
    held_ = true;
    return true;
  }
  bool on() const { return on_; }
  uint32_t settleRemainingMs(uint32_t interval) const {
    if (!on_) return 0;
    const uint32_t elapsed = output_.now() - enabledAt_;
    return elapsed < interval ? interval - elapsed : 0;
  }
 private:
  bool fail() {
    output_.write(false); // Best effort; gate-to-source pull-up is still required.
    ready_ = on_ = false;
    return false;
  }
  Output& output_;
  uint32_t enabledAt_ = 0;
  bool ready_ = false, on_ = false, held_ = false;
};

}  // namespace lcdbacklight
