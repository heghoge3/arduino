#pragma once
#include <stdint.h>

// Polimer V2, passive buzzer, one voice. No driver or LED policy here.
namespace polimer_sounds {
struct Tone { uint16_t hz, onMs, offMs; };
struct Pattern { const Tone* steps; uint8_t count; };
enum class Id : uint8_t {
  Start, Pause, Resume, Recover, Finish, Next, Open, Back, Home, Zoom,
  Save, Gps, Pair, Cal, Award, Find, Fail, Sd, Low, Critical, Kilometer, Count,
  Mark, Clap, None  // retained camera cues and no event
};

constexpr Tone kStart[] = {{1568, 42, 24}, {1976, 48, 24}, {2637, 105, 0}};
constexpr Tone kPause[] = {{2093, 47, 50}, {1568, 62, 0}};
constexpr Tone kResume[] = {{1568, 42, 36}, {2093, 52, 0}};
constexpr Tone kRecover[] = {{1568, 42, 46}, {1568, 42, 52}, {2093, 103, 0}};
constexpr Tone kFinish[] = {{3136, 48, 32}, {2637, 55, 30}, {1976, 68, 38}, {2350, 60, 40}, {1568, 169, 0}};
constexpr Tone kNext[] = {{1760, 22, 0}};
constexpr Tone kOpen[] = {{1976, 26, 13}, {2637, 34, 0}};
constexpr Tone kBack[] = {{1976, 26, 18}, {1480, 38, 0}};
constexpr Tone kHome[] = {{2637, 33, 19}, {1976, 34, 23}, {1568, 69, 0}};
constexpr Tone kZoom[] = {{1976, 24, 26}, {2350, 25, 0}};
constexpr Tone kSave[] = {{2093, 32, 18}, {2637, 38, 22}, {3136, 54, 0}};
constexpr Tone kGps[] = {{2350, 47, 45}, {3136, 65, 0}};
constexpr Tone kPair[] = {{1760, 46, 23}, {2350, 48, 32}, {1760, 85, 0}};
constexpr Tone kCal[] = {{1568, 37, 44}, {2350, 89, 0}};
constexpr Tone kAward[] = {{1568, 47, 25}, {1976, 45, 20}, {2350, 59, 55}, {3136, 114, 0}};
constexpr Tone kFind[] = {{2093, 127, 96}, {2700, 210, 433}, {2093, 127, 96}, {2700, 210, 433}, {2093, 127, 96}, {2700, 210, 433}, {2093, 127, 96}, {2700, 210, 433}, {2093, 127, 96}, {2700, 210, 0}};
constexpr Tone kFail[] = {{1976, 73, 40}, {1319, 177, 0}};
constexpr Tone kSd[] = {{2700, 95, 70}, {2700, 95, 70}, {2700, 95, 240}, {2700, 95, 70}, {2700, 95, 70}, {2700, 144, 0}};
constexpr Tone kLow[] = {{2700, 270, 210}, {2700, 270, 0}};
constexpr Tone kKilometer[] = {{1319, 30, 18}, {1976, 56, 0}};
constexpr Tone kCritical[] = {{2700, 302, 146}, {2700, 302, 146}, {2700, 302, 0}};

template<unsigned N> constexpr Pattern make(const Tone (&a)[N]) {
  return Pattern{a, static_cast<uint8_t>(N)};
}
constexpr Pattern kPatterns[] = {
  make(kStart),  // 243 ms
  make(kPause),  // 159 ms
  make(kResume),  // 130 ms
  make(kRecover),  // 285 ms
  make(kFinish),  // 540 ms
  make(kNext),  // 22 ms
  make(kOpen),  // 73 ms
  make(kBack),  // 82 ms
  make(kHome),  // 178 ms
  make(kZoom),  // 75 ms
  make(kSave),  // 164 ms
  make(kGps),  // 157 ms
  make(kPair),  // 234 ms
  make(kCal),  // 170 ms
  make(kAward),  // 365 ms
  make(kFind),  // 3897 ms
  make(kFail),  // 290 ms
  make(kSd),  // 1139 ms
  make(kLow),  // 750 ms
  make(kCritical),  // 1198 ms
  make(kKilometer),  // 104 ms
};
static_assert(sizeof(kPatterns) / sizeof(kPatterns[0]) == static_cast<unsigned>(Id::Count), "Signal count");
}  // namespace polimer_sounds
