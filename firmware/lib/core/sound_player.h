#pragma once
#include "polimer_sounds.h"
#include "device_options.h"

namespace polimer_sounds {

inline bool alarm(Id id) { return id==Id::Sd || id==Id::Critical || id==Id::Low; }

inline unsigned priority(Id id) {
  switch (id) {
    case Id::Sd: return 6;
    case Id::Critical: return 5;
    case Id::Low: return 4;
    case Id::Find: return 3;
    case Id::Next: case Id::Back: case Id::Open: case Id::Home: case Id::Zoom: case Id::Kilometer: return 0;
    case Id::Gps: case Id::Award: return 1;
    default: return 2;
  }
}

inline uint32_t color(Id id, uint8_t step) {
  switch (id) {
    case Id::Mark: return 0x000028;
    case Id::Clap: return 0xffffff;
    case Id::Gps: return 0x002800;
    case Id::Pair: return 0x000032;
    case Id::Award: return step==0 ? 0x000f19 : step==1 ? 0x001923 : 0x001e28;
    case Id::Sd: return 0x3c0000;
    case Id::Low: case Id::Critical: return 0x3c1e00;
    case Id::Find: return 0x280028;
    default: return 0;
  }
}

// Absolute deadlines tolerate millis wrap and compensate for normal task jitter.
class Player {
 public:
  Id active() const { return id_; }
  bool busy() const { return id_!=Id::None; }
  uint16_t hz() const { return on_ && audible() ? pattern_.steps[index_].hz : 0; }
  uint32_t rgb() const { return on_ ? color(id_,index_) : 0; }
  uint32_t remaining(uint32_t now) const {
    return busy() && int32_t(end_-now)>0 ? end_-now : 0;
  }

  void stop() {
    id_=Id::None;
    on_=pendingFind_=false;
  }

  void request(Id id, uint8_t mode, uint32_t now) {
    update(now);
    mode_=mode;
    if (!audible() && !color(id_,index_)) stop();
    if (id==Id::None || id==Id::Count) return;
    if (!options::audible(mode,alarm(id),id==Id::Find) && !color(id,0)) return;
    if (id==Id::Kilometer && busy()) return; // optional, never queue or interrupt
    if (busy() && priority(id)<priority(id_)) {
      if (id==Id::Find) pendingFind_=true;
      return;
    }
    // Only an explicit search can be deferred. Never queue button presses.
    if (id_==Id::Find && alarm(id)) pendingFind_=true;
    start(id,now);
  }

  void update(uint32_t now) {
    if (!busy() || remaining(now)) return;
    if (int32_t(now-finish_)>=0) {
      if (pendingFind_) {
        pendingFind_=false;
        start(Id::Find,now);
      } else stop();
      return;
    }

    // Output one edge at a time. If a late wake would swallow most of
    // the next gap or tone, give it its full length instead of merging notes.
    if (on_) {
      on_=false;
      schedule(now,pattern_.steps[index_].offMs);
    } else {
      on_=true;
      schedule(now,pattern_.steps[++index_].onMs);
    }
  }

 private:
  void schedule(uint32_t now,uint16_t duration) {
    const uint32_t late=now-end_;
    if (late>duration/2u) {
      end_=now;
      finish_+=late;
    }
    end_+=duration;
  }
  bool audible() const { return options::audible(mode_,alarm(id_),id_==Id::Find); }
  void start(Id id, uint32_t now) {
    static constexpr Tone mark[]={{BUZZER_TONE_HZ,80,0}}, clap[]={{BUZZER_TONE_HZ,400,0}};
    pattern_=id==Id::Mark ? make(mark) : id==Id::Clap ? make(clap) : kPatterns[uint8_t(id)];
    id_=id;
    index_=0;
    on_=true;
    end_=now+pattern_.steps[0].onMs;
    finish_=now;
    for (unsigned i=0;i<pattern_.count;++i)
      finish_+=pattern_.steps[i].onMs+pattern_.steps[i].offMs;
  }
  Pattern pattern_{};
  Id id_=Id::None;
  uint32_t end_=0,finish_=0;
  uint8_t mode_=0,index_=0;
  bool on_=false,pendingFind_=false;
};
} // namespace polimer_sounds
