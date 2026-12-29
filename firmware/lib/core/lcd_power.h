#pragma once
#include <stdint.h>

namespace lcdpower {
enum class State : uint8_t { Idle, Settling, Ready, GateFailed, NoAddress, InitFailed, SoftReady, TxFailed };

// One continuous supply interval, at most two address checks per UI wake.
// Polling, drawing and the boot splash share the same pending attempt.
template<class Backend> class Controller {
 public:
  Controller(Backend& b, uint32_t retryMs) : b_(b), retryMs_(retryMs) {}
  State state() const { return state_; }
  uint8_t attempts() const { return attempts_; }

  bool failed() const {
    return state_ == State::GateFailed || state_ == State::InitFailed ||
           state_ == State::TxFailed || (state_ == State::NoAddress && attempts_ >= 2);
  }

  bool probeDue() const {
    if (state_ == State::Settling) return b_.settled();
    return state_ == State::NoAddress && attempts_ == 1 &&
           uint32_t(b_.now() - missedAt_) >= retryMs_;
  }

  bool ensureOn() {
    if ((state_ == State::Ready || state_ == State::SoftReady) && b_.powered()) return true;
    if (state_ == State::GateFailed || state_ == State::InitFailed || state_ == State::TxFailed) return false;
    if (state_ == State::Idle || !b_.powered()) {
      attempts_ = 0;
      if (!b_.powered() && !b_.powerOn()) return fail(State::GateFailed);
      state_ = State::Settling;
    }
    if (!probeDue()) return false;

    ++attempts_;
    const uint8_t address = b_.probe();
    if (address != 0x3e && address != 0x3f) {
      // A timeout, an ambiguous ACK pair or an interrupted probe rules out
      // the write-only path for this entire wake.
      // Owner verified GM12864-59N on this board without ACK. Start on
      // the first clean NACK pair, immediately after the supply settles.
      if (attempts_ == 1 && b_.nacksOnly()) {
        if (!b_.initializeSoft()) return fail(State::TxFailed);
        state_ = State::SoftReady;
        return true;
      }
      missedAt_ = b_.now();
      state_ = State::NoAddress;
      return false;
    }
    if (!b_.initialize(address)) return fail(State::InitFailed);
    state_ = State::Ready;
    return true;
  }

  void txFailed() { fail(State::TxFailed); }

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
