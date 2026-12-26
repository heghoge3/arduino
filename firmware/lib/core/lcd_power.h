#pragma once
#include <stdint.h>

namespace lcdpower {
enum class State : uint8_t { Idle, Settling, Ready, GateFailed, NoAddress, InitFailed };

// One continuous supply interval, at most two address checks per UI wake.
// Polling, drawing and the boot splash share the same pending attempt.
template<class Backend> class Controller {
 public:
  Controller(Backend& b, uint32_t retryMs) : b_(b), retryMs_(retryMs) {}
  State state() const { return state_; }
  uint8_t attempts() const { return attempts_; }

  bool probeDue() const {
    if (state_ == State::Settling) return b_.settled();
    return state_ == State::NoAddress && attempts_ == 1 &&
           uint32_t(b_.now() - missedAt_) >= retryMs_;
  }

  bool ensureOn() {
    if (state_ == State::Ready && b_.powered()) return true;
    if (state_ == State::GateFailed || state_ == State::InitFailed) return false;
    if (state_ == State::Idle || !b_.powered()) {
      attempts_ = 0;
      if (!b_.powered() && !b_.powerOn()) return fail(State::GateFailed);
      state_ = State::Settling;
    }
    if (!probeDue()) return false;

    ++attempts_;
    const uint8_t address = b_.probe();
    if (address != 0x3e && address != 0x3f) {
      // Neither address or both: never send controller commands to a guess.
      missedAt_ = b_.now();
      state_ = State::NoAddress;
      return false;
    }
    if (!b_.initialize(address)) return fail(State::InitFailed);
    state_ = State::Ready;
    return true;
  }

  // A missing LCD must remain measurable even after the UI timer expires.
  // A real shutdown (OFF, deep sleep) always wins over this exception.
  void idle() {
    if (state_ == State::NoAddress) state_ = State::Idle;
    else off();
  }
  void off() { state_ = State::Idle; b_.powerOff(); }

 private:
  bool fail(State state) {
    state_ = state;
    b_.powerOff();
    return false;
  }
  Backend& b_;
  const uint32_t retryMs_;
  uint32_t missedAt_ = 0;
  uint8_t attempts_ = 0;
  State state_ = State::Idle;
};
}
