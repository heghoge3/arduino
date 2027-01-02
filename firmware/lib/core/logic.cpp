#include "logic.h"

namespace logic {

Power PowerLogic::update(uint32_t now, uint8_t battPct, uint32_t steps) {
  if (!init_ || steps < lastSteps_) {
    init_ = true;
    moving_ = false;
    resumeSteps(steps);
    lastStepTime_ = now;
  }

  // Missing INA219 samples preserve the existing battery mode. A cold
  // start still begins without battery alerts. Motion processing continues.
  if (battPct <= 100) {
    if (!crit_ && battPct < cfg_.critPct) crit_ = true;
    else if (crit_ && battPct > cfg_.critExitPct) crit_ = false;
    if (!low_ && battPct < cfg_.lowPct) low_ = true;
    else if (low_ && battPct > cfg_.lowExitPct) low_ = false;
  }

  // Check a rolling window on each increment. A series can straddle the
  // former periodic boundary, including the first steps after a long stop.
  if (steps != lastSteps_) {
    if (!moving_ && (cfg_.stepsToMove > sizeof(burstAge_) + 1 || cfg_.moveWindowS > UINT8_MAX)) {
      // Preserve a bounded, fixed window for custom firmware policies whose
      // threshold or age cannot be represented in the compact device window.
      if (!wideBurst_ || now - burstStart_ > cfg_.moveWindowS) {
        burstStart_ = now;
        burstSteps_ = lastSteps_;
      }
      burstCount_ = 0;
      moving_ = steps - burstSteps_ >= cfg_.stepsToMove;
      wideBurst_ = !moving_;
    } else if (!moving_) {
      wideBurst_ = false;
      const uint32_t elapsed = now - lastStepTime_;
      const uint32_t added = steps - lastSteps_;
      uint8_t kept = 0;
      if (elapsed <= cfg_.moveWindowS && burstCount_ <= sizeof(burstAge_)) {
        for (uint8_t i = 0; i < burstCount_; ++i) {
          if (burstAge_[i] <= cfg_.moveWindowS - elapsed)
            burstAge_[kept++] = uint8_t(burstAge_[i] + elapsed);
        }
      }
      moving_ = kept >= cfg_.stepsToMove || added >= cfg_.stepsToMove - kept;
      burstCount_ = moving_ ? 0 : kept;
      if (!moving_) {
        // kept + added is strictly below the threshold and fits the array.
        for (uint32_t i = 0; i < added; ++i) burstAge_[burstCount_++] = 0;
      }
    }
    lastSteps_ = steps;
    lastStepTime_ = now;
  } else if (moving_ && now - lastStepTime_ >= cfg_.campAfterS) {
    moving_ = false;
  }

  if (crit_) state_ = CRITICAL;
  else if (low_) state_ = ECONOMY;
  else state_ = moving_ ? MOVING : CAMP;
  return state_;
}

uint16_t PowerLogic::logIntervalS() const {
  switch (state_) {
    case MOVING: return cfg_.logMovingS;
    case ECONOMY: return cfg_.logEconomyS;
    case CRITICAL: return cfg_.logCriticalS;
    default: return cfg_.logCampS;
  }
}

uint16_t PowerLogic::beaconIntervalS(uint16_t beaconMovingS) const {
  if (beaconMovingS == 0) return 0;  // невидимка
  switch (state_) {
    case MOVING: return beaconMovingS;
    case CAMP: return beaconMovingS * 2;
    case ECONOMY: return beaconMovingS * 4;
    default: return 0;  // критический заряд — радио выключено
  }
}

void PowerLogic::limitDeadlines(uint32_t now, bool recording, uint16_t beaconMovingS,
                                uint32_t& nextLog, uint32_t& nextBeacon) const {
  // Never postpone an earlier deadline, including an ongoing 20 s GPS search.
  const uint16_t log=logIntervalS(), beacon=beaconIntervalS(beaconMovingS);
  if (recording && int32_t(nextLog-now)>log) nextLog=now+log;
  if (beacon && int32_t(nextBeacon-now)>beacon) nextBeacon=now+beacon;
}

bool PowerLogic::gpsContinuous(GpsMode mode) const {
  return state_ == MOVING && mode == GPS_ALWAYS;
}

bool PowerLogic::gpsPulsed(GpsMode mode, bool lostAccel) const {
  // Missing steps are not evidence of a stop. During recording, keep
  // acquiring real fixes in bursts, without inventing steps or overriding
  // low/critical power. The caller cancels pulses on pause.
  return (state_ == MOVING && mode == GPS_PULSE) || (state_ == CAMP && lostAccel);
}

bool PowerLogic::gpsForScheduledLog() const {
  return moving_ && (state_ == ECONOMY || state_ == CRITICAL);
}

bool GpsPulse::update(uint32_t now, bool hasFix, bool newPoint) {
  if (!on_) {
    if (now >= nextStart_) {
      on_ = true;
      onSince_ = now;
      got_ = 0;
    }
    return on_;
  }
  if (hasFix && newPoint) got_++;
  bool enough = got_ >= want_;
  bool timeout = now - onSince_ >= timeout_;
  if (enough || timeout) {
    on_ = false;
    nextStart_ = onSince_ + period_;
    if (nextStart_ <= now) nextStart_ = now + 1;
  }
  return on_;
}

Alerts::Decision Alerts::update(uint32_t now, uint8_t activeMask) {
  Decision d{false, 0};
  uint8_t rising = activeMask & ~active_;
  // Ушедшие тревоги забываем вместе с подтверждением: при повторном появлении снова сигналим
  acked_ &= activeMask;
  active_ = activeMask;
  if (rising) {
    d.openWindow = true;
    d.fresh = rising;
    repeats_ = 0;
    lastWindow_ = now;
    return d;
  }
  if (unacked() && repeats_ < maxRepeats && now - lastWindow_ >= repeatS) {
    d.openWindow = true;
    repeats_++;
    lastWindow_ = now;
  }
  return d;
}

}  // namespace logic
