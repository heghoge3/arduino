#pragma once
#include <stdint.h>

// Single master, synchronous clients. Only the main loop can reopen a
// quarantined bus. A normal address NACK (optional/absent chip) is local.
namespace i2chealth {
enum class Fault : uint8_t { None, Lines, Timeout, Driver, SlowError, NoReply };
struct Failure {
  Fault cause;
  uint16_t address;
  uint8_t low;  // SDA=1, SCL=2
  uint32_t elapsed;
};

class Guard {
  Failure first_{};
  uint32_t failedAt_ = 0, retryMs_ = 0, openedAt_ = 0;
  uint8_t failures_ = 0;
 public:
  bool blocked() const { return first_.cause != Fault::None; }
  Failure reason() const { return first_; }
  uint32_t retryMs() const { return retryMs_; }
  bool due(uint32_t now) const { return blocked() && now - failedAt_ >= retryMs_; }
  void fail(uint32_t now, Failure failure) {
    if (blocked()) return;
    if (now - openedAt_ >= 30000u) failures_ = 0;
    first_ = failure;
    failedAt_ = now;
    retryMs_ = 500u << failures_;  // 0.5, 1, 2, 4, 8, 16, 16 ... seconds
    if (failures_ < 5) ++failures_;
  }
  void startProbe(uint32_t now) {
    first_ = {};
    openedAt_ = now;
  }
};

// Always release both open drains, including after clock stretching. No
// clocks against held SCL, no STOP if the target has not released SDA.
template<class Pins> bool clear(Pins& pins) {
  pins.sdaLow(false);
  pins.sclLow(false);
  auto raised = [&]() {
    for (unsigned i=0; i<10; ++i) {
      pins.waitUs(5);
      if (pins.scl()) return true;
    }
    return false;
  };
  if (!raised()) return false;
  if (pins.sda()) return true;
  for (unsigned i=0; i<9 && !pins.sda(); ++i) {
    pins.sclLow(true);
    pins.waitUs(5);
    pins.sclLow(false);
    if (!raised()) return false;
  }
  if (!pins.sda()) return false;
  // STOP: take SDA low with SCL low, then let SCL rise before SDA.
  pins.sclLow(true);
  pins.waitUs(5);
  pins.sdaLow(true);
  pins.waitUs(5);
  pins.sclLow(false);
  const bool high = raised();
  pins.sdaLow(false);
  pins.waitUs(5);
  return high && pins.scl() && pins.sda();
}

// Applied inside Wire, after assembling a combined transfer and before
// entering the ESP-IDF driver. Neither a blocked read nor a failed one
// may deliver bytes left over from an earlier request.
template<class Adapter, class Operation>
int transfer(Guard& guard, Adapter& io, uint16_t addr, Operation run) {
  if (guard.blocked()) return io.timeout();
  auto low = io.linesLow();
  if (low) {
    io.settle();
    low = io.linesLow();
    if (low) {
      guard.fail(io.now(), {Fault::Lines,addr,low,0});
      return io.timeout();
    }
  }
  const uint32_t start = io.now();
  const int result = run();
  if (result != 0) {
    const uint32_t end = io.now();
    const Fault why = result == io.timeout() ? Fault::Timeout :
        io.driverError(result) ? Fault::Driver :
        end-start >= 45 ? Fault::SlowError : Fault::None;
    if (why != Fault::None) guard.fail(end, {why,addr,io.linesLow(),end-start});
  }
  return result;
}
}  // namespace i2chealth
