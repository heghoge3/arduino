// Логика состояний устройства (docs/gadget-logic.md): питание, GPS-импульсы, тревоги.
// Без железа и Arduino — только решения по входным данным. Тестируется на ПК.
#pragma once
#include <stdint.h>

namespace logic {

// Часы переставили на d секунд (телефон, GPS): сдвинуть запомненный момент. 0 — «не было», не трогаем
inline void shiftTime(uint32_t& t, int32_t d) {
  if (t) t += (uint32_t)d;
}

enum Power : uint8_t { CAMP = 0, MOVING = 1, ECONOMY = 2, CRITICAL = 3 };
enum GpsMode : uint8_t { GPS_ALWAYS = 0, GPS_PULSE = 1 };
constexpr int32_t LOG_FIX_WINDOW_S = 20;

struct PowerConfig {
  uint32_t campAfterS = 300;   // нет шагов столько — стоянка
  uint32_t stepsToMove = 10;   // столько шагов…
  uint32_t moveWindowS = 30;   // …за столько секунд — «в пути»
  uint8_t lowPct = 15, lowExitPct = 18;
  uint8_t critPct = 5, critExitPct = 8;
  uint16_t logMovingS = 10;
  uint16_t logCampS = 60;
  uint16_t logEconomyS = 60;
  uint16_t logCriticalS = 300;
};

class PowerLogic {
 public:
  explicit PowerLogic(const PowerConfig& cfg = PowerConfig()) : cfg_(cfg) {}

  // Вызывать при каждом пробуждении/итерации. steps — нарастающий счётчик шагов.
  Power update(uint32_t now, uint8_t battPct, uint32_t steps);

  Power state() const { return state_; }
  bool moving() const { return moving_; }
  bool low() const { return low_; }
  bool critical() const { return crit_; }

  // A read-only observer. The existing last step already follows clock
  // corrections. Evidence of walking starts over after a gap in sampling.
  class Rest {
   public:
    void reset(uint32_t count, bool walked=false) { reference_=count; walked_=walked; }
    bool walked() const { return walked_; }
    void observe(const PowerLogic& p, uint32_t now, bool gpsTravel) {
      // Travel confirmed by both distance and speed without recent steps
      // breaks the evidence. A single noisy GPS speed is not enough.
      if (p.lastSteps_<reference_ || (gpsTravel && now-p.lastStepTime_>=5))
        reset(p.lastSteps_);
      else if (walked_ || (p.moving_ && p.lastSteps_-reference_>=p.cfg_.stepsToMove)) {
        // Once armed, detect even a small counter reset during a stop.
        reference_=p.lastSteps_;
        walked_=true;
      }
    }
    uint32_t minutes(const PowerLogic& p, uint32_t now, uint32_t count) const {
      if (!walked_ || !p.init_ || p.moving_ || !count || p.lastSteps_!=count) return 0;
      const uint32_t elapsed=now-p.lastStepTime_;
      return elapsed>=p.cfg_.campAfterS && elapsed<=INT32_MAX ? elapsed/60 : 0;
    }
   private:
    uint32_t reference_=0;
    bool walked_=false;
  };

  // Интервал записи для текущего состояния, с
  uint16_t logIntervalS() const;
  // Период маячка, с (0 — не выходить в эфир). beaconMovingS — настройка «в пути» (0 — невидимка).
  uint16_t beaconIntervalS(uint16_t beaconMovingS) const;
  // При ускорении расписания не оставлять срок от предыдущего режима.
  void limitDeadlines(uint32_t now, bool recording, uint16_t beaconMovingS,
                      uint32_t& nextLog, uint32_t& nextBeacon) const;
  // Нужен ли GPS прямо сейчас в режиме «всегда» (импульсы решает GpsPulse)
  bool gpsContinuous(GpsMode mode) const;
  // Нужны ли импульсы GPS
  bool gpsPulsed(GpsMode mode, bool lostAccel = false) const;
  // На малом заряде включаем GPS только для очередной записи в движении.
  bool gpsForScheduledLog() const;

  PowerConfig& config() { return cfg_; }
  void shiftTime(int32_t d) {
    if (init_) lastStepTime_ += uint32_t(d);
    if (wideBurst_) burstStart_ += uint32_t(d);
  }
  // The detector may have counted steps between the last tick and a pause.
  void resumeSteps(uint32_t steps) { burstCount_ = 0; wideBurst_ = false; lastSteps_ = steps; }

 private:
  PowerConfig cfg_;
  Power state_ = CAMP;
  bool moving_ = false, low_ = false, crit_ = false;
  bool init_ = false;
  // Nine previous steps are sufficient for the ten-step device setting.
  // Ages are relative to the most recent step and survive clock adjustments.
  uint8_t burstAge_[9] = {}, burstCount_ = 0;
  bool wideBurst_ = false;
  uint32_t burstStart_ = 0, burstSteps_ = 0;
  uint32_t lastSteps_ = 0, lastStepTime_ = 0;
};

// Импульсный GPS: включиться раз в periodS, ждать фикс до timeoutS, взять pointsWanted точек, выключиться
class GpsPulse {
 public:
  void configure(uint16_t periodS, uint16_t timeoutS = 20, uint8_t pointsWanted = 3) {
    // A changed period starts a new cycle, as on the LCD. Reapplying
    // unchanged settings must preserve both the current fix count and wait.
    if (period_ != periodS) { on_ = false; nextStart_ = 0; }
    period_ = periodS; timeout_ = timeoutS; want_ = pointsWanted;
  }
  // true — GPS должен быть включён сейчас
  bool update(uint32_t now, bool hasFix, bool newPoint);
  // Count only new positions accepted by the GPS policy, never raw RMCs.
  bool awaitingFirst() const { return on_ && !got_; }
  // External stop (pause, camp, power policy) cancels the previous wait.
  // Normal completion schedules its own next start in update().
  void stop() { on_ = false; nextStart_ = 0; }
  void shiftTime(int32_t d) { logic::shiftTime(onSince_, d); logic::shiftTime(nextStart_, d); }

 private:
  uint16_t period_ = 30, timeout_ = 20;
  uint8_t want_ = 3, got_ = 0;
  bool on_ = false;
  uint32_t onSince_ = 0, nextStart_ = 0;
};

// Тревоги: окно при появлении, повтор раз в repeatS (до maxRepeats), пока не подтвердили
class Alerts {
 public:
  struct Decision {
    bool openWindow;  // открыть окно рекламы с флагом тревоги, пискнуть
    uint8_t fresh;    // какие тревоги новые (для ALERT и сигнала)
  };

  Decision update(uint32_t now, uint8_t activeMask);
  void ack(uint8_t mask) { acked_ |= mask & active_; }
  // Clear a confirmed recovery without consuming a repeat for other causes.
  void clear(uint8_t mask) { active_ &= ~mask; acked_ &= active_; }
  uint8_t active() const { return active_; }
  uint8_t unacked() const { return active_ & ~acked_; }
  void shiftTime(int32_t d) { logic::shiftTime(lastWindow_, d); }

  uint32_t repeatS = 600;
  uint8_t maxRepeats = 3;

 private:
  uint8_t active_ = 0, acked_ = 0;
  uint8_t repeats_ = 0;
  uint32_t lastWindow_ = 0;
};

}  // namespace logic
