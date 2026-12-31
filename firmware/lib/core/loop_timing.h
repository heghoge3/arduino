#pragma once
#include <stdint.h>

// Main task only. Capture the slowest contiguous span, not a guessed cause.
// No history, dynamic allocation, persistent state or background timer.
namespace looptiming {
struct Sample {
  uint32_t total=0;
  uint32_t longest=0;
  const char* stage=nullptr;
};
class Window {
  uint32_t start=0, last=0;
  Sample sample{};
  bool active=false, detail=false;
public:
  void suspend() { active=detail=false; }
  bool detailed() const { return detail; }
  void finish(uint32_t now,const char* stage) {
    if (!detail) return;
    const uint32_t elapsed=now-last;
    last=now;
    if (elapsed>sample.longest) {
      sample.longest=elapsed;
      sample.stage=stage;
    }
  }
  Sample begin(uint32_t now,bool trace) {
    if (active) {
      finish(now,"IDLE");
      sample.total=now-start;
    }
    const Sample result=active ? sample : Sample{};
    start=last=now;
    sample=Sample{};
    active=true;
    detail=trace;
    return result;
  }
};
}
