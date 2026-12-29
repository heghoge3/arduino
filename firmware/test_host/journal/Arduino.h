#pragma once
#include <cstdint>
#include <cstdio>
#include <cstring>

constexpr int ESP_RST_POWERON=1, ESP_RST_DEEPSLEEP=2;
inline int why=ESP_RST_POWERON;
inline int esp_reset_reason() { return why; }
inline int64_t awakeUs=0;
inline uint32_t millis() { return uint32_t(awakeUs/1000); }
using portMUX_TYPE=int;
constexpr portMUX_TYPE portMUX_INITIALIZER_UNLOCKED=0;
inline void portENTER_CRITICAL(int*) {}
inline void portEXIT_CRITICAL(int*) {}
struct Silent {
  explicit operator bool() const { return false; }
  void printf(const char*,...) {}
};
inline Silent Serial;
