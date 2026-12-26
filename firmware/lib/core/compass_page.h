#pragma once
#include "qmc5883p.h"
#include "screen_input.h"

namespace compasspage {
enum class State : uint8_t {
  Waiting, Uncalibrated, Bearing, Level, Field, Collecting,
  Paused, UsbBusy, Missing, NoAccel, Failed, Timeout, Stopped
};
enum class Action : uint8_t { None, Next, Menu, Start, Cancel, Save, Retry };

struct View {
  State state = State::Waiting;
  qmc::Check check = qmc::Check::NotActive;
  uint8_t axes = 0;
  uint16_t seconds = 0;
  uint16_t degrees = 0;
  bool saved = false;
  bool saveError = false;

  // Only actions advertised on the displayed frame can be invoked.
  Action action(screeninput::Button key) const {
    using screeninput::Button;
    if (key == Button::B_LONG) return Action::Menu;
    if (key == Button::B_SHORT) return state == State::Collecting ? Action::Cancel : Action::Next;
    if (key != Button::A_SHORT) return Action::None;
    switch (state) {
      case State::Collecting: return check == qmc::Check::Ready ? Action::Save : Action::None;
      case State::Uncalibrated: case State::Bearing: case State::Level: case State::Field:
        return Action::Start;
      case State::Failed: case State::Timeout: case State::Stopped:
      case State::Missing: case State::NoAccel: return Action::Retry;
      default: return Action::None;
    }
  }
};

inline uint16_t roundedBearing(float angle) {
  return uint16_t(lroundf(angle)) % 360; // only finite, normalized readings
}

inline const char* direction(uint16_t deg) {
  static const char* const names[] = {"Север", "Северо-восток", "Восток", "Юго-восток",
                                     "Юг", "Юго-запад", "Запад", "Северо-запад"};
  return names[((deg + 22) / 45) % 8];
}

struct Point { int x, y; };
// Bearing grows clockwise. Magnetic north moves oppositely on a device-up dial.
inline Point north(uint16_t deg, int radius) {
  const float r = deg * (float(M_PI) / 180.0f);
  return {int(lroundf(-sinf(r)*radius)), int(lroundf(-cosf(r)*radius))};
}
}
