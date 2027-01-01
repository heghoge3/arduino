#pragma once
#include <stdint.h>

namespace campsleep {

constexpr uint32_t SampleMs = 40;
constexpr uint32_t QuietMs = 3000;
constexpr uint32_t RadioSleepUs = 30000;

// Button, motion, startup and USB console all veto sleep for bounded
// periods. Retire a completed hold even while other work keeps us awake.
// An expired absolute signed deadline would become "future" after 2^31 ms.
class AwakeTimer {
 public:
  bool active(uint32_t now) {
    if (now - started_ >= duration_) duration_ = 0;
    return duration_ != 0;
  }
  void extend(uint32_t now, uint32_t duration) {
    if (!active(now) || duration > duration_ - (now - started_)) {
      started_ = now;
      duration_ = duration;
    }
  }
 private:
  uint32_t started_ = 0, duration_ = 0;
};

enum class Action { Awake, Deep, ParkRadio, Light, WalkLight };

// Bluetooth OFF only means that advertising has stopped. A brief, ordinary
// RTC wake clears an initialized controller once, never on each sample.
struct Conditions {
  bool resting, idle, recording, lowPower, hasAccel, pollOnly;
  bool safeCamp, quiet, radioStarted, radioSettled;
};

inline Action choose(const Conditions& c) {
  if (!c.resting || !c.idle) return Action::Awake;
  if (!c.recording || c.lowPower) return Action::Deep;
  // A transient failure of the 0x72 recheck must not select a long timer sleep.
  if (!c.hasAccel) return Action::Awake;
  if (!c.pollOnly) return Action::Deep;
  if (!c.safeCamp || !c.quiet) return Action::Awake;
  if (!c.radioStarted) return Action::Light;
  return c.radioSettled ? Action::ParkRadio : Action::Awake;
}

constexpr uint32_t ShortMs=100, RestMs=250, LongMs=500;
constexpr uint32_t PhaseMs=125, PhaseEveryMs=6000;
static_assert(PhaseEveryMs % LongMs == 0 && RestMs == PhaseMs*2 && LongMs == RestMs*2 &&
              PhaseEveryMs <= UINT16_MAX, "camp sample phases");
constexpr uint32_t RestAfterMs=15*60*1000, LongAfterMs=60*60*1000;

// Only this small snapshot crosses the planned radio restart. Absolute
// millis(), deadlines and the step detector's confirmation window do not.
struct Parked {
  uint32_t stillMs;
  float x,y,z;
};

class Motion {
 public:
  void reset() { seen_=resuming_=false; still_=local_=serviceMs_=alignedMs_=0; }

  Parked park() const { return {still_,x_,y_,z_}; }

  // Recheck the old gravity vector on the first fresh sample. Always take
  // a new three-second burst at 25 Hz before slowing down after a reset.
  void resume(const Parked& old,uint32_t gapMs) {
    reset();
    if (!gapMs || gapMs>5000 || old.stillMs<QuietMs || old.stillMs>LongAfterMs) return;
    resuming_=true;
    still_=saturate(old.stillMs,gapMs,LongAfterMs);
    x_=old.x; y_=old.y; z_=old.z;
  }

  // Account only for the measured cost of a scheduled service tick
  // (notably starting the beacon and flushing SD). This credit is good
  // for one sample, never for a sensor failure or an unrelated long gap.
  void serviced(uint32_t elapsedMs) { serviceMs_=saturate(serviceMs_,elapsedMs,5000); }

  void sample(uint32_t now,float x,float y,float z,bool step,uint32_t period=SampleMs) {
    const float dx=x-x_, dy=y-y_, dz=z-z_;
    const uint32_t dt=now-last_;
    // Keep the 160 ms scheduling tolerance of the old 40 ms / 200 ms
    // policy. A planned 500 ms interval isn't a sensor outage.
    const bool late=seen_ && dt>period+160;
    const bool maintenance=late && dt<=5000 && serviceMs_<=dt &&
        dt-serviceMs_<=period+160 && still_>=QuietMs;
    serviceMs_=0;
    if ((!seen_ && !resuming_) || step || (late && !maintenance) ||
        dx*dx+dy*dy+dz*dz > 0.06f*0.06f) {
      still_=local_=alignedMs_=0;
      x_=x; y_=y; z_=z;
    } else if (seen_) {
      // At exactly 120 steps/min a 250 or 500 ms poll can repeatedly land
      // on a zero crossing. Only intervene in a phase-locked schedule.
      const bool aligned = (period==RestMs || period==LongMs) && dt==period;
      const bool split = (period==PhaseMs || period==LongMs-PhaseMs) && dt>=period && !late;
      alignedMs_ = (aligned || split) ? alignedMs_+period : 0;
      if (alignedMs_>=PhaseEveryMs) alignedMs_=0;
      // Even a planned interruption needs three seconds of fresh evidence.
      local_=maintenance ? 0 : saturate(local_,dt,QuietMs);
      still_=saturate(still_,dt,LongAfterMs);
    }
    resuming_=false;
    seen_=true;
    last_=now;
  }

  bool fresh(uint32_t now,uint32_t period=SampleMs) const {
    return seen_ && now-last_<period;
  }
  bool quiet(uint32_t now,uint32_t period=SampleMs) const {
    return fresh(now,period) && local_>=QuietMs;
  }
  // A matched gravity vector after a scheduled BLE restart (or a known
  // maintenance delay). Keep all 75 fast checks before stretching intervals.
  bool rechecking(uint32_t now) const {
    return fresh(now) && local_<QuietMs && still_>=QuietMs;
  }
  uint32_t intervalMs() const {
    if (!seen_ || local_<QuietMs) return SampleMs;
    return still_>=LongAfterMs ? LongMs : still_>=RestAfterMs ? RestMs : ShortMs;
  }
  uint32_t nextPollMs() const {
    const auto tier=intervalMs();
    const auto remaining=PhaseEveryMs-alignedMs_;
    if (tier<RestMs || remaining>tier) return tier;
    // Keep the original deadline. One extra read 125 ms before it
    // tests a different phase without delaying the scheduled sample.
    return remaining==PhaseMs ? PhaseMs : remaining-PhaseMs;
  }

 private:
  static uint32_t saturate(uint32_t value,uint32_t dt,uint32_t limit) {
    return dt>=limit-value ? limit : value+dt;
  }
  bool seen_=false, resuming_=false;
  uint16_t alignedMs_=0;
  uint32_t still_=0, local_=0, last_=0, serviceMs_=0;
  float x_=0, y_=0, z_=0;
};

// A button or a beacon can shorten the next wait partway through an
// interval. Remember the original plan until that sample is actually read.
struct Cadence {
  uint32_t period=SampleMs, planned=SampleMs;
  void select(Action action,const Motion& motion) {
    period=action==Action::Light ? motion.nextPollMs() : SampleMs;
    if (period>planned) planned=period;
  }
  void sampled() { period=planned=SampleMs; }
};

// Altitude still needs fresh data. Extend its existing 250 ms tolerance
// only for intentionally slower samples, never for a stalled normal loop.
inline uint32_t altitudeFreshMs(uint32_t period) {
  return period>=RestMs ? period+SampleMs : 250;
}

// Compute both deadlines again after I2C/SD work, using unsigned millis deltas.
inline uint32_t napUs(uint32_t now, uint32_t sample, uint32_t tick, uint32_t period=SampleMs) {
  const uint32_t accelAge=now-sample, tickAge=now-tick;
  if (accelAge>=period || tickAge>=1000) return 0;
  const uint32_t a=period-accelAge, b=1000-tickAge;
  const uint32_t ms=a<b ? a : b;
  return ms>=6 ? (ms-2)*1000 : 0;
}

struct Stats {
  uint32_t naps, remainderUs, lightS, parks, failures;
  uint32_t shortPolls, restPolls, longPolls, splitPolls;
  uint32_t walkNaps, walkRemainderUs, walkS, walkLate;
  uint32_t recheckNaps, recheckLate, envSkipped;
  void sampled(uint32_t period) {
    if (period==ShortMs) ++shortPolls;
    else if (period==RestMs) ++restPolls;
    else if (period==LongMs) ++longPolls;
    else if (period==PhaseMs || period==LongMs-PhaseMs) ++splitPolls;
  }
  // Only successful light-sleep calls. An early GPIO wake counts its actual
  // duration, and time spent running after wake is never added to the request.
  uint32_t add(uint32_t requestUs, int64_t elapsedUs, bool walking=false) {
    if (elapsedUs<=0 || !requestUs) return 0;
    ++(walking ? walkNaps : naps);
    auto& remainder=walking ? walkRemainderUs : remainderUs;
    remainder+=elapsedUs>requestUs ? requestUs : uint32_t(elapsedUs);
    const uint32_t seconds=remainder/1000000;
    remainder%=1000000;
    (walking ? walkS : lightS)+=seconds;
    return seconds;
  }
};

} // namespace campsleep
