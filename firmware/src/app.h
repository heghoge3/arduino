// Общее состояние прошивки.
// Persist переживает глубокий сон (копируется в RTC-память), Settings — выключение (NVS).
#pragma once
#include <stdint.h>

#include "logic.h"
#include "device_options.h"
#include "proto.h"
#include "camp_csv.h"
#include "sensors.h"
#include "spoof.h"
#include "steps.h"
#include "walk_distance.h"
#include "kilometer_bell.h"
#include "hike_state.h"
#include "hike_navigation.h"
#include "altitude_filter.h"
#include "pressure_trend.h"
#include "battery_forecast.h"

constexpr uint32_t PERSIST_MAGIC = 0x56424743;  // Retain CSV-only measurements with the RTC camp queue.
constexpr uint8_t CAMP_BUF = 15;                // записей на стоянке до сброса на SD

// Настройки NVS. Общие поля меняются с прибора и по BLE.
struct Settings : options::Values {
  uint16_t beaconS;     // 0 — невидимка
  int16_t tzMin;        // часовой пояс телефона — для экрана
  float seaLevelHpa;
  bool baroCalibrated;
  bool debug;           // подробный журнал (отладка): по умолчанию включён на первые походы
  float strideM, headingOffset;
  int16_t tempOffset100;
  bool compassInverted;
};

// Всё, что нужно помнить между пробуждениями
struct Persist {
  uint32_t magic;
  uint32_t bootCount;
  uint32_t hikeStart;   // 0 — похода нет
  bool recording;

  logic::PowerLogic power;
  logic::GpsPulse pulse;
  logic::Alerts alerts;
  spoof::Detector spoof;
  steps::Detector stepDet;
  walking::Distance distance;
  bool startAnchor=false;
  double startLat=0,startLon=0;

  // Последняя достоверная позиция (для записи на стоянке и меток)
  bool gpsBreakPending=true;
  bool measurementGapPending=false;
  bool haveGood;
  double goodLat, goodLon;
  float goodAlt;
  uint32_t goodTime;  // когда была последняя достоверная точка

  double distM;
  float usedMah;
  battery::DischargeAverage dischargeAverage;
  battery::Level batteryLevel;
  uint32_t sleptS = 0, deepRemainderMs = 0;
  uint32_t deepSamples = 0, deepMissed = 0, deepLastMs = 0;
  float deepLastMa = NAN;
  uint16_t seq;
  uint8_t beaconCounter;
  uint8_t spoofMaskLast;
  uint32_t spoofAlertUntil;

  uint32_t nextLogAt;
  uint32_t nextBeaconAt;
  uint32_t lastFlushAt;
  uint32_t lastPointTime;

  // Тренд давления: отсчёты раз в 15 мин за 3 ч
  pressure::History pressHist;
  uint32_t pressHistAt;

  bool altitudeEnabled = false;
  bool altitudeQuietSleep = false;
  float altitudeLastAccel[3] = {};
  altitude::Filter altitudeFilter;
  altitude::Estimate altitudeEstimate;
  uint8_t altitudeFlags = 0;

  // Буфер записей на стоянке (пакеты POINT)
  uint8_t campN;
  uint8_t campBuf[CAMP_BUF][proto::POINT_ALT_SIZE];
  storage::CsvExtra campCsv[CAMP_BUF];
};

// Текущее «мгновенное» состояние — для STATUS, маячка, экрана
struct Snapshot {
  uint32_t now;
  sensors::Env env;
  sensors::Power pwr;
  bool gpsOn;
  bool fix;
  uint8_t fixType;
  double lat, lon;      // лучшая оценка позиции
  walking::GpsTail gpsTail; // unconfirmed steps, ordinary RAM only
  bool haveLat;
  float altGps;
  bool altValid;
  uint8_t satsUsed, satsView;
  float hdop;
  float speedKmh, courseDeg;
  bool spoof;
  bool recovering;    // фикс ещё не принят, но новых признаков подмены нет
  uint8_t spoofMask;
  uint8_t src;          // 0 нет, 1 GPS, 2 PDR
  float trend3h;        // гПа за 3 ч, NAN — мало данных
  walking::KilometerBell kilometerBell; // volatile, no replay after deep sleep
  logic::PowerLogic::Rest rest;  // LCD only, never persisted with the hike
};

extern Persist P;
extern hike::State H;
extern Settings S;
extern Snapshot N;
bool saveDeviceOption(options::Item item,uint16_t value);

inline bool measurementsPaused() { return H.phase==hike::ACTIVE && !P.recording; }

// Самопроверка (ТЗ, раздел 13): заполнить проверки для INFO и экрана
uint8_t buildChecks(proto::Check* out, bool includeSd, uint32_t* sdFreeMb = nullptr, uint32_t* sdTotalMb = nullptr);

// LCD navigation is read-only with respect to the recorded track.
const navigation::Track& navigationTrack();
const navigation::Coordinate* navigationTarget();
bool navigationTargetPrepared();
// Pending destinations can be viewed before start, but never drawn on the previous track.
const navigation::Coordinate* navigationTargetPreview();
