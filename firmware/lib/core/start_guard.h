#pragma once
#include <stdint.h>

// The value names the next operation, not a diagnosis. It must survive loss
// of VDD. RTC memory alone cannot protect a series of POWERON resets.
namespace startguard {
enum class Phase : uint8_t {
  Clear = 0, Prepare = 0x30, Bus = 0x31, Mount = 0x32, Files = 0x33, Track = 0x34, Resume = 0x35,
  Clock = 0x36, Input = 0x37, Output = 0x38,
  // R1-R7 are volatile evidence only. decode() must reject them in NVS.
  Recover = 0xa1, Window = 0xa2, Beacon = 0xa3, Reopen = 0xa4, Log = 0xa5,
  Reserve = 0xa6, Camp = 0xa7,
  Fault = 0xff
};
inline Phase decode(uint8_t raw) {
  switch (Phase(raw)) {
    case Phase::Clear: case Phase::Prepare: case Phase::Bus: case Phase::Mount: case Phase::Files:
    case Phase::Track: case Phase::Resume:
    case Phase::Clock: case Phase::Input: case Phase::Output: return Phase(raw);
    default: return Phase::Fault;
  }
}

inline bool rtcPhase(Phase p) {
  return uint8_t(p)>=uint8_t(Phase::Recover) && uint8_t(p)<=uint8_t(Phase::Camp);
}

// Two aligned words in RTC NOINIT. Reject an interrupted update or arbitrary
// RAM contents. Never substitute this hint for the durable SPI guard.
struct Trace {
  volatile uint32_t tag, inverse;
  void mark(Phase p) {
    const uint32_t value=rtcPhase(p) ? 0x56525400u|uint8_t(p) : 0;
    tag=value;
    inverse=~value;
  }
  Phase get() const {
    const uint32_t value=tag;
    const auto p=Phase(uint8_t(value));
    return (value&0xffffff00u)==0x56525400u && inverse==~value && rtcPhase(p)
      ? p : Phase::Clear;
  }
};

// Keep the panel and the USB log in agreement. Numeric values stored
// in diag/startV1 are internal, not user-facing stage numbers.
inline const char* label(Phase phase) {
  switch(phase) {
    case Phase::Prepare: return "P0";
    case Phase::Bus: return "01";
    case Phase::Clock: return "S1";
    case Phase::Input: return "S2";
    case Phase::Output: return "S3";
    case Phase::Mount: return "02";
    case Phase::Files: return "03";
    case Phase::Track: return "04";
    case Phase::Resume: return "05";
    case Phase::Recover: return "R1";
    case Phase::Window: return "R2";
    case Phase::Beacon: return "R3";
    case Phase::Reopen: return "R4";
    case Phase::Log: return "R5";
    case Phase::Reserve: return "R6";
    case Phase::Camp: return "R7";
    case Phase::Clear: return "00";
    default: return "NVS";
  }
}

// On a normal cold boot we mark only the hazardous interval. No writes on
// normal timer/button wakes or while displaying an interrupted startup.
template<class Store>
class Guard {
  Store& store;
  Phase phase = Phase::Clear;
  bool active = false;
  bool stopped = false;
  bool save(Phase next) {
    if (!store.save(uint8_t(next)) || decode(store.load()) != next) {
      phase = Phase::Fault;
      stopped = true;
      return false;
    }
    phase = next;
    return true;
  }
 public:
  explicit Guard(Store& s) : store(s) {}
  Phase inspect(bool cold) {
    if (cold) {
      active = true;
      phase = decode(store.load());
      stopped = phase != Phase::Clear;
    }
    return phase;
  }
  bool routing() const {
    return active && !stopped && (phase==Phase::Bus || phase==Phase::Clock || phase==Phase::Input);
  }
  bool enter(Phase next) {
    if (!active) return true;
    if (stopped) return false;
    if (!((phase == Phase::Clear && next == Phase::Prepare) ||
          (phase == Phase::Prepare && next == Phase::Bus) ||
          // A refused CS check or failed bus allocation skips all three pins.
          (phase == Phase::Bus && (next == Phase::Clock || next == Phase::Mount)) ||
          (phase == Phase::Clock && next == Phase::Input) ||
          (phase == Phase::Input && next == Phase::Output) ||
          (phase == Phase::Output && next == Phase::Mount) ||
          (phase == Phase::Mount && next == Phase::Files) ||
          (phase == Phase::Files && (next == Phase::Resume || next == Phase::Track)) ||
          (phase == Phase::Track && next == Phase::Resume) ||
          (phase == Phase::Resume && next == Phase::Clear))) {
      stopped = true;
      phase = Phase::Fault;
      return false;
    }
    if (!save(next)) return false;
    if (next == Phase::Clear) active = false;
    return true;
  }
  bool resumeInterrupted() const { return stopped && phase == Phase::Resume; }
  // An unknown or unreadable record is never overwritten by the UI.
  bool release() {
    return stopped && phase != Phase::Clear && phase != Phase::Fault &&
           decode(store.load()) == phase && save(Phase::Clear);
  }
};

// Require a fresh press after an initial stable release, no chords or
// keys held through power-on. Retry only after releasing the held key.
class Retry {
  enum class State { Locked, Idle, Pressed, Ready, Released, Done };
  State state = State::Locked;
  uint32_t since = 0;
 public:
  explicit Retry(uint32_t now) : since(now) {}
  bool update(uint32_t now, bool on, bool a, bool b) {
    if (state == State::Done) return false;
    if (!on || a) { state = State::Locked; since = now; return false; }
    switch (state) {
      case State::Locked:
        if (b) since = now;
        else if (now-since >= 100) state = State::Idle;
        break;
      case State::Idle:
        if (b) { since = now; state = State::Pressed; }
        break;
      case State::Pressed:
        if (!b) state = State::Idle;
        else if (now-since >= 2000) state = State::Ready;
        break;
      case State::Ready:
        if (!b) { since = now; state = State::Released; }
        break;
      case State::Released:
        if (b) state = State::Ready;
        else if (now-since >= 100) { state = State::Done; return true; }
        break;
      case State::Done: break;
    }
    return false;
  }
};

struct Info {
  uint8_t reason;
  uint8_t rom;
  uint32_t seconds;
  bool swdFlag; // Raw flag at entry to the guard, never a derived reset reason.
};

// A press that woke the display or coincided with B never changes pages.
// Re-arm only after both buttons have been released for 100 ms.
class InfoKey {
  enum class State { Locked, Idle, Pressing };
  State state = State::Locked;
  uint32_t since;
 public:
  explicit InfoKey(uint32_t now) : since(now) {}
  bool update(uint32_t now,bool a,bool b) {
    if (b) { state=State::Locked; since=now; return false; }
    if (state==State::Locked) {
      if (a) since=now;
      else if (now-since>=100) state=State::Idle;
    } else if (!a) state=State::Idle;
    else if (state==State::Idle) { state=State::Pressing; since=now; }
    else if (now-since>=60) { state=State::Locked; since=now; return true; }
    return false;
  }
};
}
