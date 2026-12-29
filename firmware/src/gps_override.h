#pragma once
#include <stdint.h>

// Ручная проверка GPS из USB-консоли; через 10 минут возвращаем автоматику.
class GpsOverride {
 public:
  void set(bool on, uint32_t ms) { mode_ = on ? 1 : 0; started_ = ms; }
  void clear() { mode_ = -1; }
  bool wanted(bool automatic, bool critical, uint32_t ms) {
    if (mode_ >= 0 && (uint32_t(ms - started_) >= 600000 || (critical && mode_ == 1))) clear();
    if (mode_ < 0) return automatic;
    return mode_ == 1;
  }
 private:
  int8_t mode_ = -1;
  uint32_t started_ = 0;
};
