#pragma once
#include <stdint.h>

namespace lcdpower {
enum class State : uint8_t { Idle, Ready, GateFailed, NoAddress, InitFailed };

// A draw is not a wake request. After a failed wake, inhibit the 1 Hz draws
// (including the boot splash) until the UI has actually gone idle.
template<class Backend> class Controller {
 public:
  explicit Controller(Backend& b) : b_(b) {}
  State state() const { return state_; }
  bool ensureOn() {
    if (state_ == State::Ready && b_.powered()) return true;
    if (state_ != State::Idle && state_ != State::Ready) return false;
    if (!b_.powerOn()) return fail(State::GateFailed);
    b_.settle();
    uint8_t address = b_.probe();
    if (!address) {
      // Allow a slow POR with the same supply pulse. Never select an
      // ambiguous address or guess an address from another I2C module.
      b_.settle();
      address = b_.probe();
    }
    if (address != 0x3e && address != 0x3f) return fail(State::NoAddress);
    if (!b_.initialize(address)) return fail(State::InitFailed);
    state_ = State::Ready;
    return true;
  }
  void off() { state_ = State::Idle; b_.powerOff(); }
 private:
  bool fail(State state) {
    state_ = state;
    b_.powerOff();
    return false;
  }
  Backend& b_;
  State state_ = State::Idle;
};
}
