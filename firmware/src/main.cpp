// vabuGEOde — прошивка устройства.
// Логика: docs/gadget-logic.md. Протокол: docs/protocol.md. ТЗ: CLAUDE.md.
//
// Цикл: кнопки → акселерометр (шаги) → GPS → раз в секунду: датчики, состояние питания,
// запись, тревоги, маячок, живой сеанс → команды телефона → синхронизация → сон, если можно.

#include <Arduino.h>
#include "i2c_guard.h"
#include "boot_preferences.h"
#include <nvs.h>
#include <driver/rtc_io.h>
#include <soc/esp32s3/rtc.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include <esp_rom_sys.h>
#include <esp_rom_crc.h>
#include "rtc_snapshot.h"
#include <esp_bt.h>
#include "camp_sleep.h"
#include <esp_sleep.h>
#include <math.h>

#include "app.h"
#include "archive_sync.h"
#include "backlight.h"
#include "blacklist_defaults.h"
#include "charge_counter.h"
#include "clock.h"
#include "config.h"
#include "compass_usb.h"
#include "current_sync.h"
#include "setting_store.h"
#include "dlog.h"
#include "loop_timing.h"
#include "boot_report.h"
#include "gps.h"
#include "gps_override.h"
#include "hike_target.h"
#include "nmea.h"
#include "pins.h"
#include "power.h"
#include "power_off.h"
#include "ota.h"
#include "power_profile.h"
#include "proto.h"
#include "radio.h"
#include "sensors.h"
#include "bus_report.h"
#include "spoof.h"
#include "gps_diagnostic.h"
#include "storage.h"
#include "sd_health.h"
#include "guard_boot.h"
#include "ui.h"
#include "sound_events.h"

Persist P;
hike::State H;
Settings S;
Snapshot N;

namespace {

RTC_DATA_ATTR uint8_t g_rtcBlob[sizeof(Persist)];
// Appended after RTC_NOINIT on S3. Keep the saved hike and journal layout.
RTC_SLOW_ATTR uint8_t g_parkedWalk=0; // 1 only across a validated short radio restart
RTC_SLOW_ATTR uint64_t g_achievementUntilUs=0;
RTC_SLOW_ATTR uint32_t g_rtcStateCrc=0;

BootPreferences g_prefs;

using hike::TargetRecord;
TargetRecord g_pendingTarget;
TargetRecord g_activeTarget;
navigation::Track g_navigationTrack;
uint32_t g_navigationHike = 0;

bool g_storageReady = false;
storage::WriteFault g_sdError;
storage::SdHealth g_sdHealth;
GpsOverride g_consoleGps;
uint32_t g_bootMs = 0;
campsleep::AwakeTimer g_awake;
// Ordinary RAM only. At most one extra motion setup per boot.
campsleep::AwakeTimer g_motionGrace;
bool g_motionRetried=false;
uint32_t g_lastAccelMs = 0, g_lastSecondMs = 0;
uint32_t g_lastEnvMs = 0, g_lastSelftestMs = 0;
RTC_DATA_ATTR uint32_t g_lastResyncS = 0;
RTC_DATA_ATTR campsleep::Stats g_campStats{};
RTC_DATA_ATTR bool g_parkingRadio = false;
RTC_DATA_ATTR sleep_power::Cycle g_deepCycle{};
RTC_DATA_ATTR uint64_t g_parkSampleUs = 0;
RTC_DATA_ATTR battery::ChargeCounter g_charge{};
RTC_DATA_ATTR uint32_t g_maxParkGapMs = 0, g_reserveCheckS = 0;
RTC_DATA_ATTR campsleep::Parked g_parkedMotion{};
campsleep::Motion g_campMotion;
campsleep::Cadence g_cadence;
bool g_lightFailed = false;
bool keyTest = false;
bool g_sampleWithRadio = false;
bool g_sampleWithGps = false;
bool g_firstPowerTick = true;
uint32_t g_timerSampleMs = 0;
RTC_DATA_ATTR uint32_t g_tick = 0;
uint32_t g_altitudeAccelAt = 0;
uint8_t g_altitudeQuietSamples = 0;
bool g_altitudeAccelSeen = false;
uint32_t g_altitudeGpsTime = 0;
// Preserve a failed replay across planned deep sleep; it is not a write failure.
RTC_DATA_ATTR bool g_incompleteRestore = false;
// Записи с этих номеров сделаны по непроверенным часам (с включения) — сдвинуть, когда придёт время
constexpr uint32_t NO_SHIFT = 0xFFFFFFFF;
RTC_DATA_ATTR uint32_t g_shiftFromPoint = NO_SHIFT, g_shiftFromMark = NO_SHIFT;  // переживают сон
RTC_DATA_ATTR bool g_hikeUntrusted = false;  // поход начат по непроверенным часам
RTC_DATA_ATTR bool g_fixAnnounced = false;
uint32_t g_clientEpoch=0;
bool g_clientSettings=false;
poweroff::Slider g_sliderOff;
bool g_sliderQuiesced=false;
bool g_sliderHoldReleased=false;

// Синхронизация: идёт порциями в цикле, чтобы не блокировать остальное
archivesync::Job g_archive;
SyncJob g_sync;
// Ожидающие — по одной на вид (точки, метки, журнал): повторный запрос того же вида заменяет старый,
// другие виды не вытесняет (раньше запрос журнала мог вытеснить метки, пока шёл длинный трек)
SyncJob g_syncWait[3];
int syncSlot(uint8_t what) { return what == proto::CMD_SYNC_TRACK ? 0 : (what == proto::CMD_SYNC_MARKS ? 1 : 2); }

// ---------------------------------------------------------------------------
// Настройки и состояние
// ---------------------------------------------------------------------------

bool targetPrepared() {
  return g_pendingTarget.enabled && g_pendingTarget.hike == H.id &&
      g_pendingTarget.revision == H.revision && (H.phase == hike::IDLE || H.phase == hike::ENDED);
}

void loadSettings() {
  g_prefs.begin("vabu", false);
  auto&& optional=g_prefs.optionalBlobs();
  if (!hike::readTarget(optional, "navNext", g_pendingTarget)) g_pendingTarget = {};
  if (!hike::readTarget(optional, "navActive", g_activeTarget)) g_activeTarget = {};
  options::loadLocal(g_prefs,S);
  S.gpsMode = g_prefs.getUChar("gm", logic::GPS_ALWAYS);
  S.gpsPulseS = g_prefs.getUShort("gp", DEF_GPS_PULSE_S);
  S.beaconS = g_prefs.getUShort("bs", DEF_BEACON_S);
  S.logMovingS = g_prefs.getUShort("lm", DEF_LOG_MOVING_S);
  S.logCampS = g_prefs.getUShort("lc", DEF_LOG_CAMP_S);
  S.tzMin = g_prefs.getShort("tz", 180);
  // Use the full protocol ranges, including custom intervals absent from
  // the LCD choices. A corrupt period must never become a hot loop.
  if (S.gpsMode>logic::GPS_PULSE) S.gpsMode=logic::GPS_ALWAYS;
  if (S.gpsPulseS<10 || S.gpsPulseS>600) S.gpsPulseS=DEF_GPS_PULSE_S;
  if (S.beaconS && (S.beaconS<10 || S.beaconS>600)) S.beaconS=DEF_BEACON_S;
  if (!S.logMovingS || S.logMovingS>3600) S.logMovingS=DEF_LOG_MOVING_S;
  if (!S.logCampS || S.logCampS>3600) S.logCampS=DEF_LOG_CAMP_S;
  if (S.tzMin < -840 || S.tzMin > 840) S.tzMin=180;
  S.seaLevelHpa = settingstore::readFloat(optional,"sl",NAN);
  S.baroCalibrated = g_prefs.getBool("bc", false);
  if (!isfinite(S.seaLevelHpa) || S.seaLevelHpa <= 0) {
    S.seaLevelHpa = DEF_SEA_LEVEL_HPA;
    S.baroCalibrated = false;
  }
  S.debug = g_prefs.getBool("dbg", true);
  S.tempOffset100=g_prefs.getShort("tempOff",0);
  if (S.tempOffset100 < -2000 || S.tempOffset100 > 2000) S.tempOffset100=0;
  sensors::setTemperatureOffset(S.tempOffset100);
  S.strideM = settingstore::readFloat(optional,"stride",0.75f);
  S.headingOffset = settingstore::readFloat(optional,"heading",0);
  S.compassInverted = g_prefs.getBool("cmpflip", false);
  if (!isfinite(S.strideM) || S.strideM < 0.3f || S.strideM > 1.5f) S.strideM = 0.75f;
  if (!isfinite(S.headingOffset) || fabsf(S.headingOffset) > 180) S.headingOffset = 0;
  sensors::setSeaLevel(S.seaLevelHpa);
  dlog::setDebug(S.debug);
}

bool saveTimeZone(int16_t zone) {
  if (!settingstore::writeSigned(g_prefs,"tz",zone)) return false;
  S.tzMin=zone;
  return true;
}

bool saveDebugSetting(bool enabled) {
  if (!settingstore::write8(g_prefs,"dbg",enabled)) return false;
  if (S.debug!=enabled) {
    S.debug=enabled;
    dlog::setDebug(enabled);
    LOGI(M_SYS, "подробный журнал: %s", S.debug ? "вкл" : "выкл");
  }
  return true;
}

void applySettings() {
  logic::PowerConfig& c = P.power.config();
  c.logMovingS = S.logMovingS;
  c.logCampS = S.logCampS;
  P.pulse.configure(S.gpsPulseS);
}

void limitRecordingDeadlines() {
  P.power.limitDeadlines(N.now,H.phase==hike::ACTIVE && P.recording && P.hikeStart,
                         S.beaconS,P.nextLogAt,P.nextBeaconAt);
}

void initPersist() {
  memset(g_rtcBlob, 0, sizeof(g_rtcBlob));
  P = Persist();
  g_charge = {};
  g_achievementUntilUs = 0;
  P.magic = PERSIST_MAGIC;
  P.recording = false;
}

// Independent of the hike checkpoint. No battery voltage or guessed state
// of charge is carried across a cold start. Failed writes never block OFF.
void saveLoadProfile(bool shutdown = false) {
  auto& avg = P.dischargeAverage;
  if (!avg.needsSave(shutdown)) return;
  const auto& state = avg.profile();
  if (g_prefs.putBytes("load-v2", &state, sizeof(state)) != sizeof(state))
    LOGW(M_PWR, "не удалось сохранить средний ток");
  avg.checkpointAttempted();
}

void restoreLoadProfile() {
  // A missing key is the only permission to start a new history. Preferences
  // isKey() also returns false for a read error. The IDF distinguishes both.
  auto& avg=P.dischargeAverage;
  nvs_handle_t handle;
  bool ready=false;
  if (nvs_open("vabu",NVS_READONLY,&handle)==ESP_OK) {
    battery::LoadProfile state{};
    size_t size=sizeof(state);
    const auto rc=nvs_get_blob(handle,"load-v2",&state,&size);
    if (rc==ESP_ERR_NVS_NOT_FOUND) {
      battery::LegacyLoadProfile old{};
      size=sizeof(old);
      const auto legacy=nvs_get_blob(handle,"load-v1",&old,&size);
      ready=legacy==ESP_ERR_NVS_NOT_FOUND ||
            (legacy==ESP_OK && size==sizeof(old) && avg.restoreLegacy(old));
    } else ready=rc==ESP_OK && size==sizeof(state) && avg.restore(state);
    nvs_close(handle);
  }
  if (!ready) {
    avg.keepStoredProfile();
    LOGW(M_PWR,"история тока не прочитана, расчёт в ОЗУ");
  }
}

struct EnergyCheckpoint { uint32_t hike; float used; };
struct AltitudeCheckpoint { uint32_t hike; altitude::Checkpoint filter; };

bool saveAltitudeCheckpoint() {
  if (g_incompleteRestore) return true;
  const AltitudeCheckpoint state{P.hikeStart, P.altitudeFilter.checkpoint()};
  if (!P.altitudeEnabled || !isfinite(state.filter.startPressureHpa)) return true;
  if (g_prefs.putBytes("altitude", &state, sizeof(state)) == sizeof(state)) return true;
  LOGW(M_SD, "не удалось сохранить опору высоты");
  return false;
}

void saveRecordCheckpoint() {
  g_prefs.putULong("last",P.lastPointTime);
  EnergyCheckpoint state{P.hikeStart,P.usedMah};
  g_prefs.putBytes("energy",&state,sizeof(state));
  saveAltitudeCheckpoint();
}

// One NVS blob is the authoritative commit record; never publish an unverified write.
bool saveLifecycle(const hike::State& candidate) {
  const bool ok=hike::commit(H,candidate,
      [](const hike::State& value) { return g_prefs.putBytes("life",&value,sizeof(value))==sizeof(value); },
      [](hike::State& value) { return g_prefs.getBytes("life",&value,sizeof(value))==sizeof(value); });
  if (!ok) { H.phase=hike::ERROR; P.recording=false; }
  return ok;
}

// Preferences::isKey cannot distinguish an I/O failure from a missing
// key. Only NVS_NOT_FOUND permits migration of a pre-lifecycle installation.
bool readLegacyHike(uint32_t& id,bool migration) {
  if (migration && g_prefs.isKey("life")) return false;
  nvs_handle_t handle;
  if (nvs_open("vabu",NVS_READONLY,&handle)!=ESP_OK) return false;
  size_t len=0;
  bool ok=!migration || nvs_get_blob(handle,"life",nullptr,&len)==ESP_ERR_NVS_NOT_FOUND;
  if (ok) {
    const auto rc=nvs_get_u32(handle,"hike",&id);
    if (rc==ESP_ERR_NVS_NOT_FOUND) id=0;
    else if (rc!=ESP_OK) ok=false;
  }
  nvs_close(handle);
  return ok;
}

void loadLifecycle() {
  hike::State saved{};
  const auto n=g_prefs.getBytes("life",&saved,sizeof(saved));
  if (n==sizeof(saved) && hike::valid(saved)) H=saved;
  else {
    H=hike::State{};
    if (n || !readLegacyHike(H.id,true)) {
      H.phase=hike::ERROR;
      P.recording=false;
      return;
    }
    H.phase=H.id ? hike::RECOVERY : hike::IDLE;
    hike::seal(H);
    if (!saveLifecycle(H)) return;
  }
  if (H.phase!=hike::ACTIVE) P.recording=false;
}

void ensureStorage() {
  if (g_storageReady) return;
  storage::begin();
  if (P.hikeStart) {
    storage::openHike(P.hikeStart);
    const auto replay = storage::restoreCampHead(P.campN ? P.campBuf[0] : nullptr);
    if (replay == storage::CampReplay::Saved) {
      storage::consumeCamp(P,1);
      saveRecordCheckpoint();
      LOGW(M_SD, "Точка уже на SD после сна, CSV не проверен");
    } else if (replay == storage::CampReplay::Blocked) {
      g_sdError = true;
    }
  }
  g_storageReady = true;
  dlog::attachStorage();
}

// Журнал на SD. SD будим только когда есть что писать
void flushLog() {
  if (!dlog::pending()) return;
  if (!g_storageReady) guardedboot::mark(startguard::Phase::Reopen);
  ensureStorage();
  guardedboot::mark(startguard::Phase::Log);
  dlog::flush();
  guardedboot::mark(startguard::Phase::Clear);
}

// Часы переставили на d секунд (телефон или GPS). Все «когда в следующий раз» и «когда было» сдвигаем
// вместе с ними: иначе после перевода назад запись и маячок замолкают на эти d секунд, а пауза начинает
// новый поход. Номер похода (hikeStart) не трогаем — по нему поход узнают SD и телефон.
void onClockJump(int32_t d) {
  using logic::shiftTime;
  shiftTime(P.nextLogAt, d);
  shiftTime(P.nextBeaconAt, d);
  shiftTime(P.lastFlushAt, d);
  shiftTime(P.lastPointTime, d);
  shiftTime(P.goodTime, d);
  shiftTime(P.spoofAlertUntil, d);
  shiftTime(P.pressHistAt, d);
  P.altitudeFilter.resetTiming();
  g_altitudeGpsTime = 0;
  P.power.shiftTime(d);
  P.pulse.shiftTime(d);
  P.alerts.shiftTime(d);
  P.spoof.shiftTime(d);
  P.distance.shiftTime(d);
  // Записанное с включения по неверным часам — туда же (иначе в приложении данные «из будущего»,
  // а докачка «с последней точки» пропускает новые). Телефон шлёт время первой командой, до докачки
  if (H.phase != hike::ENDED && (d > 60 || d < -60) && g_shiftFromPoint != NO_SHIFT) {
    ensureStorage();  // после сна SD ещё может быть не открыта: иначе старые точки не сдвинутся
    const auto pending = storage::finishCampHeadBeforeShift(P.campN ? P.campBuf[0] : nullptr, P.campCsv[0]);
    if (pending == storage::CampReplay::Blocked) {
      // Preserve the exact old packet for a later retry on a verified card.
      g_sdError = true;
      LOGW(M_SD, "Время старых записей не исправлено, запись на SD не закончена");
    } else {
      if (pending == storage::CampReplay::Saved) {
        storage::consumeCamp(P,1);
      }
      storage::shiftTimes(g_shiftFromPoint, g_shiftFromMark, d);
      proto::Point p;
      for (uint8_t i = 0; i < P.campN; i++) {
        if (proto::decodePoint(P.campBuf[i], proto::POINT_ALT_SIZE, p)) {
          p.time += (uint32_t)d;
          proto::encodePoint(p, P.campBuf[i], proto::POINT_ALT_SIZE, true);
        }
      }
      // IDs are immutable, including when the RTC is corrected.
      if (!storage::sdOk()) {
        g_sdError = true;
        LOGW(M_SD, "Исправление времени на SD не подтверждено");
      } else {
        LOGI(M_SYS, "время записей с включения сдвинуто на %+ld с", (long)d);
      }
    }
  }
  g_shiftFromPoint = g_shiftFromMark = NO_SHIFT;
  g_hikeUntrusted = false;
  if (P.lastPointTime) saveRecordCheckpoint();
  N.now = clockx::now();
}

void newHike(uint32_t start) {
  g_campMotion.reset();
  g_cadence.sampled();
  // SD and life already committed this ID. Never derive a second ID here.
  g_fixAnnounced=false;
  P.hikeStart = start;
  P.altitudeEnabled = storage::altitudeTrack();
  P.altitudeFilter = altitude::Filter();
  P.altitudeEstimate = altitude::Estimate();
  P.altitudeFlags = 0;
  P.altitudeQuietSleep = false;
  g_altitudeGpsTime = 0;
  P.recording=true; P.usedMah=0;
  P.measurementGapPending=false;
  g_hikeUntrusted = false;
  P.distM = 0;
  P.stepDet.setCount(0);
  N.rest.reset(0);
  P.stepDet.resume();
  P.distance.reset(); P.startAnchor=false;
  P.haveGood = false;
  P.goodTime = 0;
  P.spoof.forgetLastGood();
  P.power = logic::PowerLogic();
  P.pulse = logic::GpsPulse();
  applySettings();
  P.power.update(N.now, N.pwr.controlPercent(), 0);
  limitRecordingDeadlines();
  N.src = 0;
  N.haveLat = false;
  N.lat = N.lon = 0;
  g_shiftFromPoint = g_shiftFromMark = clockx::trusted() ? NO_SHIFT : 0;
  P.campN = 0;
  P.lastPointTime = 0;
  g_prefs.putULong("hike", start);
  g_prefs.putULong("last", 0);
  if (g_storageReady) storage::openHike(start);
  LOGI(M_SYS, "новый поход %lu", (unsigned long)start);
}

bool readZoneVersion(bool& explicitRadii) {
  nvs_handle_t handle;
  if (nvs_open("vabu",NVS_READONLY,&handle)!=ESP_OK) return false;
  uint8_t flag=0;
  const auto rc=nvs_get_u8(handle,"blV2",&flag);
  nvs_close(handle);
  if (rc==ESP_ERR_NVS_NOT_FOUND) { explicitRadii=false; return true; }
  if (rc!=ESP_OK || flag>1) return false;
  explicitRadii=flag!=0;
  return true;
}

void loadBlacklist() {
  proto::BlEntry bl[proto::MAX_BLACKLIST];
  uint8_t n = 0;
  bool explicitRadii=true;
  if (!readZoneVersion(explicitRadii)) LOGW(M_SPOOF,"Не удалось проверить версию зон, беру радиусы с карты");
  if (!storage::loadBlacklist(bl,n,explicitRadii)) {
    // Известные ложные точки (ТЗ, раздел 7)
    bl[0] = {600346000, 305693000, 5000};
    bl[1] = {601161000, 313864000, 5000};
    n = 2;
  }
  double la[proto::MAX_BLACKLIST], lo[proto::MAX_BLACKLIST];
  uint16_t r[proto::MAX_BLACKLIST];
  for (uint8_t i = 0; i < n; i++) {
    if (!explicitRadii) blacklistdefaults::migrate(bl[i]);
    la[i] = bl[i].lat7 / 1e7;
    lo[i] = bl[i].lon7 / 1e7;
    r[i] = bl[i].radiusM;
  }
  P.spoof.setBlacklist(la, lo, r, n);
}

// ---------------------------------------------------------------------------
// Снимок и пакеты
// ---------------------------------------------------------------------------

int16_t s16(float v, float k) {
  if (isnan(v)) return proto::NA16;
  float x = roundf(v * k);
  if (x > 32767) x = 32767;
  if (x < -32767) x = -32767;
  return (int16_t)x;
}

// STATUS and the legacy POINT prefix encode metres in signed decimetres.
// Saturation would report a plateau at 3276.7 m on every higher summit.
int16_t absoluteHeightDm(float metres) {
  return metres >= -3276.7f && metres <= 3276.7f ? s16(metres, 10) : proto::NA16;
}

uint8_t hdop10(float h) { return (h >= 25.4f || isnan(h)) ? proto::HDOP_NA : (uint8_t)lroundf(h * 10); }

int32_t c7(double v) { return (int32_t)llround(v * 1e7); }

void observeAltitudeMotion(float ax, float ay, float az, uint32_t ms) {
  const float magnitudeSquared = ax * ax + ay * ay + az * az;
  const float dx = ax - P.altitudeLastAccel[0];
  const float dy = ay - P.altitudeLastAccel[1];
  const float dz = az - P.altitudeLastAccel[2];
  const bool quiet = magnitudeSquared >= 0.92f * 0.92f && magnitudeSquared <= 1.08f * 1.08f &&
      dx * dx + dy * dy + dz * dz <= 0.04f * 0.04f;
  if (!quiet) {
    g_altitudeQuietSamples = 0;
  } else if (P.altitudeQuietSleep) {
    g_altitudeQuietSamples = 50;
  } else if (!g_altitudeAccelSeen || ms - g_altitudeAccelAt > campsleep::altitudeFreshMs(g_cadence.planned)) {
    g_altitudeQuietSamples = 0;
  } else if (g_altitudeQuietSamples < 50) {
    ++g_altitudeQuietSamples;
  }
  P.altitudeQuietSleep = false;
  g_altitudeAccelSeen = true;
  g_altitudeAccelAt = ms;
  P.altitudeLastAccel[0] = ax;
  P.altitudeLastAccel[1] = ay;
  P.altitudeLastAccel[2] = az;
}

bool altitudeMpuQuiet(uint32_t ms) {
  return g_altitudeAccelSeen && g_altitudeQuietSamples >= 50 && ms - g_altitudeAccelAt <= campsleep::altitudeFreshMs(g_cadence.planned);
}

void updateAltitude(uint32_t ms) {
  if (!P.altitudeEnabled || H.phase != hike::ACTIVE) return;
  altitude::Sample input;
  input.timeS = N.now;
  input.pressureHpa = N.env.pressHpa;
  input.mpuQuiet = altitudeMpuQuiet(ms);
  const auto& parser = gps::parser();
  const auto& fix = parser.fix();
  const bool accepted = N.gpsOn && N.fix && N.src == 1 && !N.spoof && !N.recovering && gps::fixFresh();
  input.moving = P.power.moving() || (accepted && N.speedKmh > 1.8f);
  input.quietCamp = P.power.state()==logic::CAMP && P.recording && !N.gpsOn;
  if (accepted && N.altValid && fix.altValid && fix.fixType == 3 && parser.qualityFresh(ms) &&
      parser.verticalQualityFresh(ms) && N.satsUsed >= 5 && N.hdop > 0 && N.hdop <= 3 &&
      (!fix.haveVdop || (fix.vdop > 0 && fix.vdop <= 4)) &&
      fix.timeValid && fix.utc != g_altitudeGpsTime) {
    input.trustedGpsMslM = N.altGps;
  }

  const auto prior = P.altitudeFilter.checkpoint();
  const auto output = P.altitudeFilter.update(input);
  if (!output.observed) return;
  const bool gpsUsed = isfinite(input.trustedGpsMslM) && isfinite(output.relativeM);
  if (gpsUsed) g_altitudeGpsTime = fix.utc;
  P.altitudeEstimate = output;
  P.altitudeFlags = (input.mpuQuiet ? proto::ALT_MPU_QUIET : 0) |
      (output.stationary ? proto::ALT_STATIONARY : 0) |
      (output.gpsCorrection ? proto::ALT_GPS_CORRECTION : 0) |
      (gpsUsed ? proto::ALT_GPS_USED : 0) | (input.moving ? proto::ALT_MOVING : 0);
  const auto updated = P.altitudeFilter.checkpoint();
  if ((!isfinite(prior.startPressureHpa) && isfinite(updated.startPressureHpa)) ||
      (!isfinite(prior.gpsDatumM) && isfinite(updated.gpsDatumM))) saveAltitudeCheckpoint();
}

bool saveCalibration(int16_t dm) {
  auto sample=N.env;
  if (measurementsPaused() || !sensors::calibrateAltitude(dm/10.0f,sample)) return false;
  const float sea=sensors::seaLevel();
  using settingstore::Edit;
  if (!settingstore::commit(g_prefs,{
      Edit::real("sl",S.seaLevelHpa,sea),{"bc",Edit::U8,S.baroCalibrated,1}})) {
    sensors::setSeaLevel(S.seaLevelHpa);
    return false;
  }
  N.env=sample;
  S.seaLevelHpa=sea;
  S.baroCalibrated=true;
  return true;
}

void updatePressureTrend() {
  N.trend3h = N.env.ok ? P.pressHist.observe(N.now, N.env.pressHpa, P.pressHistAt) : NAN;
}

void readEnvAndPower(bool environment = true) {
  // Read the rolling shunt conversion before waking the BME280.
  g_sampleWithRadio = radio::state() != radio::State::OFF;
  g_sampleWithGps = gps::isOn();
  N.pwr = sensors::readPower(P.batteryLevel);
  if (!N.pwr.ok && sensors::presence().ina) dlog::counters().powerFail++;
  if (!environment) return;
  N.env = sensors::readEnv();
  if (!N.env.ok && sensors::presence().bme) dlog::counters().envFail++;
  updatePressureTrend();
}

proto::Status makeStatus() {
  proto::Status m{};
  m.time = N.now;
  m.mode = P.power.state();
  m.flags = (P.recording ? proto::F_RECORDING : 0) | (N.gpsOn ? proto::F_GPS_ON : 0) | (N.spoof ? proto::F_SPOOF : 0) |
            (clockx::trusted() ? proto::F_TIME_OK : 0) | (g_sdHealth.ok(g_sdError || g_incompleteRestore) ? proto::F_SD_OK : 0) |
            (P.power.low() ? proto::F_LOW_BATT : 0) | (P.alerts.unacked() ? proto::F_ALERT : 0);
  m.fix = !N.gpsOn ? 0 : (!N.fix ? 1 : (N.fixType >= 3 ? 3 : 2));
  m.satsUsed = N.satsUsed;
  m.satsView = N.satsView;
  m.hdop10 = N.fix ? hdop10(N.hdop) : proto::HDOP_NA;
  m.lat7 = N.haveLat ? c7(N.lat) : 0;
  m.lon7 = N.haveLat ? c7(N.lon) : 0;
  m.src = N.src | 0x80 | (N.recovering?0x40:0);
  m.spoofMask = N.spoofMask;
  m.altGps10 = N.altValid ? absoluteHeightDm(N.altGps) : proto::NA16;
  m.speed10 = (uint16_t)lroundf(N.speedKmh * 10);
  m.course10 = (uint16_t)lroundf(N.courseDeg * 10);
  m.tempRaw100 = s16(N.env.tempRaw, 100);
  m.tempCorr100 = s16(N.env.tempCorr, 100);
  m.hum100 = isnan(N.env.hum) ? 0 : (uint16_t)lroundf(N.env.hum * 100);
  m.pressPa = isnan(N.env.pressHpa) ? 0 : (uint32_t)lroundf(N.env.pressHpa * 100);
  m.altBaro10 = absoluteHeightDm(N.env.altBaro);
  if (P.altitudeEnabled) m.relativeAltM = s16(P.altitudeEstimate.relativeM, 1);
  m.trend100 = s16(N.trend3h, 100);
  m.battMv = N.pwr.reportedMv();
  m.battMa10 = s16(N.pwr.currentMa, 10);
  m.battPct = N.pwr.pct;
  m.usedMah = (uint16_t)fminf(P.usedMah, 65535);
  m.steps = P.stepDet.count();
  const float heading = compassusb::heading();
  m.heading10 = isfinite(heading) ? uint16_t(lroundf(heading * 10) % 3600) : 65535;
  m.distM = (uint32_t)P.distM;
  const auto& load = P.dischargeAverage.profile();
  const auto runtime = P.dischargeAverage.runtime(
      N.pwr.batteryKnown() ? N.pwr.pct : 255, BATT_CAPACITY_MAH);
  m.forecast = uint8_t(runtime.state);
  m.avgMa10 = load.all.tenths();
  m.movingMa10 = load.moving.tenths();
  m.restingMa10 = load.resting.tenths();
  m.bleMa10 = load.bluetooth.tenths();
  m.sleptS = P.sleptS;
  m.hoursLeft10 = uint16_t(lroundf(runtime.hours * 10));
  m.seq = P.seq++;
  m.alerts = P.alerts.active();
  return m;
}

proto::Beacon makeBeacon() {
  proto::Beacon b{};
  b.mode = P.power.state();
  b.flags = (P.recording ? proto::B_RECORDING : 0) | (N.fix && !N.spoof && !N.recovering ? proto::B_FIX : 0) |
            (N.spoof ? proto::B_SPOOF : 0) | (clockx::trusted() ? proto::B_TIME_OK : 0) |
            (g_sdHealth.ok(g_sdError || g_incompleteRestore) ? proto::B_SD_OK : 0);
  b.alerts = P.alerts.unacked();
  b.tempCorr100 = s16(N.env.tempCorr, 100);
  b.battPct = N.pwr.batteryKnown() ? N.pwr.pct : 255;
  b.satsUsed = N.fix ? N.satsUsed : 0;
  b.press10 = isnan(N.env.pressHpa) ? 0 : (uint16_t)lroundf(N.env.pressHpa * 10);
  b.lastRecord = P.lastPointTime;
  b.hikeId = P.hikeStart & 0xFFFF;
  b.counter = P.beaconCounter++;
  return b;
}

void sendPacketEvent(const uint8_t* b, size_t n) {
  if (n) radio::sendEvent(b, n);
}

void sendLifecycle(uint8_t result=255,uint32_t operation=0) {
  uint8_t b[20];
  sendPacketEvent(b,proto::encodeHikeState(H.phase,result,H.revision,H.id,H.endedAt,
      operation ? operation : H.operation,b,sizeof(b)));
}

void sendInfo(bool requestOptions = false) {
  proto::Info info{};
  info.fwMajor = FW_MAJOR;
  info.fwMinor = FW_MINOR;
  info.fwPatch = FW_PATCH;
  String chip = ESP.getChipModel();
  info.chip = chip.indexOf("S3") >= 0 ? 1 : (chip.indexOf("C3") >= 0 ? 2 : 0);
  info.uptime = clockx::uptimeS();
  info.nChecks = buildChecks(info.checks, true, &info.sdFreeMb, &info.sdTotalMb);
  info.gnssMask = gps::parser().systemsSeen();
  if (radio::canSendOptions()) {
    info.gnssMask |= proto::INFO_DEVICE_OPTIONS;
    // Opt in per request, never per connection. Other INFO packets keep the
    // old layout even when two phones reconnect between requests.
    if (requestOptions) {
      info.hasOptions=true;
      info.logMovingS=S.logMovingS;
      info.logCampS=S.logCampS;
      info.headingOffset10=lroundf(S.headingOffset*10);
      info.compassInverted=S.compassInverted;
      info.debug=S.debug;
    }
  }
  if (P.altitudeEnabled) info.gnssMask |= proto::INFO_ALTITUDE_TRACK;
  info.hikeStart = P.hikeStart;
  info.gpsMode = S.gpsMode;
  info.gpsPulseS = S.gpsPulseS;
  info.beaconS = S.beaconS;
  info.hasSettings=g_clientSettings; info.tempOffset100=S.tempOffset100; info.strideCm=lroundf(S.strideM*100);
  uint8_t b[128];
  sendPacketEvent(b, proto::encodeInfo(info, b, sizeof(b)));
  sendLifecycle();
}

void sendSats() {
  const size_t limit=radio::satelliteCapacity();
  if (!limit) return;
  const nmea::Parser& p = gps::parser();
  const uint32_t now=millis();
  const size_t count=p.satellitesInView(now);
  proto::Sat sats[proto::MAX_SATS];
  // Keep the receiver's order, reserving room for used satellites even
  // if a later constellation would otherwise be cut off by the MTU.
  size_t spare=limit;
  if (count>limit) {
    for (size_t i=0; i<count && spare; ++i) if (p.visibleSatellite(i,now).used) --spare;
  }
  size_t n=0;
  for (size_t i=0; i<count && n<limit; ++i) {
    const nmea::SatInfo s = p.visibleSatellite(i,now);
    if (!s.used) {
      if (!spare) continue;
      --spare;
    }
    sats[n++] = proto::Sat{s.system, s.prn, s.snr, (uint8_t)(s.used ? 1 : 0)};
  }
  uint8_t b[proto::MAX_PACKET];
  size_t len = proto::encodeSats(sats, n, b, sizeof(b));
  if (len) radio::sendStatus(b, len);
}

// ---------------------------------------------------------------------------
// GPS, подмена, запись
// ---------------------------------------------------------------------------

RTC_DATA_ATTR bool g_gpsDiagnostic=false;
RTC_DATA_ATTR uint16_t g_gpsDiagnosticCount=0;
void saveGpsDiagnostic(const spoof::Detector& before,const spoof::Input& input,
                       const spoof::Diagnostic::Meta& meta,spoof::Result result) {
  if(!g_gpsDiagnostic)return;
  uint8_t record[spoof::Diagnostic::CAP];
  size_t size=spoof::Diagnostic::encode(before,input,meta,result,record,sizeof(record));
  ensureStorage();
  if(!size || !storage::appendGpsDiagnostic(record,size)){
    g_gpsDiagnostic=false;LOGW(M_GPS,"GPS trace остановлен: ошибка записи/лимит 1 МиБ");return;
  }
  if(++g_gpsDiagnosticCount>=512){g_gpsDiagnostic=false;LOGI(M_GPS,"GPS trace завершён: 512 записей");}
}

void onFix() {
  const nmea::Parser& p = gps::parser();
  const nmea::Fix& f = p.fix();

  // Вышли из здания: первые фиксы после потери сигнала неточные (отражения, мало спутников) —
  // их не проверяем на подмену и не пишем в трек и километраж, иначе ложный «скачок» на каждом выходе.
  // Подменный сигнал «хороший» (HDOP низкий, спутников много) — его эта отсрочка не прячет, только на 5 с
  static uint32_t lastFixMs = 0;
  static uint8_t settle = 0;
  uint32_t ms = millis();
  if (ms - lastFixMs > 30000) settle = 0;  // сигнала не было 30+ с
  lastFixMs = ms;
  const uint8_t settleBefore=settle;
  bool rough = !p.qualityFresh(ms) || !isfinite(f.hdop) || f.hdop <= 0 || f.hdop > 5.0f || f.satsUsed < 4 || settle < 5;
  if (settle < 255) settle++;
  uint8_t usedSnr[nmea::MAX_SATS];
  size_t used = 0;
  for (size_t i = 0; i < p.satCount(); i++) {
    if (p.sat(i).used && p.snrFresh(p.sat(i).system,ms)) usedSnr[used++] = p.sat(i).snr;
  }
  spoof::Input in{};
  in.now = clockx::uptimeS();
  in.utcNow=N.now;
  in.timeTrusted = clockx::trusted();
  in.lat = f.lat;
  in.lon = f.lon;
  in.altValid = f.altValid;
  in.altGps = f.altM;
  in.baroValid = S.baroCalibrated && N.env.ok;
  in.altBaro = N.env.altBaro;
  in.gpsTimeValid = f.timeValid;
  in.gpsTime = f.utc;
  in.usedSnr = usedSnr;
  in.usedCount = used;
  in.steps = P.stepDet.count();
  spoof::Diagnostic::Meta meta;
  if(g_gpsDiagnostic){
    meta.bootCount=P.bootCount;meta.hikeId=P.hikeStart;meta.receiveMs=ms;for(unsigned i=0;i<4;i++)meta.age[i]=p.messageAge(i,ms);
    meta.qualityCurrent=p.qualityFresh(ms);
    for(unsigned i=0;i<4;i++)if(p.snrFresh(i,ms))meta.freshSnrSystems|=1u<<i;
    meta.hdop=f.hdop;meta.sats=f.satsUsed;meta.fixType=f.fixType;meta.quality=f.quality;
    meta.settle=settleBefore;meta.clockSource=clockx::source();meta.firmwarePatch=FW_PATCH;
  }
  if (rough) {
    saveGpsDiagnostic(P.spoof,in,meta,{false,0});
    N.fix = true;
    N.fixType = f.fixType;
    N.satsUsed = f.satsUsed;
    N.hdop = f.hdop;
    N.spoof = false;
    N.recovering = false;
    N.spoofMask = 0;
    N.src = 0;  // позиция — последняя достоверная
    N.altValid = false;
    N.speedKmh = 0;
    return;
  }
  spoof::Result r;
  if(g_gpsDiagnostic){
    const spoof::Detector before=P.spoof;
    r=P.spoof.check(in);meta.evaluated=true;saveGpsDiagnostic(before,in,meta,r);
  }else r=P.spoof.check(in);
  static bool clockMismatch = false;
  bool mismatch = (r.mask & spoof::R_TIME) != 0;
  if (mismatch && !clockMismatch) {
    LOGW(M_RTC, "UTC GPS=%lu ESP=%lu; сбой времени",
         (unsigned long)f.utc, (unsigned long)in.utcNow);
  } else if (!mismatch && clockMismatch && f.timeValid) {
    LOGI(M_RTC, "время GPS снова совпадает с часами");
  }
  clockMismatch = mismatch;

  // Время от GPS — только если часы не проверены и нет подозрения
#ifndef FAKE_SENSORS
  // В эмуляции время «GPS» берётся из самих часов — проверенным оно от этого не становится
  if (f.timeValid) {
    int32_t d = clockx::offerGps(f.utc, r.spoof);
    if (d) onClockJump(d);
  }
#endif

  N.fix = true;
  N.fixType = f.fixType;
  N.satsUsed = f.satsUsed;
  N.hdop = f.hdop;
  if(r.segmentStart||r.uncertain){
    P.gpsBreakPending=true;
    P.distance.breakGeometry();
  }
  N.spoof = r.detected();
  N.recovering = r.recovering();
  N.spoofMask = r.mask;
  if (r.spoof) {
    if (N.spoof) {
      P.spoofMaskLast = r.mask;
      P.spoofAlertUntil = N.now + 60;
    }
    // GPS отвергнут; ниже допускается только отдельная оценка по шагам и компасу.
    N.src = 0;
    N.altValid = false;
    N.speedKmh = 0;
  } else {
    if (!P.haveGood || spoof::distanceM(P.goodLat,P.goodLon,f.lat,f.lon)>fmaxf(5,f.hdop*3)) {
      P.haveGood=true; P.goodLat=f.lat; P.goodLon=f.lon;
    }
    // Retain the original GGA for spoof diagnostics above. Only a
    // representable height may be published or used for drift correction.
    N.altValid = f.altValid && altitude::representableGpsHeight(f.altM);
    N.altGps = N.altValid ? f.altM : NAN;
    P.goodAlt=N.altGps; P.goodTime=N.now;
    P.startAnchor=false;
    N.src = 1;
    N.speedKmh = f.speedKmh;
    N.courseDeg = f.courseDeg;
    N.lat = f.lat;
    N.lon = f.lon;
    N.haveLat = true;
    if (!g_fixAnnounced) {
      g_fixAnnounced = true;
      ui::play(ui::Sound::Gps);
    }
  }
}

void flushCamp() {
  if (!P.campN) return;
#ifdef V2_START_GUARD
  const auto parent=guardedboot::mark(startguard::Phase::Camp);
#endif
  ensureStorage();
  const uint8_t saved=storage::appendCamp(P.campBuf,P.campCsv,P.campN,g_sdError);
  if (saved) {
    storage::consumeCamp(P,saved);
    saveRecordCheckpoint();
  }
  if (!P.campN) P.lastFlushAt=N.now;
  dlog::flush();
#ifdef V2_START_GUARD
  guardedboot::mark(parent);
#endif
}

proto::Point makeTrackPoint(bool gap,const proto::Command* anchor=nullptr) {
  const bool startAnchor=anchor!=nullptr;
  proto::Point p{};
  p.time = N.now;
  bool paused = gap || !P.recording;
  const bool haveGps = !startAnchor && !paused && N.gpsOn && N.fix && N.haveLat && P.haveGood &&
      !N.spoof && !N.recovering && N.src == 1 && gps::fixFresh();
  // На паузе (едем на машине и т. п.) — только датчики: без координат, в трек и километраж не идёт
  if (anchor) {
    p.lat7=anchor->lat7;
    p.lon7=anchor->lon7;
  } else if (!paused && (haveGps || P.haveGood)) {
    p.lat7=c7(haveGps?N.lat:P.goodLat);
    p.lon7=c7(haveGps?N.lon:P.goodLon);
  }
  p.src=paused ? proto::SRC_PAUSE : (haveGps?1:0);
  p.startAnchor=startAnchor;
  p.policy2=true;p.uncertain=!paused&&!startAnchor&&N.recovering;
  p.measurementGap=!gap && P.measurementGapPending;
  p.breakBefore=gap || p.measurementGap || (haveGps&&P.gpsBreakPending);
  p.spoof = !startAnchor && !paused && N.spoof;
  p.spoofMask = !startAnchor && !paused?N.spoofMask:0;
  if (p.spoof || p.uncertain) {
    const nmea::Fix& f = gps::parser().fix();
    p.spoofLat7 = c7(f.lat);
    p.spoofLon7 = c7(f.lon);
  }
  p.tempRaw100 = s16(N.env.tempRaw, 100);
  p.tempCorr100 = s16(N.env.tempCorr, 100);
  p.hum100 = isnan(N.env.hum) ? 0 : (uint16_t)lroundf(N.env.hum * 100);
  p.pressPa = isnan(N.env.pressHpa) ? 0 : (uint32_t)lroundf(N.env.pressHpa * 100);
  p.altBaro10 = absoluteHeightDm(N.env.altBaro);
  p.altGps10 = haveGps && N.altValid ? absoluteHeightDm(N.altGps) : proto::NA16;
  // A restart separator has a fresh pressure reading but no new filter
  // estimate yet. Repeating the previous leg would count an offline climb.
  if (P.altitudeEnabled && !gap) {
    const auto& parser = gps::parser();
    const auto& fix = parser.fix();
    const uint32_t ms = millis();
    const bool fresh = N.gpsOn && gps::fixFresh() && parser.qualityFresh(ms);
    p.relativeAltM = s16(P.altitudeEstimate.relativeM, 1);
    p.altCorrection10 = s16(P.altitudeEstimate.correctionM, 10);
    p.altitudeFlags = P.altitudeFlags;
    if (fresh) {
      if (fix.altValid && altitude::representableGpsHeight(fix.altM))
        p.rawGpsAltM = s16(fix.altM, 1);
      if (parser.verticalQualityFresh(ms)) {
        p.gpsFixType = fix.fixType;
        if (fix.haveVdop && fix.vdop > 0) p.vdop10 = hdop10(fix.vdop);
      }
    }
  }
  p.battMv = N.pwr.reportedMv();
  p.battPct = N.pwr.pct;
  p.sats = N.fix ? N.satsUsed : 0;
  p.hdop10 = N.fix ? hdop10(N.hdop) : proto::HDOP_NA;
  p.steps = P.stepDet.count();
  p.heading10 = (uint16_t)lroundf(N.courseDeg * 10);
  p.speed10 = haveGps ? (uint16_t)lroundf(N.speedKmh * 10) : 0;
  return p;
}

void publishTrackPoint(const proto::Point& p) {
  if (g_navigationHike == H.id) g_navigationTrack.append(p);
  if(p.src==1&&!g_sdError)P.gpsBreakPending=false;
  if(p.measurementGap&&!g_sdError)P.measurementGapPending=false;
  if (radio::live() || p.startAnchor) {
    uint8_t b[proto::POINT_ALT_SIZE];
    sendPacketEvent(b, proto::encodePoint(p, b, sizeof(b), radio::altitudePackets() && P.altitudeEnabled));
  }
}

void logPoint(bool gap=false) {
  if (measurementsPaused()) return;
  if (H.phase!=hike::ACTIVE && !gap) return;
  const auto p=makeTrackPoint(gap);
  const bool paused=p.src==proto::SRC_PAUSE;
  bool camp = paused || P.power.state() == logic::CAMP || P.power.state() == logic::CRITICAL ||
              (P.power.state() == logic::ECONOMY && !P.power.moving());
  if (camp) {
    // На стоянке копим в RTC-памяти — SD не трогаем на каждой записи
    if (P.campN>=CAMP_BUF) flushCamp();
    if (P.campN>=CAMP_BUF ||
        proto::encodePoint(p, P.campBuf[P.campN], proto::POINT_ALT_SIZE, true) != proto::POINT_ALT_SIZE) {
      // The beacon must keep the actual last sample time. The next
      // accepted packet will tell the app there was a measurement gap.
      g_sdError=true;
      P.measurementGapPending=true;
      P.gpsBreakPending=true;
      P.distance.breakGeometry();
      return;
    }
    P.campCsv[P.campN] = {p.src == 1 ? N.courseDeg : 0.0f, N.pwr.ok ? N.pwr.currentMa : NAN};
    ++P.campN;
    P.lastPointTime = p.time;
    if (P.campN >= CAMP_BUF || N.now - P.lastFlushAt >= SD_FLUSH_S) flushCamp();
  } else {
    flushCamp();
    ensureStorage();
    P.lastPointTime = p.time;
    if (!storage::appendImmediatePoint(p, storage::CsvExtra{N.courseDeg, N.pwr.currentMa})) {
      if (!g_sdError) LOGE(M_SD, "запись точки на SD не удалась — пишу только в память");
      g_sdError = true;
      dlog::counters().sdFail++;
    }
    // Время последней записи в NVS — раз в 30 записей (~5 мин): бережём флеш
    static uint8_t sinceSave = 0;
    static uint32_t checkedHike = 0;
    if (checkedHike!=P.hikeStart) {
      // The marker is needed only for the first point. If it is missing
      // or unreadable, write now, then resume the usual 30-point cadence.
      // A broken scalar must not rewrite energy and altitude on every fix.
      checkedHike=P.hikeStart;
      sinceSave=g_prefs.getULong("last",0) ? 0:29;
    }
    if (++sinceSave >= 30) {
      sinceSave = 0;
      saveRecordCheckpoint();
    }
  }
  publishTrackPoint(p);
}

uint8_t commitStart(const proto::Command& c) {
  if (H.phase!=hike::ACTIVE || !H.id || H.id!=P.hikeStart || c.time!=H.id ||
      !P.recording || g_incompleteRestore || g_sdError ||
      (N.src==1 && N.fix && !N.spoof)) return proto::ACK_BUSY;
  ensureStorage();
  if (!storage::sdOk() || storage::hikeStart()!=H.id) return proto::ACK_BUSY;
  flushCamp();
  if (P.campN || g_sdError || !storage::verifyClosedCheckpoint()) return proto::ACK_BUSY;

  // A repeated GATT write can reach us before the next tick. An ordinary
  // measurement in the same second must not hide a new manual reference.
  if (P.startAnchor && P.lastPointTime==N.now &&
      c7(P.startLat)==c.lat7 && c7(P.startLon)==c.lon7) {
    const auto n=storage::pointCount();
    proto::Point prior{};
    if (!n || !storage::readPoint(n-1,prior)) return proto::ACK_BUSY;
    if (prior.startAnchor && prior.time==N.now && prior.lat7==c.lat7 && prior.lon7==c.lon7)
      return proto::ACK_OK;
  }
  const auto p=makeTrackPoint(false,&c);
  const auto status=storage::appendStartPoint(p,{N.courseDeg,N.pwr.currentMa});
  if (status==storage::StartWrite::Refused || status==storage::StartWrite::Uncertain) {
    if (status==storage::StartWrite::Uncertain) g_sdError=true;
    dlog::counters().sdFail++;
    LOGW(M_SD,"запись ручной привязки на SD не подтверждена");
    return proto::ACK_BUSY;
  }
  if (status==storage::StartWrite::CsvWarning) {
    dlog::counters().sdFail++;
    LOGW(M_SD,"ручная привязка на SD, ошибка CSV");
  }
  P.startAnchor=true;
  P.startLat=p.lat7/1e7;
  P.startLon=p.lon7/1e7;
  N.lat=P.startLat;
  N.lon=P.startLon;
  N.haveLat=true;
  N.src=4;
  P.lastPointTime=p.time;
  P.spoof.setManualReference(P.startLat,P.startLon,clockx::uptimeS());
  P.gpsBreakPending=true;
  N.recovering=false;
  N.spoof=false;
  N.spoofMask=0;
  P.distance.breakGeometry();
  P.nextLogAt=N.now+P.power.logIntervalS();
  publishTrackPoint(p);
  saveRecordCheckpoint();
  LOGI(M_SYS,"старт задан пользователем");
  return proto::ACK_OK;
}

marks::Result addMark(uint8_t type, const char* text, uint8_t textLen) {
  if (H.phase != hike::ACTIVE || !P.recording || !H.id || P.hikeStart != H.id)
    return {marks::Status::Refused, 0, false};
  proto::Mark m{};
  m.time = N.now;
  m.type = type;
  // N is the accepted solution. A newer raw RMC may still await spoof checks.
  const bool located = marks::setPosition(m, N, P.haveGood && gps::fixFresh());
  m.textLen = uint8_t(proto::utf8Limit(text, textLen, proto::MAX_TEXT));
  memcpy(m.text, text, m.textLen);
  ensureStorage();
  if (storage::hikeStart() != H.id) return {marks::Status::Refused, 0, false};
  const auto status = storage::appendMark(m);
  const marks::Result result{status, m.id, located};
  if (!result.stored()) {
    if (status == marks::Status::Failed || status == marks::Status::Volatile) {
      g_sdError = true;
      dlog::counters().sdFail++;
      LOGE(M_SD, "запись метки на SD не подтверждена");
    }
    return result;
  }
  if (status == marks::Status::CsvWarning) {
    dlog::counters().sdFail++;
    LOGW(M_SD, "метка #%u на SD, ошибка CSV", m.id);
  }
  LOGI(M_UI, "метка #%u тип %u", m.id, type);
  // Only announce a mark after its binary SD record has been read back.
  uint8_t b[96];
  sendPacketEvent(b, proto::encodeMark(m, b, sizeof(b)));
  return result;
}

// Restore into a fresh accumulator. A read fault must not publish half a
// distance or count the same steps twice when RESUME retries the pass.
bool restoreSavedTrack(bool retry) {
  if (retry && !g_incompleteRestore) return true;
  if (!H.id || P.hikeStart!=H.id || P.recording || P.campN) return false;
  if (retry) ensureStorage();
  if (storage::hikeStart()!=H.id || !storage::sdOk() ||
      P.altitudeEnabled!=storage::altitudeTrack()) return false;
  if (retry && (g_sdError || !storage::pointCount() || !storage::verifyClosedCheckpoint())) return false;

  walking::Distance distance;
  walking::GpsTail gpsTail;
  auto filter=P.altitudeFilter.checkpoint();
  auto estimate=P.altitudeEstimate;
  uint32_t last=0, steps=0, goodTime=0;
  bool haveGood=false, anchor=false;
  double startLat=0,startLon=0,goodLat=0,goodLon=0;
  const bool complete=storage::forEachPoint([&](const proto::Point& p) {
    if (P.altitudeEnabled) {
      const float pressure=p.pressPa/100.0f;
      if (!isfinite(filter.startPressureHpa) && pressure>=300 && pressure<=1100)
        filter.startPressureHpa=pressure;
      if (p.relativeAltM!=proto::NA16 && p.altCorrection10!=proto::NA16) {
        filter.correctionM=p.altCorrection10/10.0f;
        estimate.relativeM=p.relativeAltM;
        estimate.correctionM=filter.correctionM;
      }
    }
    const bool gps=distance.restorePoint(p,S.strideM,&gpsTail);
    steps=p.steps;
    if (p.startAnchor) { anchor=true; startLat=p.lat7/1e7; startLon=p.lon7/1e7; }
    if (gps) { haveGood=true; goodLat=p.lat7/1e7; goodLon=p.lon7/1e7; goodTime=p.time; anchor=false; }
    last=p.time;
  });
  if (!complete) return false;
  P.distance=distance;
  P.distM=distance.meters();
  N.kilometerBell.restored(H.id, P.distM);
  P.stepDet.setCount(steps);
  P.startAnchor=anchor; P.startLat=startLat; P.startLon=startLon;
  P.haveGood=haveGood; P.goodLat=goodLat; P.goodLon=goodLon; P.goodTime=goodTime;
  if (haveGood) P.spoof.restoreLastGood(goodLat,goodLon,goodTime);
  P.lastPointTime=last;
  if (P.altitudeEnabled) {
    P.altitudeFilter.restore(filter);
    P.altitudeEstimate=estimate;
  }
  g_incompleteRestore=false;
  return true;
}

void resumeRecording(bool routeEnabled) {
  N.rest.reset(P.stepDet.count());
  g_campMotion.reset();
  g_cadence.sampled();
  P.altitudeFilter.resetTiming();
  g_altitudeGpsTime=0;
  P.recording=routeEnabled;
  P.power.resumeSteps(P.stepDet.count());  // не объединять серию шагов через ручную паузу
  P.stepDet.resume();
  P.distance.breakGeometry();
  P.distance.update(N.now,P.stepDet.count(),false,false,0,0,0,S.strideM);
  P.haveGood=false;
  P.gpsBreakPending=true;
  // A manual pause keeps its monotonic clock and the GPS quarantine.
  // Recovery after a power cycle explicitly clears the old reference.
  P.spoof.interruptMeasurements();
  P.nextLogAt=N.now+1;
}

bool sdFault() {
  // A sleeping card has no fresh health status. Preserve its acknowledgement.
  return g_incompleteRestore || g_sdError || (g_storageReady ? !storage::sdOk() : (P.alerts.active() & proto::AL_SD_ERROR));
}

void updateAlerts(uint8_t active) {
  logic::Alerts::Decision d = P.alerts.update(N.now, active);
  if (d.openWindow) {
    LOGI(M_SYS, "тревога 0x%02X, новые 0x%02X — открываю окно", P.alerts.active(), d.fresh);
    if (!radio::connected()) radio::openWindow(makeBeacon(), false);
    uint8_t snd = d.fresh ? d.fresh : P.alerts.unacked();
    ui::play(polimer_sounds::alert(snd,active));
    uint8_t b[16];
    // ALERT, like a beacon, has no voltage field to distinguish a missing sample.
    const uint8_t pct = !measurementsPaused() && N.pwr.batteryKnown() ? N.pwr.pct : 255;
    sendPacketEvent(b, proto::encodeAlert(N.now, P.alerts.active(), d.fresh, pct, P.spoofMaskLast, b, sizeof(b)));
  }
}

void actionFailed(bool card=false) {
  if (card || sdFault()) updateAlerts(P.alerts.active() | proto::AL_SD_ERROR);
  else ui::play(ui::Sound::Fail);
}

uint8_t commitMeasurementRecording(bool recording) {
  if (H.phase!=hike::ACTIVE) return proto::ACK_BUSY;
  if (P.recording==recording)
    return settingstore::write8(g_prefs,"rec",recording) ? proto::ACK_OK:proto::ACK_BUSY;
  if (recording && !restoreSavedTrack(true)) return proto::ACK_BUSY;
  if (!recording) {
    ensureStorage();
    flushCamp();
    if (g_sdError || P.campN || !storage::sdOk()) return proto::ACK_BUSY;
  }
  if (!settingstore::write8(g_prefs,"rec",recording)) return proto::ACK_BUSY;
  g_consoleGps.clear(); // only a committed transition ends the current diagnostic
  N.now=clockx::now();
  if (recording) {
    sensors::begin(false);
    g_lastEnvMs=0;
    resumeRecording(true);
    P.measurementGapPending=true;
  } else {
    P.recording=false;
    P.batteryLevel.interrupt();
    P.distance.update(N.now,P.stepDet.count(),false,false,0,0,0,S.strideM);
    gps::power(false);
    sensors::pauseMeasurements();
    P.pulse.stop();
    P.startAnchor=false;
    N.gpsOn=N.fix=N.haveLat=N.altValid=N.spoof=N.recovering=false;
    N.spoofMask=N.satsUsed=N.satsView=0;
    N.speedKmh=0;
    N.src=0;
  }
  return proto::ACK_OK;
}

uint8_t setMeasurementRecording(bool recording) {
  const bool before=P.recording;
  const uint8_t result=commitMeasurementRecording(recording);
  if (result==proto::ACK_OK) ui::play(polimer_sounds::recordingChange(before,P.recording));
  else if (H.phase==hike::ACTIVE) {
    LOGW(M_SYS,"RECORD %u busy: SD=%u fault=%u retry=%u queue=%u restore=%u",
         recording, storage::sdOk(), bool(g_sdError), g_sdError.pending(), P.campN, g_incompleteRestore);
    actionFailed();
  }
  return result;
}

// setup() and recovery must agree even if the second NVS access would
// succeed. Keep the decision only for this boot, never across deep sleep.
bool coldStartPaused() {
  static const bool paused=[]() -> bool {
    nvs_handle_t handle;
    if (nvs_open("vabu",NVS_READONLY,&handle)==ESP_OK) {
      uint8_t rec=0;
      const auto rc=nvs_get_u8(handle,"rec",&rec);
      nvs_close(handle);
      if (rc==ESP_OK && rec<=1) return rec==0;
      if (rc==ESP_ERR_NVS_NOT_FOUND) return false; // Before pause support.
    }
    LOGW(M_SYS,"Не удалось проверить флаг записи, оставляю измерения на паузе");
    return true;
  }();
  return paused;
}

// Deliberate OFF already commits RECOVERY. Only the durable ACTIVE state from
// an interrupted run is eligible, and the gap must reach SD before resuming.
void recoverColdBoot() {
  if (H.phase!=hike::ACTIVE) return;
  const auto recovery=hike::afterBoot(H,true);
  if (recovery.phase==hike::ERROR) {H=recovery;return;}
  const bool poweredOn=!powergate::sliderProfile() || powergate::switchOn();
  if (poweredOn && coldStartPaused()) {
    P.recording=false;
    return;
  }
  if (g_incompleteRestore) { saveLifecycle(recovery); return; }
  const uint32_t count=storage::pointCount();
  const uint32_t tail=storage::lastPointTime();
  uint32_t last=0;
  for (uint32_t i=count;tail && i>0;--i) {
    proto::Point point{};
    if (!storage::readPoint(i-1,point)) break;
    if (point.src==proto::SRC_PAUSE && point.breakBefore) continue;
    last=point.time;
    break;
  }
  N.now=clockx::now();
  if (poweredOn && last && hike::canAutoResume(H,N.now,last,clockx::trusted()) &&
      storage::verifyClosedCheckpoint()) {
    // The phone stores one point per second. Never replace the last measurement.
    if (N.now==tail) {delay(1000);N.now=clockx::now();}
    if (N.now>tail && (!powergate::sliderProfile() || powergate::switchOn()) &&
        hike::canAutoResume(H,N.now,last,clockx::trusted())) {
      P.recording=true;
      logPoint(true);
      P.recording=false;
      flushCamp();
      if (!g_sdError && !P.campN && storage::verifyClosedCheckpoint()) {
        if (saveLifecycle(hike::afterBoot(H,true,true))) {
          P.spoof.forgetLastGood();
          resumeRecording(true);
          LOGI(M_SYS,"поход продолжен после перезапуска, с последней точки %lu с", (unsigned long)(N.now-last));
        }
        return;
      }
    }
  }
  saveLifecycle(recovery);
}

uint8_t commitHike(uint8_t action,uint32_t expectedId,uint32_t revision,uint32_t operation,bool& cardError) {
  const bool paused=measurementsPaused();
  if (hike::replay(H,action,expectedId,revision,operation)) return proto::ACK_OK;
  uint32_t newId=0;
  if (action==hike::START) {
    uint32_t previous=0;
    if (!readLegacyHike(previous,false) || previous==UINT32_MAX || H.id==UINT32_MAX)
      return proto::ACK_BUSY;
    newId=max(N.now,max(H.id,previous)+1);
  }
  hike::State next;
  uint8_t result=hike::transition(H,action,expectedId,revision,operation,newId,
      clockx::trusted()?N.now:0,next);
  if (result!=proto::ACK_OK) return result;
  // Finishing never switches hike files. A diagnostic transfer only reads /logs.
  const bool finishing = action == hike::FINISH;
  if (g_sync.blocksChange(finishing)) return proto::ACK_BUSY;
  for (const auto& job:g_syncWait) if (job.blocksChange(finishing)) return proto::ACK_BUSY;
  ensureStorage();
  if (!storage::sdOk() || g_sdError) return proto::ACK_BUSY;
  // Only ACTIVE interprets rec. Verify it while the old state is still
  // IDLE, ENDED or RECOVERY. A cut before the life commit cannot start
  // a hike, and a cut after it cannot inherit another hike's pause.
  if (!finishing && !settingstore::write8(g_prefs,"rec",true)) return proto::ACK_BUSY;
  if (action==hike::START) {
    if (!storage::ensureArchiveReserve()) {
      cardError=true;
      LOGW(M_SD,"Недостаточно места для нового похода");
      return proto::ACK_BUSY;
    }
    // Preserve the previous completion before moving on to a new ID.
    if (H.phase==hike::ENDED && !storage::saveCompletion(H.id,&H,sizeof(H))) {
      LOGW(M_SD,"START previous .end");
      cardError=true;
      return proto::ACK_BUSY;
    }
    const char* stage=nullptr;
    if (!storage::prepareHike(newId,&stage)) {
      LOGW(M_SD,"START %s",stage ? stage : "prepare");
      cardError=true;
      storage::openHike(H.id);
      return proto::ACK_BUSY;
    }
    const bool prepared = targetPrepared();
    if (prepared || g_activeTarget.hike == next.id) {
      // A retry can reuse a proposed ID after an interrupted start. Replace its old target.
      TargetRecord target{next.id, next.revision,
                          prepared ? g_pendingTarget.position : navigation::Coordinate{},
                          prepared ? 1u : 0u};
      if (!hike::saveTarget(g_prefs, "navActive", target)) { storage::openHike(H.id); return proto::ACK_BUSY; }
      g_activeTarget = target;
    }
  } else {
    if (action==hike::FINISH && H.phase==hike::ACTIVE && N.now>P.lastPointTime) logPoint();
    if (action==hike::RESUME) {
      if (!restoreSavedTrack(true)) { cardError=true; return proto::ACK_BUSY; }
      logPoint(true);
    }
    flushCamp();
    if (g_sdError || P.campN || !storage::sdOk()) return proto::ACK_BUSY;
    if (action == hike::FINISH && !storage::verifyClosedCheckpoint()) { cardError=true; return proto::ACK_BUSY; }
  }
  if (!saveLifecycle(next)) return proto::ACK_BUSY;
  g_consoleGps.clear();
  if (action==hike::START) {
    newHike(newId); P.nextLogAt=N.now;
    if (P.altitudeEnabled) {
      readEnvAndPower();
      updateAltitude(millis());
    }
  } else if (action==hike::RESUME) {
    P.spoof.forgetLastGood();
    resumeRecording(true);
    LOGI(M_SYS,"поход продолжен после прерывания; время разрыва неизвестно");
  } else {
    P.recording=false;
    if (!settingstore::write8(g_prefs,"rec",false)) LOGW(M_SYS,"Не удалось сохранить флаг остановки");
    if (paused) { sensors::begin(false); g_lastEnvMs=0; }
    gps::power(false); N.gpsOn=false;
    // NVS already contains END. Failure of this mirror must not reopen the hike.
    cardError=!storage::saveCompletion(H.id,&H,sizeof(H));
    if (cardError) LOGW(M_SD,"END в NVS; копия .end пока не записана");
    saveAltitudeCheckpoint();
    g_incompleteRestore=false;
    LOGI(M_SYS,"поход завершён %lu",(unsigned long)H.id);
  }
  return proto::ACK_OK;
}

uint8_t changeHike(uint8_t action,uint32_t expectedId,uint32_t revision,uint32_t operation) {
  const uint32_t before=H.revision;
  bool cardError=false;
  const auto result=commitHike(action,expectedId,revision,operation,cardError);
  if (cardError) actionFailed(true);
  else if (result==proto::ACK_OK) ui::play(polimer_sounds::hikeChange(action,before,H.revision));
  else if (result==proto::ACK_BUSY && expectedId==H.id && revision==before) actionFailed();
  return result;
}

// ---------------------------------------------------------------------------
// Синхронизация
// ---------------------------------------------------------------------------

void startSync(uint8_t what, uint32_t since, uint8_t logLimit) {
  if (what != proto::CMD_SYNC_LOG) flushCamp();
  ensureStorage();
  SyncJob j;
  j.active = true;
  j.what = what;
  j.epoch = radio::clientEpoch();
  if (what == proto::CMD_SYNC_TRACK) {
    j.idx = storage::firstPointSince(since);
    j.end = storage::pointCount();
  } else if (what == proto::CMD_SYNC_LOG) {
    j.logLimit = logLimit;
    dlog::flush();  // свежие строки — сначала на SD, выгрузка идёт оттуда
    j.idx = dlog::syncStart(since);
    j.end = dlog::syncEnd();
  } else {
    j.idx = storage::firstMarkSince(since);
    j.end = storage::markCount();
  }
  if (what != proto::CMD_SYNC_LOG) {
    // Still deliver available PSRAM data, but never certify a partial SD snapshot.
    j.checkSnapshot(!g_incompleteRestore && !g_sdError && !P.campN && (!P.hikeStart || storage::verifyClosedCheckpoint()));
  }
  if (g_sync.active) g_syncWait[syncSlot(what)] = j;
  else g_sync = j;
}

void discardStaleTransfers() {
  const uint32_t epoch = radio::clientEpoch();
  if (!radio::secured() || !g_archive.belongsTo(epoch)) g_archive.cancel();
  if (!radio::secured() || g_sync.epoch != epoch) {
    g_sync.active = false;
    for (SyncJob& w : g_syncWait) w.active = false;
  }
}

void pumpSync() {
  if (!g_sync.active || (g_sync.logOnly() && g_archive.active())) {
    if (g_archive.active()) {
      ensureStorage();
      g_archive.pump(H, [](const uint8_t* bytes, size_t length) {
        return g_archive.belongsTo(radio::clientEpoch()) && radio::sendEvent(bytes, length);
      });
    }
    return;
  }
  if (g_sync.logOnly() && !g_sync.logReady(millis())) return;
  // A full LOG is 17 header bytes and up to 80 UTF-8 bytes.
  static_assert(proto::MAX_PACKET >= 17 + proto::MAX_LOG_TEXT, "LOG packet truncated");
  uint8_t b[proto::MAX_PACKET];
  // Порция за итерацию: темп ограничен буферами BLE — подобрать на железе
  for (int i = 0; i < 4 && g_sync.idx < g_sync.end; i++) {
    size_t n = 0;
    if (g_sync.what == proto::CMD_SYNC_TRACK) {
      proto::Point p;
      if (storage::readPoint(g_sync.idx, p))
        n = proto::encodePoint(p, b, sizeof(b), radio::altitudePackets() && P.altitudeEnabled);
    } else if (g_sync.what == proto::CMD_SYNC_LOG) {
      n = dlog::syncRead(g_sync.idx, b, sizeof(b));
    } else {
      proto::Mark m;
      if (storage::readMark(g_sync.idx, m)) n = proto::encodeMark(m, b, sizeof(b));
    }
    if (g_sync.epoch != radio::clientEpoch()) break;
    if (!g_sync.push(b, n, radio::sendEvent)) {
      if (g_sync.logOnly()) g_sync.delayLog(millis());
      break;
    }
  }
  if (g_sync.idx >= g_sync.end) {
    // SYNC_DONE тоже не терять: без него приложение считает, что выгрузка ещё идёт
    if (g_sync.epoch != radio::clientEpoch()) return;
    if (!radio::sendEvent(b, proto::encodeSyncDone(g_sync.what, g_sync.doneCount(), b, sizeof(b)))) {
      if (g_sync.logOnly()) g_sync.delayLog(millis());
      return;
    }
    if (g_sync.failed) LOGW(M_SD,"Неполная выгрузка 0x%02X",g_sync.what);
    if (!g_sync.logOnly() || (!g_sync.logLimit && g_sync.sent))
      LOGD(M_BLE, "выгрузка 0x%02X: %lu записей", g_sync.what, (unsigned long)g_sync.sent);
    g_sync.active = false;
    for (SyncJob& w : g_syncWait) {
      if (w.active) {
        g_sync = w;
        w.active = false;
        break;
      }
    }
  } else {
    delay(4);
  }
}

// ---------------------------------------------------------------------------
// Команды телефона
// ---------------------------------------------------------------------------

ota::Conditions otaConditions(){
 bool syncing=g_sync.active || g_archive.active();for(const auto& job:g_syncWait)syncing|=job.active;
 ota::Conditions c;c.idle=(H.phase==hike::IDLE||H.phase==hike::ENDED)&&!P.recording&&!syncing;
 c.storage=storage::sdOk()&&!g_sdError&&!P.campN;c.on=powergate::switchOn()&&!g_sliderOff.busy();
 c.powerKnown=!i2cguard::blocked()&&N.pwr.batteryKnown()&&isfinite(N.pwr.voltage);c.voltage=N.pwr.voltage;c.percent=N.pwr.pct;return c;
}

void handleCommand(const uint8_t* data, size_t len) {
  radio::touch();
  if (len >= 2 && data[0] == proto::VERSION && data[1] == proto::CMD_ARCHIVE) {
    if (radio::secured() && !ota::exclusive() && !g_sliderOff.busy() &&
        (!powergate::sliderProfile() || powergate::switchOn()))
      g_archive.accept(data, len, radio::clientEpoch());
    return;  // Tokenized archive replies replace the generic ACK.
  }
  if(!powergate::sliderProfile()||powergate::switchOn()){
    if(ota::handle(data,len,otaConditions()))return;
  }
  if(ota::exclusive() && proto::commandCode(data,len)!=proto::CMD_SESSION && proto::commandCode(data,len)!=proto::CMD_GET_INFO){
    uint8_t b[8];sendPacketEvent(b,proto::encodeAck(proto::commandCode(data,len),proto::ACK_BUSY,b,sizeof(b)));return;
  }
  proto::Command c;
  uint8_t res = proto::decodeCommand(data, len, c);
  uint8_t code = proto::commandCode(data, len);
  uint8_t b[64];
  if(powergate::sliderProfile() && (!powergate::switchOn() || g_sliderOff.busy())){
    sendPacketEvent(b,proto::encodeAck(code,proto::ACK_BUSY,b,sizeof(b)));
    return;
  }
  if (res != proto::ACK_OK) {
    LOGW(M_CMD, "команда 0x%02X отклонена: код %u, %u байт", code, res, (unsigned)len);
    sendPacketEvent(b, proto::encodeAck(code, res, b, sizeof(b)));
    return;
  }
  if(g_clientEpoch!=radio::clientEpoch()) {g_clientEpoch=radio::clientEpoch();g_clientSettings=false;}
  if(c.code==proto::CMD_BLACKLIST_V2 || c.code==proto::CMD_SET_STRIDE || c.code==proto::CMD_TEMP_OFFSET || c.code==proto::CMD_SET_START) g_clientSettings=true;
  // SESSION приходит каждые 20 с — в журнал не пишем, иначе он им забьётся
  if (c.code != proto::CMD_SESSION && c.code != proto::CMD_SYNC_LOG && c.code != proto::CMD_GET_INFO) {
    LOGD(M_CMD, "команда 0x%02X", c.code);
  }
  switch (c.code) {
    case proto::CMD_SET_TIME: {
      // Use the same lower bound as RTC/GPS, and the last supported
      // DS3231 year (2099). Also enforce the platform time_t range (the
      // current S3 toolchain still uses signed 32-bit Unix seconds).
      const int64_t change=int64_t(c.time)-clockx::now();
      if (c.time<1700000000u || c.time>=4102444800u || c.tzMin < -840 || c.tzMin > 840 ||
          int64_t(static_cast<time_t>(c.time))!=int64_t(c.time) ||
          change<INT32_MIN || change>INT32_MAX) {
        res=proto::ACK_BAD_ARGS;
        break;
      }
      const long delta=static_cast<long>(change);
      bool wasTrusted = clockx::trusted();
      if (!wasTrusted) LOGI(M_RTC, "время с телефона: часы не были проверены, сдвиг %+ld с", delta);
      else if (delta > 300 || delta < -300) LOGW(M_RTC, "время с телефона: часы ушли на %+ld с", delta);
      else LOGD(M_RTC, "время с телефона: сдвиг %+ld с", delta);
      clockx::setFromPhone(c.time);
      if (delta) onClockJump((int32_t)delta);
      // Correct UTC even when the display timezone cannot be saved.
      if (!saveTimeZone(c.tzMin)) res=proto::ACK_BUSY;
      break;
    }
    case proto::CMD_PHONE_POS_V2:
    case proto::CMD_PHONE_POS:
      P.spoof.setPhone(c.lat7 / 1e7, c.lon7 / 1e7, c.accuracyM, clockx::uptimeS());
      P.spoof.setPhoneEvidence(c.code==proto::CMD_PHONE_POS_V2?c.time:30000,c.code==proto::CMD_PHONE_POS_V2?c.flag:0);
      LOGI(M_SPOOF,"PHONE ageMs=%lu source=%u accuracy=%u",(unsigned long)(c.code==proto::CMD_PHONE_POS_V2?c.time:UINT32_MAX),c.code==proto::CMD_PHONE_POS_V2?c.flag:0,c.accuracyM);
#ifdef FAKE_SENSORS
      if (gps::fakeAnchor(c.lat7 / 1e7, c.lon7 / 1e7)) {
        P.spoof.forgetLastGood();
        P.haveGood = false;
        LOGI(M_GPS, "эмуляция: трек идёт от позиции телефона, подмена — каждые 10 мин на 2 мин");
      }
#endif
      break;
    case proto::CMD_GET_HIKE_END: {
      ensureStorage();
      hike::State ended;
      if (c.time==H.id && H.phase==hike::ENDED) ended=H;
      else if (!storage::readCompletion(c.time,&ended,sizeof(ended)) || !hike::valid(ended) ||
               ended.phase!=hike::ENDED || ended.id!=c.time) { res=proto::ACK_BUSY; break; }
      sendPacketEvent(b,proto::encodeHikeState(ended.phase,254,ended.revision,ended.id,
          ended.endedAt,ended.operation,b,sizeof(b)));
      break;
    }
    case proto::CMD_HIKE_TARGET:
    case proto::CMD_ACTIVE_TARGET: {
      bool changed=false;
      res = hike::applyTarget(g_prefs, H, c, g_pendingTarget, g_activeTarget, &changed);
      if (changed) ui::targetChanged();
      break;
    }
    case proto::CMD_HIKE_ACTION: {
      res=changeHike(c.flag,c.time,c.revision,c.operation);
      sendInfo(); sendLifecycle(res,c.operation); return;
    }
    case proto::CMD_NEW_HIKE:
      res=proto::ACK_UNSUPPORTED; // Legacy combined end/start cannot bypass explicit lifecycle.
      break;
    case proto::CMD_DELETE_HIKE:
      if (!c.time) { res = proto::ACK_BAD_ARGS; break; }
      if (!hike::valid(H) || g_sync.active || g_archive.active() || c.time == P.hikeStart || c.time == H.id) { res = proto::ACK_BUSY; break; }
      ensureStorage();
      if (!storage::deleteHike(c.time)) res = proto::ACK_BUSY;
      break;
    case proto::CMD_RECORD: {
      const bool before=P.recording;
      res=setMeasurementRecording(c.flag);
      if (before!=P.recording) ui::recordingChanged();
      break;
    }
    case proto::CMD_MARK:
      if (addMark(c.markType, c.text, c.textLen).stored()) ui::play(ui::Sound::Mark);
      else res = proto::ACK_BUSY;
      break;
    case proto::CMD_CLAP:
      if (addMark(5, "", 0).stored()) ui::play(ui::Sound::Clap);
      else res = proto::ACK_BUSY;
      break;
    case proto::CMD_FIND:
      if (!ui::play(ui::Sound::Find)) res=proto::ACK_BUSY;
      break;
    case proto::CMD_ACHIEVEMENT: {
      // millis() restarts even after the 30 ms radio parking sleep.
      constexpr uint64_t cooldownUs = 60000000;
      const uint64_t nowUs = esp_rtc_get_time_us();
      const bool cooling = g_achievementUntilUs > nowUs && g_achievementUntilUs - nowUs <= cooldownUs;
      if (!P.recording || P.power.state() == logic::CRITICAL || !ui::soundReady() || ui::busy() ||
          cooling) { res = proto::ACK_BUSY; break; }
      if (!ui::play(ui::Sound::Award)) { res=proto::ACK_BUSY; break; }
      g_achievementUntilUs = nowUs + cooldownUs;
      break;
    }
    case proto::CMD_SET_INTERVALS:
      if (!settingstore::commit(g_prefs,{
          {"lm",settingstore::Edit::U16,S.logMovingS,c.a},
          {"lc",settingstore::Edit::U16,S.logCampS,c.b}})) res=proto::ACK_BUSY;
      else if (S.logMovingS!=c.a || S.logCampS!=c.b) {
        S.logMovingS=c.a;
        S.logCampS=c.b;
        applySettings();
        limitRecordingDeadlines();
      }
      break;
    case proto::CMD_CALIB_ALT:
      if (saveCalibration(c.altDm)) updatePressureTrend();
      else res=proto::ACK_BUSY;
      break;
    case proto::CMD_CALIB_COMPASS:
      res=proto::ACK_UNSUPPORTED; // экономная сборка, наработки — в archive/inertial-pdr-0.1.15
      break;
    case proto::CMD_TEMP_OFFSET:
      if (!settingstore::writeSigned(g_prefs,"tempOff",c.altDm)) res=proto::ACK_BUSY;
      else if (S.tempOffset100!=c.altDm) {
        S.tempOffset100=c.altDm;
        sensors::setTemperatureOffset(c.altDm);
        if (!measurementsPaused()) readEnvAndPower();
      }
      break;
    case proto::CMD_SET_START:
      res=commitStart(c);
      break;
    case proto::CMD_SET_STRIDE:
      // Do not round-trip compass mounting through a cached phone report.
      if (!settingstore::commit(g_prefs,{
          settingstore::Edit::real("stride",S.strideM,c.a/100.0f)})) res=proto::ACK_BUSY;
      else S.strideM=c.a/100.0f;
      break;
    case proto::CMD_PDR_SETTINGS:
      if (!settingstore::commit(g_prefs,{
          settingstore::Edit::real("stride",S.strideM,c.a/100.0f),
          settingstore::Edit::real("heading",S.headingOffset,c.altDm/10.0f),
          {"cmpflip",settingstore::Edit::U8,S.compassInverted,c.flag}})) res=proto::ACK_BUSY;
      else {
        S.strideM=c.a/100.0f;
        S.headingOffset=c.altDm/10.0f;
        S.compassInverted=c.flag;
      }
      break;
    case proto::CMD_BLACKLIST_V2:
    case proto::CMD_BLACKLIST: {
      double la[proto::MAX_BLACKLIST], lo[proto::MAX_BLACKLIST];
      uint16_t r[proto::MAX_BLACKLIST];
      for (uint8_t i = 0; i < c.blCount; i++) {
        if (c.code==proto::CMD_BLACKLIST) blacklistdefaults::migrate(c.bl[i]);
        la[i] = c.bl[i].lat7 / 1e7;
        lo[i] = c.bl[i].lon7 / 1e7;
        r[i] = c.bl[i].radiusM;
      }
      bool prior=false;
      if (!readZoneVersion(prior)) { res=proto::ACK_BUSY; break; }
      ensureStorage();
      const auto staged=storage::stageBlacklist(c.bl,c.blCount,prior);
      if (staged==storage::ZoneStage::Failed ||
          !settingstore::write8(g_prefs,"blV2",c.code==proto::CMD_BLACKLIST_V2) ||
          (staged==storage::ZoneStage::Ready && !storage::publishBlacklist(c.bl,c.blCount))) {
        LOGW(M_SPOOF,"Не удалось сохранить диагностические зоны");
        res=proto::ACK_BUSY;
        break;
      }
      P.spoof.setBlacklist(la, lo, r, c.blCount);
      if (!P.spoof.modern() && P.haveGood && P.spoof.blacklisted(P.goodLat,P.goodLon)) {
        P.haveGood=false; P.goodTime=0; P.spoof.forgetLastGood();
        if (!P.startAnchor) { N.haveLat=false; N.src=0; }
      }
      if(!P.spoof.modern() && N.src==1 && N.haveLat && P.spoof.blacklisted(N.lat,N.lon)) {
        N.src=0; N.fix=false; N.spoof=true; N.recovering=false; N.spoofMask|=spoof::R_BLACKLIST; N.haveLat=false;
      }
      LOGI(M_SPOOF,"диагностических зон %u; первый радиус %u м",c.blCount,c.blCount?c.bl[0].radiusM:0);
      break;
    }
    case proto::CMD_GET_INFO:
      break;  // ответ после ACK
    case proto::CMD_SESSION:
      // OTA requires fresh STATUS and a responsive link even if a queued SESSION
      // was created before the update began.
      radio::setLive(ota::exclusive() || (c.flag & proto::SESSION_LIVE),
                     c.flag & proto::SESSION_ALTITUDE, c.flag & proto::SESSION_STATUS_ONLY,
                     c.flag & proto::SESSION_POWER);
      break;
    case proto::CMD_BYE:
      break;  // рвём после ACK
    case proto::CMD_SET_GPS_MODE:
      // Store the interval before allowing a new pulse mode to start.
      if (!settingstore::commit(g_prefs,{
          {"gp",settingstore::Edit::U16,S.gpsPulseS,c.a},
          {"gm",settingstore::Edit::U8,S.gpsMode,c.flag}})) res=proto::ACK_BUSY;
      else if (S.gpsMode!=c.flag || S.gpsPulseS!=c.a) {
        g_consoleGps.clear();
        if (S.gpsMode!=c.flag) P.pulse=logic::GpsPulse{};
        S.gpsMode=c.flag;
        S.gpsPulseS=c.a;
        applySettings();
      }
      break;
    case proto::CMD_SET_RADIO:
      if (!settingstore::write16(g_prefs,"bs",c.a)) res=proto::ACK_BUSY;
      else if (S.beaconS!=c.a) {
        S.beaconS=c.a;
        limitRecordingDeadlines();
      }
      break;
    case proto::CMD_SYNC_TRACK:
    case proto::CMD_SYNC_MARKS:
    case proto::CMD_SYNC_LOG:
      startSync(c.code, c.time, c.logLimit);
      break;
    case proto::CMD_SET_DEBUG:
      if (!saveDebugSetting(c.flag)) res=proto::ACK_BUSY;
      break;
    case proto::CMD_ACK_ALERT:
      P.alerts.ack(c.flag);
      break;
  }
  if (code == proto::CMD_NEW_HIKE || code == proto::CMD_DELETE_HIKE)
    sendPacketEvent(b, proto::encodeHikeResult(code, res, c.time, b, sizeof(b)));
  else sendPacketEvent(b, proto::encodeAck(code, res, b, sizeof(b)));
  if (c.code == proto::CMD_GET_INFO) sendInfo(c.flag==proto::REQUEST_DEVICE_OPTIONS);
  else if (c.code == proto::CMD_NEW_HIKE || c.code == proto::CMD_CALIB_COMPASS ||
           c.code==proto::CMD_TEMP_OFFSET || c.code==proto::CMD_PDR_SETTINGS || c.code==proto::CMD_SET_START ||
           c.code==proto::CMD_SET_STRIDE) sendInfo();
  if (c.code == proto::CMD_BYE) radio::disconnect();
}

// ---------------------------------------------------------------------------
// Кнопки
// ---------------------------------------------------------------------------

void openButtonReconnectWindow() {
  if (ota::exclusive() || radio::connected() || radio::windowOpen() ||
      (powergate::sliderProfile() && !powergate::switchOn())) return;
  radio::openWindow(makeBeacon(), false);
}

motionprobe::Result probeAllowed() {
  using motionprobe::Result;
  if ((H.phase!=hike::IDLE && H.phase!=hike::ENDED) || P.recording) return Result::Hike;
  if (radio::connected() || radio::pairingOpen()) return Result::Phone;
  const auto c=otaConditions();
  if (!c.idle || !c.on || ota::exclusive() || keyTest || compassusb::active() ||
      !POWER_SLIDER || POWER_SLIDER_BENCH || !powergate::available() || !powergate::sliderWakeMask() ||
      P.campN || sdFault()) return Result::Busy;
  if (HWCDC::isPlugged() || !c.powerKnown || c.percent<=20 || c.voltage<3.5f) return Result::Power;
  if (!sensors::presence().mpu || !sensors::accel72().ready()) return Result::Sensor;
  return Result::None;
}

void handleButton(ui::Button e) {
  if(powergate::sliderProfile() && (!powergate::switchOn() || g_sliderOff.busy()))return;
  e=ui::menuButton(e);
  if (e != ui::Button::NONE) LOGD(M_UI, "кнопка %u", (unsigned)e);
  switch (e) {
    case ui::Button::MOTION_TEST: {
      auto why=probeAllowed();
      if (sensors::trial().dirty) break;
      if (why==motionprobe::Result::None && !radio::pauseAdvertising()) why=motionprobe::Result::Phone;
      if (why!=motionprobe::Result::None) sensors::trialStop(why);
      else {
        ui::stopSound();
        sensors::trialStart();
      }
      ui::showMotionTest();
      break;
    }
    case ui::Button::POWER_FINISH:
    case ui::Button::POWER_OPEN: {
      if(!powergate::available() || powergate::sliderProfile())break;
      if(e==ui::Button::POWER_FINISH && (H.phase==hike::ACTIVE||H.phase==hike::RECOVERY)){
        if(changeHike(hike::FINISH,H.id,H.revision,esp_random()|1u)!=proto::ACK_OK){ui::hikeResult(false);break;}
        sendInfo();  // Best effort now. The durable end remains discoverable after power-up.
      }else{
        bool syncing=g_sync.active;
        for(const auto& job:g_syncWait)syncing|=job.active;
        if(syncing){ui::hikeResult(false);break;}
        if(H.phase==hike::ACTIVE && N.now>P.lastPointTime)logPoint();
        flushCamp();
        if(g_sdError||P.campN){ui::hikeResult(false);break;}
      }
      g_archive.cancel();
      P.recording=false;flushLog();
      ui::splash("Отпустите кнопки");
      uint32_t releasedAt=millis();
      while(millis()-releasedAt<100){
        if(digitalRead(PIN_BTN_A)==LOW||digitalRead(PIN_BTN_B)==LOW)releasedAt=millis();
        delay(5);
      }
      ui::splash("Отключение питания");radio::shutdown();gps::power(false);Serial.flush();
      ui::stopSound();
      powergate::cut();break;
    }
    case ui::Button::HIKE_START:
    case ui::Button::HIKE_FINISH:
    case ui::Button::HIKE_RESUME: {
      uint8_t action=e==ui::Button::HIKE_START?hike::START:(e==ui::Button::HIKE_FINISH?hike::FINISH:hike::RESUME);
      const auto result=changeHike(action,H.id,H.revision,esp_random()|1u);
      ui::hikeResult(result==proto::ACK_OK); sendInfo();
      break;
    }
    case ui::Button::HIKE_MARK: {
      const auto result = addMark(0, "", 0);
      ui::play(result.stored() ? ui::Sound::Mark : ui::Sound::Fail);
      ui::markResult(result);
      break;
    }
    case ui::Button::HIKE_PAUSE:
      ui::hikeResult(setMeasurementRecording(!P.recording)==proto::ACK_OK);
      break;
    case ui::Button::PAIR:
      if (!radio::connected()) {
        radio::openWindow(makeBeacon(), true);
        if (radio::pairingOpen()) ui::play(ui::Sound::Pair);
      }
      ui::draw();
      break;
    default:
      break;
  }
}

// ---------------------------------------------------------------------------
// Наблюдение для журнала: переходы состояний и снимок раз в минуту (отладка) или 10 мин
// ---------------------------------------------------------------------------

// Прошлое состояние переживает сон — после пробуждения не пишем одно и то же заново
struct Watch {
  bool init;
  uint8_t radio;
  bool secured, gpsOn, fix, nmeaDead, spoof, envBad, pwrBad, sdBad, trusted, low, crit;
  bool noBme, noIna, noMpu, noOled, noCompass;
  uint32_t gpsOnUp, fixUp, spoofUp, lastBeatUp;
  bool recovering;
};
RTC_DATA_ATTR Watch g_w;

const char* spoofText(uint8_t m, char* out, size_t cap) {
  static const char* names[] = {"чёрный список", "телефон", "скачок", "SNR", "барометр", "шаги", "время", "проверка восстановления"};
  size_t n = 0;
  out[0] = 0;
  for (int i = 0; i < 8; i++) {
    if (m & (1 << i)) {
      if (n >= cap) break;
      int wrote = snprintf(out + n, cap - n, "%s%s", n ? ", " : "", names[i]);
      if (wrote < 0 || (size_t)wrote >= cap - n) break;
      n += (size_t)wrote;
    }
  }
  return out;
}

void edge(bool now, bool& was, uint8_t level, uint8_t module, const char* on, const char* off) {
  if (now == was) return;
  was = now;
  dlog::log(now ? level : logbuf::INFO, module, "%s", now ? on : off);
}

// Do not label the INA fallback value as a real battery measurement.
const char* chargeForLog(char (&text)[5]) {
  if (measurementsPaused() || !N.pwr.batteryKnown() || N.pwr.pct > 100) return "--";
  snprintf(text, sizeof(text), "%u%%", unsigned(N.pwr.pct));
  return text;
}

void heartbeat() {
  char charge[5];
  const dlog::Counters& c = dlog::counters();
  const nmea::Parser& g = gps::parser();
  LOGI(M_SYS, "ST mode=%u rec=%d gps=%d/%d sats=%u/%u hdop=%.1f bt=%u spoof=%02X steps=%lu dist=%lum", P.power.state(),
       P.recording, N.gpsOn, N.fix, N.satsUsed, N.satsView, N.fix ? N.hdop : 0.0f, (unsigned)radio::state(),
       N.spoofMask, (unsigned long)P.stepDet.count(), (unsigned long)P.distM);
  LOGI(M_SENS, "ENV T=%.2f/%.2f P=%.1f H=%.0f U=%.3f I=%.1f %s mAh=%.0f avg=%.1f", N.env.tempRaw, N.env.tempCorr,
       N.env.pressHpa, N.env.hum, N.pwr.voltage, N.pwr.currentMa, chargeForLog(charge), P.usedMah, P.dischargeAverage.averageMa());
  // The card may only be mounted later to flush this heartbeat. Distinguish
  // a skipped sample from mount and capacity errors without waking storage.
  char sdSpace[16]="idle";
  if (g_storageReady) {
    uint32_t mb=0;
    if (!storage::sdOk()) strcpy(sdSpace,"mount");
    else if (!storage::readFreeMb(mb)) strcpy(sdSpace,"io");
    else snprintf(sdSpace,sizeof(sdSpace),"%luM",(unsigned long)mb);
  }
  LOGI(M_SYS, "SYS heap=%luK min=%luK psram=%luK sd=%s up=%lus boots=%lu", (unsigned long)(ESP.getFreeHeap() / 1024),
       (unsigned long)(ESP.getMinFreeHeap() / 1024), (unsigned long)(ESP.getFreePsram() / 1024),
       sdSpace, (unsigned long)dlog::uptimeS(), (unsigned long)P.bootCount);
  LOGI(M_SYS, "ERR env=%lu pwr=%lu acc=%lu sd=%lu nmea=%lu/%lu drop=%lu loop=%lums", (unsigned long)c.envFail,
       (unsigned long)c.powerFail, (unsigned long)c.accelFail, (unsigned long)c.sdFail,
       (unsigned long)g.checksumErrors(), (unsigned long)g.sentences(), (unsigned long)c.dropped,
       (unsigned long)c.maxLoopMs);
  LOGI(M_PWR, "CAMP light=%lus naps=%lu park=%lu fail=%lu gap=%lums", (unsigned long)g_campStats.lightS,
       (unsigned long)g_campStats.naps, (unsigned long)g_campStats.parks, (unsigned long)g_campStats.failures, (unsigned long)g_maxParkGapMs);
  // Keep the existing eight rows. Appending counters costs no new RTC slots,
  // SD wakeups or sensor reads. Old log readers can ignore the suffixes.
  LOGI(M_PWR, "CAMP polls 100ms=%lu 250ms=%lu 500ms=%lu split=%lu skip=%lu", (unsigned long)g_campStats.shortPolls,
       (unsigned long)g_campStats.restPolls, (unsigned long)g_campStats.longPolls, (unsigned long)g_campStats.splitPolls,
       (unsigned long)g_campStats.envSkipped);
  LOGI(M_PWR, "DEEP ok=%lu miss=%lu last=%lums mA=%.1f walkLS=%lus late=%u/%u", (unsigned long)P.deepSamples,
       (unsigned long)P.deepMissed, (unsigned long)P.deepLastMs, P.deepLastMa,
       (unsigned long)g_campStats.walkS, unsigned(g_campStats.walkLate!=0), unsigned(g_campStats.recheckLate!=0));
  LOGI(M_SYS, "WAKE timer=%lu btn=%lu motion=%lu ble=%lu reject=%lu recheck=%lu", (unsigned long)c.wakeTimer,
       (unsigned long)c.wakeButton, (unsigned long)c.wakeMotion, (unsigned long)c.bleConnects,
       (unsigned long)c.bleRejects, (unsigned long)g_campStats.recheckNaps);
}

void watchState() {
  const sensors::Presence& pr = sensors::presence();
  uint32_t up = dlog::uptimeS();
  bool nmeaDead = N.gpsOn && gps::onSeconds() > 5 && !gps::alive();
  if (!g_w.init) {
    // Первое наблюдение после включения: запомнить, не сравнивая
    // Поля датчиков и SD хранят «плохо» (true — не работает), как и сравниваются ниже
    g_w = Watch{true, (uint8_t)radio::state(), radio::secured(), N.gpsOn, N.fix, nmeaDead, N.spoof, !N.env.ok, !N.pwr.ok,
                !storage::sdOk(), clockx::trusted(), P.power.low(), P.power.critical(), !pr.bme, !pr.ina, !pr.mpu,
                !pr.display, !pr.compass, up, 0, 0, up, N.recovering};
    return;
  }
  // Bluetooth
  uint8_t rs = (uint8_t)radio::state();
  if (rs != g_w.radio) {
    static const char* names[] = {"выкл", "маячок", "окно", "подключён"};
    if (rs >= (uint8_t)radio::State::WINDOW || g_w.radio >= (uint8_t)radio::State::WINDOW) {
      LOGI(M_BLE, "радио: %s -> %s", names[g_w.radio & 3], names[rs & 3]);
    }
    g_w.radio = rs;
  }
  edge(radio::secured(), g_w.secured, logbuf::INFO, logbuf::M_BLE, "связь зашифрована (сопряжённый телефон)",
       "шифрованная связь закончилась");
  // GPS
  if (N.gpsOn != g_w.gpsOn) {
    g_w.gpsOn = N.gpsOn;
    if (N.gpsOn) {
      g_w.gpsOnUp = up;
      LOGI(M_GPS, "GPS вкл");
    } else {
      LOGI(M_GPS, "GPS выкл, работал %lu с", (unsigned long)(up - g_w.gpsOnUp));
    }
  }
  if (N.fix != g_w.fix) {
    g_w.fix = N.fix;
    if (N.fix) {
      g_w.fixUp = up;
      uint8_t sys = gps::parser().systemsSeen();
      LOGI(M_GPS, "фикс за %lu с: %uD, %u из %u спутн, HDOP %.1f, системы%s%s%s", (unsigned long)(up - g_w.gpsOnUp),
           N.fixType, N.satsUsed, N.satsView, N.hdop, (sys & 1) ? " GPS" : "", (sys & 2) ? " BDS" : "",
           (sys & 4) ? " ГЛОНАСС" : "");
    } else if (N.gpsOn) {
      LOGW(M_GPS, "фикс потерян через %lu с, видно спутн %u", (unsigned long)(up - g_w.fixUp), N.satsView);
    }
  }
  edge(nmeaDead, g_w.nmeaDead, logbuf::ERR, logbuf::M_GPS, "нет NMEA от GPS: проверить TX/RX, AO3401, питание",
       "NMEA от GPS снова идёт");
  // Подмена
  if (N.spoof != g_w.spoof) {
    g_w.spoof = N.spoof;
    if (N.spoof) {
      char why[80];
      g_w.spoofUp = up;
      LOGW(M_SPOOF, "подмена 0x%02X, причина %s", N.spoofMask,
           spoofText(N.spoofMask, why, sizeof(why)));
    } else {
      LOGI(M_SPOOF, "подмена кончилась через %lu с", (unsigned long)(up - g_w.spoofUp));
    }
  }
  // Датчики и SD
  if (N.recovering != g_w.recovering) {
    g_w.recovering = N.recovering;
    if (N.recovering) LOGI(M_GPS, "GPS: координаты не подтверждены; ожидаем согласования с опорой");
    else if (N.src == 1) LOGI(M_GPS, "GPS: восстановление подтверждено");
    else LOGI(M_GPS, "GPS: проверка восстановления прервана");
  }
  edge(!N.env.ok, g_w.envBad, logbuf::ERR, logbuf::M_SENS, "BME280 не читается", "BME280 снова читается");
  edge(!N.pwr.ok, g_w.pwrBad, logbuf::ERR, logbuf::M_SENS, "INA219 не читается", "INA219 снова читается");
  edge(!pr.bme, g_w.noBme, logbuf::WARN, logbuf::M_SENS, "BME280 пропал с шины I2C", "BME280 нашёлся на шине");
  edge(!pr.ina, g_w.noIna, logbuf::WARN, logbuf::M_SENS, "INA219 пропал с шины I2C", "INA219 нашёлся на шине");
  edge(!pr.mpu, g_w.noMpu, logbuf::WARN, logbuf::M_SENS, "MPU6050 пропал с шины I2C", "MPU6050 нашёлся на шине");
  edge(!pr.display, g_w.noOled, logbuf::WARN, logbuf::M_SENS, "ошибка передачи на LCD", "передача на LCD восстановлена");
  edge(!pr.compass, g_w.noCompass, logbuf::WARN, logbuf::M_SENS, "компас пропал с шины I2C", "компас нашёлся на шине");
  if (g_storageReady) edge(!storage::sdOk(), g_w.sdBad, logbuf::ERR, logbuf::M_SD, "SD недоступна", "SD снова доступна");
  // Время и батарея
  edge(clockx::trusted(), g_w.trusted, logbuf::INFO, logbuf::M_RTC, "время проверено", "время больше не проверено");
  if (P.power.low() != g_w.low) {
    g_w.low = P.power.low();
    if (!N.pwr.batteryKnown()) LOGI(M_PWR, "заряд неизвестен");
    else if (g_w.low) LOGW(M_PWR, "низкий заряд: %u%%, %.2f В", N.pwr.pct, N.pwr.voltage);
    else LOGI(M_PWR, "заряд в норме: %u%%", N.pwr.pct);
  }
  if (P.power.critical() != g_w.crit) {
    g_w.crit = P.power.critical();
    if (g_w.crit && N.pwr.batteryKnown()) LOGE(M_PWR, "критический заряд: %u%%, %.2f В", N.pwr.pct, N.pwr.voltage);
  }
  // Снимок: в отладке раз в минуту (на стоянке — раз в 5 мин, чтобы не будить SD), иначе раз в 10 мин
  bool camp = P.power.state() != logic::MOVING;
  uint32_t every = dlog::debug() ? (camp ? 300 : 60) : 600;
  if (up - g_w.lastBeatUp >= every) {
    g_w.lastBeatUp = up;
    heartbeat();
  }
}

// ---------------------------------------------------------------------------
// Раз в секунду
// ---------------------------------------------------------------------------

void sendCurrentStatus() {
  uint8_t b[proto::STATUS_POWER_SIZE];
  const size_t len = proto::encodeStatus(makeStatus(), b, sizeof(b),
      radio::altitudePackets() && P.altitudeEnabled, radio::powerPackets());
  if (len) radio::sendStatus(b, len);
}

void publishReadings() {
  uint16_t beaconEvery = P.power.beaconIntervalS(S.beaconS);
  if (beaconEvery && radio::state() == radio::State::OFF && (int32_t)(N.now - P.nextBeaconAt) >= 0) {
    guardedboot::mark(startguard::Phase::Beacon);
    radio::beacon(makeBeacon());
    guardedboot::mark(startguard::Phase::Clear);
    P.nextBeaconAt = N.now + beaconEvery;
  } else if (radio::state() == radio::State::WINDOW && g_tick % 5 == 0) {
    radio::updateBeacon(makeBeacon());
  }
  if (radio::wantsStatus()) {
    sendCurrentStatus();
    if (radio::live() && N.gpsOn && g_tick % 5 == 0) sendSats();
  }
}

void applyGpsPower(bool wantGps) {
  gps::power(wantGps);
  N.gpsOn = gps::isOn();
  if (!N.gpsOn || !gps::fixFresh() || !gps::parser().fix().valid) {
    N.fix = false;
    N.spoof = false;  // тревога сама держится ещё минуту (spoofAlertUntil)
    N.recovering = false;
    N.spoofMask = 0;
  }
  N.satsView = gps::parser().satellitesInView(millis());
  if (!N.fix) {
    N.satsUsed = 0;
    N.speedKmh=0; N.altValid=false;
    N.src = 0;
  }
  if (N.src!=1 && P.startAnchor) {
    N.lat=P.startLat; N.lon=P.startLon; N.haveLat=true; N.src=4;
  }
}

looptiming::Window g_loopTiming;
inline void timedThrough(const char* stage) {
  if (g_loopTiming.detailed()) g_loopTiming.finish(millis(),stage);
}

// Treat an empty scan as a bus fault only after an independent RTC probe.
// A missing display, a single NACK or a bad measurement is not a bus fault.
void checkSensorBus() {
#ifndef FAKE_SENSORS
  const auto& p=sensors::presence();
  if (!p.ina && !p.mpu && !p.bme && !p.compass && !clockx::rtcPresent())
    i2cguard::noReply();
#endif
}

void serviceSensorBus() {
  if (!i2cguard::blocked()) return;
  static uint32_t firstMs=0, attempts=0, lastReport=0;
  static bool reported=false;
  const uint32_t now=millis();
  if (!reported) {
    const auto f=i2cguard::reason();
    firstMs=lastReport=now;
    attempts=0;
    reported=true;
    LOGW(M_SENS,"I2C fault=%u addr=%02X SDA=%u SCL=%u dt=%lu ms",
         unsigned(f.cause),unsigned(f.address),!(f.low&1),!(f.low&2),(unsigned long)f.elapsed);
    sensors::busUnavailable();
    clockx::busUnavailable();
    g_lastEnvMs=0;
  }
  if (!i2cguard::due()) return;
  ++attempts;
  const bool paused=measurementsPaused();
  if (i2cguard::recover()) {
    clockx::reprobe();
    if (!paused && !i2cguard::blocked()) {
      sensors::begin(false);
      checkSensorBus();
      g_lastSelftestMs=millis();
      g_lastEnvMs=0;
    }
  }
  if (i2cguard::blocked()) {
    sensors::busUnavailable();
    clockx::busUnavailable();
    if (now-lastReport>=60000u) {
      lastReport=now;
      const auto f=i2cguard::reason();
      LOGW(M_SENS,"I2C fault=%u SDA=%u SCL=%u retry=%lu ms",
           unsigned(f.cause),!(f.low&1),!(f.low&2),(unsigned long)i2cguard::retryMs());
    }
    return;
  }
  reported=false;
  const auto& p=sensors::presence();
  LOGI(M_SENS,"I2C %lu ms n=%lu RTC=%u INA=%u MPU=%u BME=%u pause=%u",
       (unsigned long)(millis()-firstMs),(unsigned long)attempts,clockx::rtcPresent(),
       !paused && p.ina,!paused && p.mpu,!paused && p.bmeIdOk,paused);
}

void secondTick(uint32_t elapsedMs) {
  g_tick++;
  uint32_t ms = millis();
  N.now = clockx::now();
  if (measurementsPaused()) {
    N.kilometerBell.interrupt();
    if (sdFault()) updateAlerts(P.alerts.active() | proto::AL_SD_ERROR);
    // A verified remount can clear SD while battery samples are still paused.
    else P.alerts.clear(proto::AL_SD_ERROR);
    publishReadings();
    ui::draw(true);
    return;
  }

  // Keep the shunt, step detector and all logging deadlines independent of
  // BME280 conversions. Only coalesce background samples during proven rest.
  const bool moving = P.power.state() == logic::MOVING;
  const bool radioOn = radio::state() != radio::State::OFF;
  const bool backgroundCamp = P.power.state()==logic::CAMP && H.phase==hike::ACTIVE &&
      P.recording && !g_firstPowerTick && N.env.ok && !ui::screenActive() &&
      !radioOn && !gps::isOn() && !g_sampleWithGps &&
      int32_t(N.now-P.nextLogAt)<0 && (!S.beaconS || int32_t(N.now-P.nextBeaconAt)<0) &&
      g_campMotion.quiet(ms,g_cadence.period) && !P.stepDet.recentPeak(ms) &&
      (!P.altitudeEnabled || (altitudeMpuQuiet(ms) && !P.altitudeFilter.needsPressureCheck()));
  const bool readEnvironment = (!moving && !backgroundCamp) || g_sampleWithRadio != radioOn ||
      ms - g_lastEnvMs >= 5000 || g_lastEnvMs == 0;
  if (backgroundCamp && !readEnvironment) ++g_campStats.envSkipped;
  // A short GPS pulse can start and finish entirely between regular
  // samples. Refresh only the INA219 on the next tick after a load change.
  const bool gpsChanged = g_sampleWithGps != gps::isOn();
  if (!moving || readEnvironment || gpsChanged) {
    if (readEnvironment) g_lastEnvMs = ms;
    const bool reuse = g_firstPowerTick && !gpsChanged && sensors::reusableWakeSample(ms, g_timerSampleMs,
        g_sampleWithRadio || radio::state() != radio::State::OFF || ui::screenActive() || gps::isOn(), N.pwr, N.env);
    if (!reuse) readEnvAndPower(readEnvironment);
  }
  // setup() schedules an immediate first tick even after a short wake.
  if (g_firstPowerTick && ms < elapsedMs) elapsedMs = ms;
  g_firstPowerTick = false;
  g_charge.add(P.usedMah,P.dischargeAverage.observe(N.pwr.batteryKnown() ? N.pwr.currentMa : NAN,
      elapsedMs, P.power.moving(), g_sampleWithRadio, N.pwr.voltage, N.pwr.pct));
  saveLoadProfile();

  // Состояние питания и GPS
  logic::Power before = P.power.state();
  P.power.update(N.now, N.pwr.controlPercent(), P.stepDet.count());
  if (before != P.power.state()) {
    limitRecordingDeadlines();
    static const char* names[] = {"стоянка", "в пути", "экономия", "критично"};
    if (N.pwr.batteryKnown())
      LOGI(M_PWR, "режим %s -> %s (%u%%, %.2f В)", names[before & 3], names[P.power.state() & 3], N.pwr.pct, N.pwr.voltage);
    else LOGI(M_PWR, "режим %s -> %s (заряд неизвестен)", names[before & 3], names[P.power.state() & 3]);
    if (before == logic::CAMP) flushCamp();
  }
  bool newFixThisSecond = gps::takeNewFix();
  if (newFixThisSecond) onFix();
  const int32_t logDelay = (int32_t)(N.now - P.nextLogAt);
  const bool logDue = H.phase == hike::ACTIVE && P.recording && P.hikeStart && logDelay >= 0;
  const bool scheduledGpsLog = logDue && P.power.gpsForScheduledLog();
  const bool logFixWindow = scheduledGpsLog && logDelay < logic::LOG_FIX_WINDOW_S;
  const bool fixAtDeadline = scheduledGpsLog && logDelay == logic::LOG_FIX_WINDOW_S &&
      N.fix && N.src == 1 && !N.spoof && gps::fixFresh();
  const auto mode = static_cast<logic::GpsMode>(S.gpsMode);
  const bool lostAccel = H.phase==hike::ACTIVE && P.recording &&
      (!sensors::presence().mpu || i2cguard::blocked());
  const bool pulsed = P.recording && P.power.gpsPulsed(mode,lostAccel);
  // N.fix is also true during the five-sample warm-up and during recovery.
  // If a manual anchor already occupies this second, retry on the next fix.
  const bool accepted = pulsed && newFixThisSecond && N.src == 1 && N.fix &&
      !N.spoof && !N.recovering && gps::fixFresh() &&
      (!P.lastPointTime || int32_t(N.now - P.lastPointTime) > 0);
  const bool pulseLog = accepted && P.pulse.awaitingFirst() && H.phase == hike::ACTIVE && P.hikeStart;
  const bool pulseOn = pulsed && P.pulse.update(N.now, accepted, newFixThisSecond);
  bool wantGps = logFixWindow || fixAtDeadline || pulseOn || (P.recording && P.power.gpsContinuous(mode));
  // Temporary request only while looking at live navigation. The power
  // policy and the console override still take priority.
  if (ui::navigationVisible() && H.phase==hike::ACTIVE && P.recording &&
      !P.power.low() && !P.power.critical() && !ota::exclusive()) wantGps=true;
  wantGps = g_consoleGps.wanted(wantGps, P.power.critical(), ms);
  if (!pulsed || (pulseOn && !wantGps)) P.pulse.stop();
  // Keep the receiver's last accepted sample through the write on its
  // shutdown tick, even when the first usable point arrived at the timeout.
  const bool finishPulse = pulsed && !wantGps && gps::isOn() && (pulseLog || logDue);
  applyGpsPower(wantGps || finishPulse);
  const bool hasGpsPosition = N.src == 1 && !N.spoof;
  if (H.phase==hike::ACTIVE) {
    const bool lost=N.src==0 && !N.spoof && !N.recovering && !P.measurementGapPending;
    P.distance.update(N.now,P.stepDet.count(),P.recording,hasGpsPosition,N.lat,N.lon,N.hdop,S.strideM,
                      hasGpsPosition || lost ? &N.gpsTail : nullptr);
  }
  if (H.phase==hike::ACTIVE && P.recording)
    N.rest.observe(P.power,N.now,hasGpsPosition && N.speedKmh>=1 && P.distance.meters()>P.distM);
  const double previousMeters = P.distM;
  P.distM=P.distance.meters();
  bool kilometer = false;
  if (S.kilometerBell && S.sound == uint8_t(options::Sound::All) &&
      H.phase == hike::ACTIVE && P.recording && !P.measurementGapPending &&
      P.power.state() == logic::MOVING && !N.spoof && !N.recovering && !ota::exclusive()) {
    kilometer = N.kilometerBell.observe(H.id, ms, P.stepDet.count(), previousMeters, P.distM);
  } else N.kilometerBell.interrupt();
  if (!N.haveLat && P.haveGood) {
    N.lat = P.goodLat;
    N.lon = P.goodLon;
    N.haveLat = true;
  }
  if (readEnvironment) updateAltitude(ms);

  // В экономии ждём координаты только для очередной записи.
  const bool waitingForFix = logFixWindow && N.gpsOn && !hasGpsPosition;
  // Advance the next regular sample to the first accepted pulse fix.
  // Rebase the interval here so coincident deadlines never write twice.
  if ((logDue && !waitingForFix) || pulseLog) {
    timedThrough("TICK");
    logPoint();
    timedThrough("POINT");
    const uint32_t scheduledAt = (scheduledGpsLog || P.power.critical()) && logDelay <= logic::LOG_FIX_WINDOW_S
        ? P.nextLogAt : N.now;
    P.nextLogAt = scheduledAt + P.power.logIntervalS();
  }
  if (finishPulse) applyGpsPower(false);

  uint8_t active = 0;
  // GPS anomalies stay visible on the map and in the log, without an alarm.
  if (P.power.low()) active |= proto::AL_LOW_BATT;
  if (P.power.critical()) active |= proto::AL_CRIT_BATT;
  if (sdFault()) active |= proto::AL_SD_ERROR;
  updateAlerts(active);

  // An unattended low-battery search has no consumer after the write.
  // Leave the usual live fix window intact for the LCD, BLE and manual GPS.
  const bool finishScheduled = scheduledGpsLog && hasGpsPosition &&
      !ui::screenActive() && radio::state() == radio::State::OFF &&
      !g_consoleGps.wanted(false, P.power.critical(), ms);
  if (finishScheduled) applyGpsPower(false);
  if (kilometer && !active && millis() - ms < 1000 && !ui::busy()) ui::play(ui::Sound::Kilometer);
  publishReadings();

  // Самопроверка раз в минуту, часы — раз в 10 мин
  if (!i2cguard::blocked() && ms - g_lastSelftestMs >= (lostAccel ? 3000u : 60000u)) {
    sensors::rescan();
    if (!i2cguard::blocked()) clockx::reprobe();
    checkSensorBus();
    g_lastSelftestMs = millis();
  }
  // Warm RTC wakes may occur more often than the 10-minute clock check.
  const uint32_t up = clockx::uptimeS();
  if (up - g_lastResyncS >= 600) {
    g_lastResyncS = up;
    int32_t delta = clockx::resync();
    int32_t rejected = clockx::rejectedResync();
    if (rejected) LOGW(M_RTC, "DS3231: %+ld с отклонено; сверь с телефоном", (long)rejected);
    if (delta) {
      LOGD(M_RTC, "DS3231: поправка %+ld с", (long)delta);
      onClockJump(delta);
    }
  }

  timedThrough("TICK");
  watchState();
  // Журнал на SD: сразу при ошибке или полбуфера; в пути — ещё и раз в 30 с (SD и так работает)
  if (dlog::urgent() || (P.power.state() == logic::MOVING && g_tick % 30 == 0)) flushLog();

  timedThrough("LOG");
  ui::draw(true);
  timedThrough("LCD");
}

// ---------------------------------------------------------------------------
// Сон
// ---------------------------------------------------------------------------

bool inputsReleased() {
  return powergate::switchOn() && digitalRead(PIN_BTN_A) && digitalRead(PIN_BTN_B);
}

// Deferred log rotation. No work during storage transfers or OFF. Serve
// just after a fresh sample, well before the next one-second deadline.
void serviceLogRotation() {
  struct Progress {
    uint32_t epoch, index, since;
    uint8_t what;
    bool valid;
  };
  static Progress last{};
  if (!dlog::rotationPending() || ota::exclusive() || g_archive.active() ||
      g_sliderOff.busy() || !inputsReleased()) {
    last.valid=false;
    return;
  }
  const uint32_t now=millis();
  auto needsIndex=[](const SyncJob& job) {
    return job.active && job.logOnly() && job.idx<job.end;
  };
  bool pinned=needsIndex(g_sync);
  for (const auto& job : g_syncWait) pinned |= needsIndex(job);
  if (pinned) {
    // A queued log can be waiting behind a hike transfer. Any forward
    // progress of that job gives it another complete session timeout.
    if (!last.valid || last.epoch!=g_sync.epoch || last.what!=g_sync.what || last.index!=g_sync.idx)
      last={g_sync.epoch,g_sync.idx,now,g_sync.what,true};
    if (now-last.since<SESSION_TIMEOUT_MS) return;
  } else last.valid=false;

  if (now-g_lastSecondMs>=900 || (!measurementsPaused() && now-g_lastAccelMs>=10)) return;
  const uint32_t before=dlog::syncEnd();
  dlog::serviceRotation(inputsReleased);
  const uint32_t after=dlog::syncEnd();
  if (!pinned || after>=before) return;

  // A stalled page usually addresses recent rows in all.bin. Keep those
  // exact sequence numbers after old.bin expires. If the unread portion
  // did expire, send the existing incomplete-transfer result instead.
  const uint32_t retired=before-after;
  auto rebase=[&](SyncJob& job) {
    if (!needsIndex(job)) return;
    if (job.idx<retired || job.end>before) {
      job.failed=true;
      job.idx=job.end;
    } else {
      job.idx-=retired;
      job.end-=retired;
    }
  };
  rebase(g_sync);
  for (auto& job : g_syncWait) rebase(job);
  last.index=g_sync.idx;  // Changing an offset did not deliver a packet.
}

campsleep::Action sleepAction(uint32_t ms) {
  using campsleep::Action;
#ifdef FAKE_SENSORS
  (void)ms;
  return Action::Awake;
#else
  if ((i2cguard::blocked() && P.recording && !P.power.low() && !P.power.critical()) ||
      g_awake.active(ms) || compassusb::active() || ota::exclusive() || keyTest ||
      (powergate::sliderProfile() && (g_sliderOff.busy() || !powergate::sliderWakeMask())))
    return Action::Awake;
  const bool resting = measurementsPaused() || P.power.state() == logic::CAMP ||
      P.power.state() == logic::CRITICAL || (P.power.state() == logic::ECONOMY && !P.power.moving());
  // Only an already silent gap. Never stop UART, park an initialized
  // controller, or use a deep restart to create a walking sleep opportunity.
  if (gps::isOn() || radio::state()!=radio::State::OFF || (!resting && radio::started()) || ui::busy() ||
      ui::screenActive() || ui::anyHeld() || !inputsReleased() || g_sync.active || g_archive.active())
    return Action::Awake;
  for (const auto& job : g_syncWait) if (job.active) return Action::Awake;
  const bool recording = H.phase==hike::ACTIVE && P.recording;
  const bool low = P.power.low() || P.power.critical();
  const bool safe = POWER_SLIDER && !POWER_SLIDER_BENCH && !g_lightFailed && !sdFault() &&
      !HWCDC::isPlugged() && !backlight::on() && N.pwr.batteryKnown() && N.pwr.voltage>=3.0f;
  if (!resting) {
    const bool gap=P.power.state()==logic::ECONOMY || S.gpsMode==logic::GPS_PULSE;
    return gap && safe && recording && !g_campStats.walkLate && sensors::presence().mpu &&
        g_campMotion.fresh(ms) ? Action::WalkLight : Action::Awake;
  }
  const bool pollOnly=sensors::accel72().needsPolling(recording,low);
  const bool hasAccel=sensors::presence().mpu;
  const bool peak=P.stepDet.recentPeak(ms);
  if (recording && !low && hasAccel && pollOnly && safe && !peak &&
      !radio::started() && !g_campStats.recheckLate && g_campMotion.rechecking(ms))
    return Action::Light; // nextPollMs() remains 40 ms throughout the recheck
  const bool quiet = g_campMotion.quiet(ms,g_cadence.period) && !peak;
  const auto choice=campsleep::choose({resting, true, recording, low, hasAccel,
      pollOnly, safe, quiet, radio::started(),
      quiet && radio::settledForSleep(ms)});
  // An expired beacon can already have a phone in GAP before onConnect.
  return choice==Action::Deep && !radio::idleForSleep() ? Action::Awake : choice;
#endif
}

// Keep GPIO7 asserted and the LCD gate high. The normal UI/slider code releases
// the holds when needed. No boot, no step-filter reset, no SD or sensor teardown.
bool shortNap(bool walking) {
  if (!campsleep::napUs(millis(),g_lastAccelMs,g_lastSecondMs,g_cadence.period)) return false;
  if (radio::started() || esp_bt_controller_get_status()!=ESP_BT_CONTROLLER_STATUS_IDLE) {
    ++g_campStats.failures;
    g_lightFailed=true;
    LOGW(M_PWR,"BLE controller still active");
    return false;
  }
  constexpr gpio_num_t inputs[] = {gpio_num_t(PIN_BTN_A),gpio_num_t(PIN_BTN_B),gpio_num_t(PIN_POWER_SWITCH)};
  bool ready = powergate::retainForSleep() && backlight::sleep() &&
      esp_sleep_pd_config(ESP_PD_DOMAIN_RTC_PERIPH, ESP_PD_OPTION_ON)==ESP_OK;
  for (auto pin : inputs) ready = ready && gpio_wakeup_enable(pin,GPIO_INTR_LOW_LEVEL)==ESP_OK;
  bool gpio = ready && esp_sleep_enable_gpio_wakeup()==ESP_OK;
  const uint32_t us=campsleep::napUs(millis(),g_lastAccelMs,g_lastSecondMs,g_cadence.period);
  bool timer = gpio && us && esp_sleep_enable_timer_wakeup(us)==ESP_OK;
  const bool attempt = timer && inputsReleased();
  int64_t start=esp_timer_get_time();
  const esp_err_t result = attempt ? esp_light_sleep_start() : ESP_OK;
  const int64_t elapsed=esp_timer_get_time()-start;
  if (timer) esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_TIMER);
  if (gpio) esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_GPIO);
  for (auto pin : inputs) gpio_wakeup_disable(pin);
  if (attempt && result==ESP_OK) {
    P.sleptS+=g_campStats.add(us,elapsed,walking);
    // Fail back to normal polling for this power cycle if actual wake latency
    // extends the 40 ms step interval by more than one normal loop delay.
    if (g_cadence.period==campsleep::SampleMs) {
      if (!walking) ++g_campStats.recheckNaps;
      if (millis()-g_lastAccelMs>campsleep::SampleMs+2)
        ++(walking ? g_campStats.walkLate : g_campStats.recheckLate);
    }
    return true;
  }
  if (!gpio || (us && !timer) || (result!=ESP_OK && result!=ESP_ERR_SLEEP_REJECT &&
      result!=ESP_ERR_SLEEP_TOO_SHORT_SLEEP_DURATION)) {
    ++g_campStats.failures;
    g_lightFailed=true;
    LOGW(M_PWR,"light sleep unavailable gpio=%d timer=%d rc=%d",gpio,timer,int(result));
  }
  return false;
}

// forceS > 0 — уснуть ровно на столько (консольная команда sleep, проверка сна на голой плате)
void goToSleep(int32_t forceS = 0, bool parkRadio = false) {
  const bool probe=sensors::trial().sleeping();
  if (probe && (parkRadio || !inputsReleased() || forceS!=motionprobe::SleepSeconds ||
      !radio::settledForSleep(millis()) || probeAllowed()!=motionprobe::Result::None)) return;
  if(powergate::sliderProfile() && (g_sliderOff.busy() || !powergate::sliderWakeMask()))return;
  const bool mayRetryMotion=!probe && !parkRadio && forceS<=0 &&
      H.phase==hike::ACTIVE && P.recording && !P.power.low() && !P.power.critical();
  if (mayRetryMotion && g_motionGrace.active(millis())) return;
  // A platform fault must not retry (and log) on every 2 ms loop.
  // The ordinary awake loop still handles OFF, buttons and recording.
  constexpr uint32_t retryMs=5000;
  if(!powergate::retainForSleep()){
    ++g_campStats.failures;
    g_awake.extend(millis(),retryMs);
    LOGE(M_PWR,"HOLD не удержан: сон отменён");return;
  }
  const uint32_t serviceStart=millis();
  N.now = clockx::now();
  if (P.campN && N.now - P.lastFlushAt >= SD_FLUSH_S) flushCamp();
  // Будим на ближайшее: запись (если идёт) или маячок (если не невидимка); иначе через час
  uint32_t wakeAt = N.now + 3600;
  if (H.phase==hike::ACTIVE && P.recording && P.hikeStart && (int32_t)(P.nextLogAt - wakeAt) < 0) wakeAt = P.nextLogAt;
  uint16_t beaconEvery = P.power.beaconIntervalS(S.beaconS);
  if (beaconEvery && (int32_t)(P.nextBeaconAt - wakeAt) < 0) wakeAt = P.nextBeaconAt;
  int32_t sleepS = (int32_t)(wakeAt - N.now);
  if (sleepS < 1) sleepS = 1;
  if (sleepS > 3600) sleepS = 3600;
  if (forceS > 0) sleepS = forceS;

  if (!parkRadio) LOGD(M_PWR, "сон %ld с", (long)sleepS);
  // Буфер журнала почти полон — сбросить, иначе за следующие пробуждения начнёт терять строки
  if (dlog::pending() >= logbuf::RING_N * 3 / 4) flushLog();
  // A one-off short deep sleep after the last BLE window avoids destroying a
  // live NimBLE host and reinitializing its controller in the same boot.
  // A slow flush can make the last sample stale. Recheck at 25 Hz
  // before trying again, keeping prior rest only if the axes still match.
  const uint32_t serviceMs=millis()-serviceStart;
  if (parkRadio && !sdFault()) g_campMotion.serviced(serviceMs);
  if (!inputsReleased() || (forceS<=0 && !radio::idleForSleep())) return;
  // An SD flush after the alarm tick can fail with an empty queue
  // (verified binary, short CSV). Ordinary RAM is lost in deep sleep.
  // Let the next tick announce the fault once, then allow sleep as usual.
  if (forceS<=0 && sdFault() && !(P.alerts.active() & proto::AL_SD_ERROR)) {
    g_awake.extend(millis(),1000);
    return;
  }
  if (parkRadio && (sdFault() || !g_campMotion.quiet(millis()) || !radio::settledForSleep(millis()))) return;
  // A slow SD flush is part of the wait until the measurement/beacon.
  // Never start a full new wait if that deadline is already imminent.
  uint32_t plannedMs=parkRadio ? 0u : uint32_t(sleepS)*1000;
  if (!parkRadio && forceS<=0) {
    if (serviceMs>=plannedMs) return;
    plannedMs-=serviceMs;
    if (plannedMs<1000) { g_awake.extend(millis(),plannedMs); return; }
  }
  const auto timer = esp_sleep_enable_timer_wakeup(parkRadio ? campsleep::RadioSleepUs : uint64_t(plannedMs)*1000);
  // Кнопки (замыкают на GND) и прерывание движения MPU6050 (активный HIGH)
  const auto pullHigh=[](int pin) {
    return rtc_gpio_pullup_en(gpio_num_t(pin))==ESP_OK &&
           rtc_gpio_pulldown_dis(gpio_num_t(pin))==ESP_OK;
  };
  const uint64_t sliderMask=powergate::sliderWakeMask();
  const bool inputsReady=pullHigh(PIN_BTN_A) && pullHigh(PIN_BTN_B) &&
                         (!sliderMask || pullHigh(PIN_POWER_SWITCH));
  const auto ext = esp_sleep_enable_ext1_wakeup((1ULL << PIN_BTN_A) | (1ULL << PIN_BTN_B) | sliderMask, ESP_EXT1_WAKEUP_ANY_LOW);
  if (!inputsReady || timer!=ESP_OK || ext!=ESP_OK ||
      esp_sleep_pd_config(ESP_PD_DOMAIN_RTC_PERIPH, ESP_PD_OPTION_ON)!=ESP_OK) {
    if (timer==ESP_OK) esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_TIMER);
    if (ext==ESP_OK) esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_EXT1);
    ++g_campStats.failures;
    g_awake.extend(millis(),retryMs);
    LOGW(M_PWR,"sleep wake setup failed");
    return;
  }
  if (parkRadio) {
    g_parkedWalk=N.rest.walked();
    g_parkedMotion=g_campMotion.park();
    g_parkSampleUs=esp_rtc_get_time_us()-uint64_t(millis()-g_lastAccelMs)*1000;
  }
  const bool quietBeforeSleep = !measurementsPaused() && altitudeMpuQuiet(millis());
  const bool prepare=!probe && !parkRadio && !measurementsPaused();
  bool motionWake=false;
#ifndef FAKE_SENSORS
  if (prepare && sensors::presence().mpu && !sensors::accel72().ready()) {
    // Configure and check the whole wake path before stopping any service.
    // A pin already HIGH must not cause an immediate reboot loop.
    const auto pin=gpio_num_t(PIN_MPU_INT);
    const bool armed=sensors::armMotion(true);
    const int init=armed ? int(rtc_gpio_init(pin)) : -1;
    const int dir=init==ESP_OK ? int(rtc_gpio_set_direction(pin,RTC_GPIO_MODE_INPUT_ONLY)) : -1;
    const bool routed=dir==ESP_OK && rtc_gpio_pullup_dis(pin)==ESP_OK &&
        rtc_gpio_pulldown_en(pin)==ESP_OK;
    const int level=routed ? int(rtc_gpio_get_level(pin)) : -1;
    const bool high=level>0;
    const bool cancel=!inputsReleased() || (forceS<=0 && !radio::idleForSleep());
    const int wake=level==0 && !cancel ? int(esp_sleep_enable_ext0_wakeup(pin,1)) : -1;
    motionWake=wake==ESP_OK;
    if (motionWake) {
      LOGI(M_PWR,"MPU wake GPIO%d=%d init=%d dir=%d ext0=%d",PIN_MPU_INT,level,init,dir,wake);
    } else {
      if (armed) {
        rtc_gpio_deinit(pin);
        pinMode(PIN_MPU_INT,INPUT_PULLDOWN);
      }
      const bool first=mayRetryMotion && !g_motionRetried;
      // Avoid paying a second of awake time and another MPU setup on
      // every very short recording interval. The timer will retry soon.
      const bool timeForRetry=plannedMs>=15000;
      // A HIGH level alone can also mean a disconnected or stuck line.
      // Read the latched MOT_INT while restoring normal sampling.
      bool moved=false;
      if (cancel || (first && (high || timeForRetry))) {
        const bool latched=sensors::clearMotion();
        moved=high && latched;
      }
      if (!cancel && !moved) ++g_campStats.failures;
      if (cancel || (first && (moved || timeForRetry))) {
        esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_EXT1);
        esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_TIMER);
        if (!cancel) {
          g_motionRetried=true;
          g_motionGrace.extend(millis(),moved ? 30000u : 1000u);
          if (!moved) LOGD(M_PWR,"MPU wake failed, will retry");
        }
        return;
      }
      // Keep the original deadline and both buttons even on a permanent fault.
      LOGW(M_PWR,"MPU wake GPIO%d=%d init=%d dir=%d ext0=%d arm=%d, timer and inputs only",
           PIN_MPU_INT,level,init,dir,wake,int(armed));
    }
  }
#endif
  // Never run normal prepareSleep during a diagnostic: it powers down 0x72.
  if (prepare) sensors::prepareSleep();
  if (probe) {
    const auto pin=gpio_num_t(PIN_MPU_INT);
    if (rtc_gpio_init(pin)!=ESP_OK || rtc_gpio_set_direction(pin,RTC_GPIO_MODE_INPUT_ONLY)!=ESP_OK ||
        rtc_gpio_pulldown_dis(pin)!=ESP_OK || rtc_gpio_pullup_en(pin)!=ESP_OK ||
        esp_sleep_enable_ext0_wakeup(pin,0)!=ESP_OK || rtc_gpio_get_level(pin)!=1 ||
        !sensors::trialPrepareSleep(esp_rtc_get_time_us()) || rtc_gpio_get_level(pin)!=1 ||
        !inputsReleased() || !radio::settledForSleep(millis())) {
      esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_EXT0);
      esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_EXT1);
      esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_TIMER);
      rtc_gpio_deinit(pin);
      pinMode(PIN_MPU_INT,INPUT_PULLDOWN);
      return;
    }
  }
  if (g_storageReady && H.id && storage::hikeStart() == H.id) {
    // Deep sleep clears volatile-only history. Do not join the new track
    // to the old one through an unconfirmed section, even on a low battery.
    const auto tail = storage::volatileTail(P.campN ? P.campBuf[0] : nullptr);
    if (tail.points) {
      P.measurementGapPending = true;
      P.gpsBreakPending = true;
      P.distance.breakGeometry();
    }
    if (tail.points || tail.marks)
      LOGW(M_SD, "SD не подтвердила %lu точек, %lu меток",
           (unsigned long)tail.points, (unsigned long)tail.marks);
  }
  P.altitudeQuietSleep = quietBeforeSleep && motionWake;
  gps::power(false);
  radio::shutdown();
  ui::sleep();
  Serial.flush();

  const bool eligible = !probe && !measurementsPaused() &&
      N.pwr.batteryKnown() && N.pwr.voltage >= 2.0f && N.pwr.voltage <= 4.5f;
  const auto metering = sleep_power::beforeSleep(eligible, parkRadio,
      g_firstPowerTick ? 0u : millis() - g_lastSecondMs);
  // Estimate the remaining awake fraction from the last reading, before
  // taking the RTC snapshot. No extra conversion or wake for this fraction.
  if (metering.awakeMs)
    g_charge.add(P.usedMah,P.dischargeAverage.observe(N.pwr.currentMa, metering.awakeMs,
        P.power.moving(), g_sampleWithRadio, N.pwr.voltage, N.pwr.pct));
  rtcsnapshot::save(P, g_rtcBlob, g_rtcStateCrc, esp_rom_crc32_le);
  g_parkingRadio=parkRadio;
  if (parkRadio) ++g_campStats.parks;
  dlog::beforeSleep();
  g_deepCycle.plannedMs = plannedMs;
  // No logging, peripheral shutdown or flash writes after triggering the ADC.
  g_deepCycle.armed = metering.trigger && sensors::triggerSleepPower();
  g_deepCycle.startUs = esp_rtc_get_time_us();
  esp_deep_sleep_start();
}

// ---------------------------------------------------------------------------
// Exclusive idle-only trial. Keep debounced cancellation and hardware OFF
// working, but do not interleave unrelated I2C probes, BLE jobs or commands.
void logMotionFailure(const motionprobe::Detail& f) {
  using motionprobe::Fault;
  if (f.fault==Fault::None) return;
  const char* kind=f.fault==Fault::Read ? "read" : f.fault==Fault::Write ? "write" :
      f.fault==Fault::Probe ? "address" : f.fault==Fault::Different ? "value" :
      f.fault==Fault::InvalidAxes ? "axes" : "map";
  char want[5]="--", got[5]="--";
  if (f.hasExpected) snprintf(want,sizeof(want),"0x%02X",unsigned(f.expected));
  if (f.hasActual) snprintf(got,sizeof(got),"0x%02X",unsigned(f.actual));
  LOGW(M_PWR,"MOT72 %u/%u %s %s=0x%02X want=%s got=%s",unsigned(f.phase),unsigned(f.step),
       kind,f.fault==Fault::Probe ? "addr" : "reg",unsigned(f.reg),want,got);
}
void logMotionTest() {
  const auto& t=sensors::trial();
  LOGI(M_PWR,"MOT72 quiet=%05X skip=%05X tried=%05X pass=%05X",
       unsigned(t.quietMask),unsigned(t.skipped),unsigned(t.tried),unsigned(t.passed));
  LOGI(M_PWR,"WOM72 flags=%05X pins=%05X picked=%u saved=%u",
       unsigned(t.motionMask),unsigned(t.pinMask),unsigned(t.selected),
       unsigned(sensors::motionHistory().womConfirmed));
  if (t.have20)
    LOGI(M_PWR,"MOT72 init20=0x%02X drdy n=%u flag=%u pin=%u both=%u off=%u",
         unsigned(t.initial20),unsigned(t.readySamples),unsigned(t.readyFlags),
         unsigned(t.readyPins),unsigned(t.readyMatches),unsigned(t.readyUnsupported));
  LOGI(M_PWR,"MOT72 result=%u tilt=0x%02x gpio=%u wake=0x%02x pin=%u dirty=%u",
       unsigned(t.result),unsigned(t.tiltStatus),unsigned(t.signal),unsigned(t.wakeStatus),
       unsigned(t.wakePin),unsigned(t.dirty));
  logMotionFailure(t.failure);
  logMotionFailure(t.restoreFailure);
}
void serviceMotionTest(uint32_t now) {
  using namespace motionprobe;
  const auto& t=sensors::trial();
  const Stage before=t.stage;
  ui::poll(true);
  radio::poll();
  if (now-g_lastEnvMs>=1000) {
    g_lastEnvMs=now;
    N.pwr=sensors::readPower(P.batteryLevel);
  }
  Result why=probeAllowed();
  if ((ui::buttonMask()&1) || !ui::motionTestVisible()) why=Result::Cancel;
  if (why==Result::None && now-t.started>600 && !radio::settledForSleep(millis())) why=Result::Phone;
  if (why!=Result::None) sensors::trialStop(why);
  else if (now-t.started>=400 && radio::settledForSleep(millis()) && !ui::anyHeld()) sensors::trialStep();
  else if (now-t.started>=TrialTimeoutMs) sensors::trialStop(Result::Cancel);
  if (t.sleeping()) {
    goToSleep(SleepSeconds);
    // Deep sleep returns via setup. Any direct return is a failed setup.
    sensors::trialStop(Result::Setup);
  }
  if (!t.active()) {
    logMotionTest();
    ui::showMotionTest();
    g_lastSecondMs=millis()-1000;
    if (powergate::switchOn()) openButtonReconnectWindow();
  } else if (before!=t.stage) ui::draw();
  delay(3);
}

// Консоль отладки (USB): help
// ---------------------------------------------------------------------------

// Short, local-only input test. Use the real debounced inputs while consuming
// gestures, including releases that straddle the end of the test.
uint32_t keyStart = 0;
uint8_t keyLast = 0xff;

void reportKeys() {
  const uint8_t mask = ui::buttonMask();
  if (keyLast == mask) return;
  keyLast = mask;
  Serial.printf("KEY A=%d B=%d\n", mask & 1, (mask >> 1) & 1);
}

void printHardware() {
  const auto id = sensors::probeMpuIdentity();
  const uint8_t mask = ui::lcdAttempts() ? sensors::lastDisplayMask() : 0;
  Serial.printf("BOARD FW=%u.%u.%u SDA=%d SCL=%d A=%d B=%d\n",
      FW_MAJOR, FW_MINOR, FW_PATCH, PIN_SDA, PIN_SCL, PIN_BTN_A, PIN_BTN_B);
  Serial.printf("LCD last=%s ACK_3E=%d ACK_3F=%d power_now=%d attempts=%u frames_tx=%lu soft_addr_ack=%u\n",
      ui::lastLcdResult(), mask & 1, (mask >> 1) & 1, backlight::on(), unsigned(ui::lcdAttempts()),
      static_cast<unsigned long>(ui::lcdFrames()), unsigned(ui::lcdSoftAcks()));
  Serial.printf("MPU ACK_69=%d WHO_AM_I=", id.ack);
  if (id.read) Serial.printf("0x%02X", id.who);
  else Serial.print("UNREADABLE");
  const auto& extra = sensors::accel72();
  Serial.printf(" id_std=%d driver=%d mode=%s\n", id.recognized(), sensors::presence().mpu,
      extra.ready() ? "ACCEL_72" : (sensors::presence().mpu ? "MPU6050" : "OFF"));
  if (id.who == 0x72 || extra.ready()) {
    Serial.printf("ACCEL72 id_reads=%u check=%s pwr=0x%02X cfg=0x%02X gravity=%u/6\n",
        unsigned(id.matches72), extra.result(), extra.power(), extra.config(), unsigned(extra.plausible()));
    if (extra.sampled()) {
      const auto& a = extra.lastSample();
      Serial.printf("ACCEL72 last_check_raw=%d,%d,%d counts_per_g=%u\n",
          int(a.x), int(a.y), int(a.z), unsigned(extra.scale()));
    }
    float x, y, z;
    if (extra.ready() && sensors::readAccel(x,y,z))
      Serial.printf("ACCEL72 X=%.3f Y=%.3f Z=%.3f |a|=%.3f g\n", x, y, z, sqrtf(x*x+y*y+z*z));
  }
  compassusb::diagnostics();
  const auto& load = P.dischargeAverage.profile();
  Serial.printf("LOAD avg=%.1f moving=%.1f camp=%.1f BLE=%.1f sleep=%lus forecast=%u\n",
      load.all.averageMa(), load.moving.ma, load.resting.ma, load.bluetooth.ma,
      (unsigned long)P.sleptS, unsigned(P.dischargeAverage.state()));
  Serial.printf("DEEP ok=%lu miss=%lu last=%lums mA=%.1f\n", (unsigned long)P.deepSamples,
      (unsigned long)P.deepMissed, (unsigned long)P.deepLastMs, P.deepLastMa);
  Serial.printf("CAMP light=%lus naps=%lu park=%lu fail=%lu gap=%lums\n",
      (unsigned long)g_campStats.lightS, (unsigned long)g_campStats.naps,
      (unsigned long)g_campStats.parks, (unsigned long)g_campStats.failures, (unsigned long)g_maxParkGapMs);
  Serial.printf("CAMP polls 100ms=%lu 250ms=%lu 500ms=%lu split=%lu\n", (unsigned long)g_campStats.shortPolls,
      (unsigned long)g_campStats.restPolls, (unsigned long)g_campStats.longPolls, (unsigned long)g_campStats.splitPolls);
  Serial.printf("WALK light=%lus naps=%lu late=%lu\n",(unsigned long)g_campStats.walkS,
      (unsigned long)g_campStats.walkNaps,(unsigned long)g_campStats.walkLate);
  Serial.printf("CAMP recheck naps=%lu late=%lu\n",(unsigned long)g_campStats.recheckNaps,
      (unsigned long)g_campStats.recheckLate);
  Serial.printf("INA219 raw=%.3fV current=%.2fmA host=%d battery=%s\n",
      N.pwr.voltage, N.pwr.currentMa, HWCDC::isPlugged(),
      N.pwr.usbUncertain ? "USB_UNKNOWN" : (N.pwr.batteryKnown() ? "MEASURED" : "UNKNOWN"));
}

void console() {
  static char line[96];
  static size_t n = 0;
  // HWCDC returns -1 when its RX queue is missing. Only consume the
  // current batch so a continuously writing host cannot starve the loop.
  const int queued = Serial.available();
  for (int i = 0; i < queued; ++i) {
    const int value = Serial.read();
    if (value < 0) break;
    const char ch = static_cast<char>(value);
    if (ch != '\n' && ch != '\r') {
      if (n < sizeof(line) - 1) line[n++] = ch;
      continue;
    }
    if (!n) continue;
    line[n] = 0;
    n = 0;
    if(!strcmp(line,"slider on") || !strcmp(line,"slider off")){
      bool accepted=powergate::benchSwitch(!strcmp(line,"slider on"));
      Serial.println(accepted?"USB bench switch input updated":"Slider test input unavailable in this profile");
      continue;
    }
    // No console START/sleep/settings while saving, failed, or logically OFF on USB.
    if(powergate::sliderProfile() && (!powergate::switchOn() || g_sliderOff.busy())){
      Serial.println("OFF pending: only slider on|off is allowed; saving failure keeps HOLD");
      continue;
    }
    // Кто-то сидит в мониторе порта — 10 мин не уходим в глубокий сон (иначе USB пропадёт)
    g_awake.extend(millis(), 600000);
    if(!strcmp(line,"ota provision")){Serial.println(ota::provision()?"V2 OTA commissioned":"OTA commissioning refused");continue;}
    if(ota::exclusive()){Serial.println("OTA busy");continue;}
    if (compassusb::command(line, measurementsPaused())) continue;
    if (!strcmp(line, "diag")) {
      printHardware();
    } else if (!strcmp(line, "keytest")) {
      keyTest = true;
      keyStart = millis();
      keyLast = 0xff;
      Serial.println("KEY BEGIN 15000");
      reportKeys();
    } else if (!strcmp(line, "help")) {
      Serial.println("compass — показания 20 с, compass cal — сбор, compass save — сохранить, compass cancel — отменить");
      Serial.println("diag — LCD и WHO_AM_I MPU, keytest — тест A/B на 15 секунд без команд меню");
      Serial.println("st — состояние; i2c — сканер шины; gps on|off|auto|echo — GPS; gpsdiag on|off — запись диагностического trace; pcas <тело> — команда модулю;"
                     " win — окно BLE; info — чип и SD; log — сбросить журнал на SD; debug on|off — подробный журнал");
      Serial.println("Проверки: sleep <с> — глубокий сон (USB пропадёт, монитор переоткрыть); jump <±с> — переставить"
                     " часы, как телефон; newhike — начать новый поход; accel — ускорения MPU6050 в g;"
                     " motion on|off — проверка детектора; motion — INT и регистры (сброс защёлки)");
    } else if (!strcmp(line, "log")) {
      uint32_t n = dlog::pending();
      flushLog();
      Serial.printf("журнал: сброшено %lu, осталось %lu, всего на SD %lu строк\n", (unsigned long)(n - dlog::pending()),
                    (unsigned long)dlog::pending(), (unsigned long)dlog::syncEnd());
    } else if (!strcmp(line, "debug on") || !strcmp(line, "debug off")) {
      if (saveDebugSetting(!strcmp(line, "debug on")))
        Serial.printf("подробный журнал: %s\n", S.debug ? "вкл" : "выкл");
      else Serial.println("Не удалось сохранить режим журнала");
    } else if (!strcmp(line, "st")) {
      char charge[5];
      Serial.printf("t=%lu доверие=%d режим=%u запись=%d T=%.2f/%.2f P=%.1f H=%.0f U=%.3fВ I=%.1fмА %s шаги=%lu\n",
                    (unsigned long)N.now, clockx::trusted(), P.power.state(), P.recording, N.env.tempRaw,
                    N.env.tempCorr, N.env.pressHpa, N.env.hum, N.pwr.voltage, N.pwr.currentMa, chargeForLog(charge),
                    (unsigned long)P.stepDet.count());
      Serial.printf("GPS вкл=%d фикс=%d %.6f,%.6f спутн=%u/%u HDOP=%.1f подмена=%d маска=0x%02X NMEA=%lu ошибок=%lu\n",
                    N.gpsOn, N.fix, N.lat, N.lon, N.satsUsed, N.satsView, N.hdop, N.spoof, N.spoofMask,
                    (unsigned long)gps::parser().sentences(), (unsigned long)gps::parser().checksumErrors());
    } else if (!strcmp(line, "motion on")) {
      rtc_gpio_deinit((gpio_num_t)PIN_MPU_INT);
      pinMode(PIN_MPU_INT, INPUT);
      Serial.println(sensors::armMotion(true) ? "Тест движения: порог 2 мг, 1 мс; наклони MPU и введи motion" : "MPU6050 недоступен");
    } else if (!strcmp(line, "motion off")) {
      sensors::stopMotion();
      Serial.println("Проверка движения выключена");
    } else if (!strcmp(line, "motion")) {
      int level = digitalRead(PIN_MPU_INT);  // до чтения INT_STATUS: оно сбросит защёлку
      sensors::MotionStatus m{};
      if (sensors::readMotion(m)) {
        Serial.printf("MPU INT GPIO%d=%d MOT=%u ENABLE=0x%02X CFG=0x%02X PWR=0x%02X STATUS=0x%02X\n",
                      PIN_MPU_INT, level, (m.status & 0x40) != 0, m.enabled, m.config, m.power, m.status);
        Serial.printf("MPU WHO_AM_I=0x%02X ACCEL_CFG=0x%02X MOT_THR=%u MOT_DUR=%u MOT_CTRL=0x%02X\n",
                      m.who, m.accel, m.threshold, m.duration, m.control);
      } else Serial.println("MPU6050 недоступен");
    } else if (!strcmp(line, "accel")) {
      float ax, ay, az;
      if (sensors::readAccel(ax, ay, az)) {
        Serial.printf("ACCEL%s X=%.3f Y=%.3f Z=%.3f |a|=%.3f g шаги=%lu\n",
#ifdef FAKE_SENSORS
                      " [FAKE_SENSORS]",
#else
                      sensors::accel72().ready() ? " [0x72]" : " [MPU6050]",
#endif
                      ax, ay, az, sqrtf(ax * ax + ay * ay + az * az), (unsigned long)P.stepDet.count());
      } else {
        Serial.println("MPU6050: ошибка чтения ускорений, проверь WHO_AM_I командой diag");
      }
    } else if (!strcmp(line, "i2c")) {
      for (uint8_t a = 1; a < 127; a++) {
        if (sensors::i2cProbe(a)) Serial.printf("I2C 0x%02X\n", a);
      }
    } else if (!strcmp(line, "gps on")) {
      if (measurementsPaused()) {
        // The pause stops both UART processing and the battery monitor.
        g_consoleGps.clear();
        Serial.println("Пауза измерений: GPS выключен");
      } else if (P.power.critical()) {
        g_consoleGps.clear();
        Serial.println("Критический заряд: GPS включается автоматически для записи точки");
      } else {
        g_consoleGps.set(true, millis());
        gps::power(true);
        Serial.println("GPS включён вручную на 10 мин; gps auto — автоматика");
      }
    } else if (!strcmp(line, "gps off")) {
      g_consoleGps.set(false, millis());
      gps::power(false);
      Serial.println("GPS выключен вручную на 10 мин; gps auto — автоматика");
    } else if (!strcmp(line, "gps auto")) {
      g_consoleGps.clear();
      Serial.println("GPS: автоматика восстановлена");
    } else if (!strcmp(line, "gps echo")) {
      static bool echo = false;
      echo = !echo;
      gps::setEcho(echo);
    } else if (!strncmp(line, "pcas ", 5)) {
      gps::sendCommand(line + 5);
    } else if (!strncmp(line, "sleep ", 6)) {
      int32_t s = atol(line + 6);
      if (s < 1 || s > 3600) {
        Serial.println("sleep 1..3600");
      } else {
        Serial.printf("сплю %ld с; после пробуждения переоткрой монитор и введи st\n", (long)s);
        goToSleep(s);
      }
    } else if (!strncmp(line, "jump ", 5)) {
      int32_t d = atol(line + 5);
      clockx::setFromPhone(clockx::now() + d);
      onClockJump(d);
      Serial.printf("часы переставлены на %+ld с (как от телефона), t=%lu\n", (long)d, (unsigned long)N.now);
    } else if (!strcmp(line,"gpsdiag on")) {
      g_gpsDiagnostic=true;g_gpsDiagnosticCount=0;
      Serial.println("GPS trace ON: /logs/gnss-trace.bin, максимум 512 записей/1 МиБ; содержит координаты");
    } else if (!strcmp(line,"gpsdiag off")) {
      g_gpsDiagnostic=false;Serial.println("GPS trace OFF; файл сохранён");
    } else if (!strcmp(line, "newhike")) {
      auto res=changeHike(hike::START,H.id,H.revision,esp_random()|1u);
      Serial.printf("START: %u\n",res); sendInfo();
      LOGI(M_SYS, "новый поход %lu (команда)", (unsigned long)P.hikeStart);
    } else if (!strcmp(line, "win")) {
      radio::openWindow(makeBeacon(), true);
    } else if (!strcmp(line, "info")) {
      uint32_t totalMb=0, freeMb=0;
      Serial.printf("Чип: %s, ядер %d, PSRAM %u, SD %d", ESP.getChipModel(), ESP.getChipCores(),
                    ESP.getPsramSize(), storage::sdOk());
      if (storage::readCapacityMb(totalMb,freeMb))
        Serial.printf(" (%lu/%lu МБ)\n",(unsigned long)freeMb,(unsigned long)totalMb);
      else Serial.println(" (объём неизвестен)");
    } else {
      Serial.println("? help");
    }
  }
}

struct SliderSaveActions {
  bool abortInactive(){return ota::abortForOff();}
  bool saveData(){
    N.now=clockx::now();
    // A second OFF after an interrupted flush must not queue a second final point.
    if(H.phase==hike::ACTIVE && P.recording)logPoint();
    P.recording=false;
    gps::power(false);N.gpsOn=false;N.fix=false;N.src=0;
    N.recovering=false;N.spoof=false;N.speedKmh=0;N.altValid=false;
    flushCamp();
    ensureStorage();
    return !g_sdError && !P.campN && storage::verifyClosedCheckpoint() && saveAltitudeCheckpoint();
  }
  bool saveSession(){
    hike::State saved;
    if(!poweroff::sessionForOff(H,saved) || !saveLifecycle(saved))return false;
    const uint32_t last=P.lastPointTime;
    const EnergyCheckpoint energy{P.hikeStart,P.usedMah};
    EnergyCheckpoint check{};
    const bool ok = g_prefs.putULong("last",last)==sizeof(last) &&
      g_prefs.getULong("last",UINT32_MAX)==last &&
      g_prefs.putBytes("energy",&energy,sizeof(energy))==sizeof(energy) &&
      g_prefs.getBytes("energy",&check,sizeof(check))==sizeof(check) &&
      !memcmp(&energy,&check,sizeof(energy)) &&
      g_prefs.putBool("rec",false)==1 && !g_prefs.getBool("rec",true);
    // Load history is optional. Give the verified hike checkpoint priority
    // if NVS runs out of space or starts refusing writes during shutdown.
    if (ok) saveLoadProfile(true);
    return ok;
  }
  bool flushLogs(){return dlog::flushForShutdown();}
};

void startSlider(){
  if(!powergate::sliderProfile())return;
  // HOLD is already asserted. Confirm the first OFF before latching it:
  // one transient low during pin setup must not pause a recorded hike.
  // Timer wakes with the slider ON must stay on the fast path.
  bool on=powergate::switchOn();
  if(!on){
    const uint32_t first=millis();
    do {
      delay(1);
      on=powergate::switchOn();
    } while(!on && uint32_t(millis()-first)<poweroff::Slider::DEBOUNCE_MS);
  }
  g_sliderOff.begin(on,millis());
}

bool serviceSliderOff(uint32_t ms){
  if(!powergate::sliderProfile())return false;
  static bool sensorsPaused=false;
  static uint32_t releasedMs=0;
  const bool on=powergate::switchOn();
  if(on && g_sliderHoldReleased){powergate::restoreSliderHold();g_sliderHoldReleased=false;}
  const bool wasOn=g_sliderOff.on();
  const bool retryPoint = g_sdError.pending() && P.campN && !g_incompleteRestore &&
      !P.recording && H.phase==hike::ACTIVE && H.id && H.id==P.hikeStart;
  g_sliderOff.observe(on,ms,retryPoint);
  if(!g_sliderOff.busy()){
    if(g_sliderQuiesced){
      // Saving already made an active hike RECOVERY; ON is not RESUME.
      uint8_t bytes[247];size_t len;while(radio::popCommand(bytes,len)){}
      g_sliderQuiesced=false;
      // The sensors may have been off since a manual pause, even on a quick ON.
      if(sensorsPaused)sensors::begin(false);
      P.batteryLevel.interrupt();
      N.now=clockx::now();
      readEnvAndPower();
      g_lastEnvMs=g_lastSecondMs=millis(); // never bill time spent logically OFF
      ui::splash("ON: запись не начата");
      radio::openWindow(makeBeacon(),false);
    }
    return false;
  }
  if(!g_sliderQuiesced){
    g_sliderQuiesced=true;
    sensorsPaused=measurementsPaused();
    ui::stopSound();
    compassusb::stop();
    g_archive.cancel();
    g_sync.active=false;for(auto& job:g_syncWait)job.active=false;
    g_consoleGps.clear(); // OFF can return to ON without resetting RAM on USB
    radio::disconnect();radio::shutdown();
    ui::splash("Сохранение перед OFF");
  }
  if(g_sliderOff.state()==poweroff::State::Requested){
    SliderSaveActions actions;
    // Flash writes are synchronous on this task: OFF is handled after a write returns.
    const bool release=g_sliderOff.save(ota::offPhase(),false,actions);
    if(release){
      gps::power(false);N.gpsOn=false;
      ui::sleep();Serial.flush();
      g_sliderHoldReleased=powergate::releaseSliderHold();
      releasedMs=millis(); // sampled after the synchronous checkpoint
    }else if(g_sliderOff.state()==poweroff::State::Failed){
      // A failure keeps HOLD high for the error screen and buttons.
      // Even an abort before saveData() must stop sensor conversions.
      P.recording=false;
      gps::power(false);
      N.gpsOn=false;
      sensors::pauseMeasurements();
      sensorsPaused=true;
      ui::splash("Ошибка сохранения");
      Serial.println("OFF failed: data not confirmed, HOLD remains HIGH; recording is stopped");
    }
  }
  if(g_sliderOff.state()==poweroff::State::Released && !on && !g_sliderHoldReleased)
    g_sliderHoldReleased=powergate::releaseSliderHold();
  if(g_sliderOff.state()==poweroff::State::Failed){
    // A dark LCD must not power up during OFF. Its first error splash
    // may therefore be pending or time out without a single frame.
    if(!wasOn && g_sliderOff.on()) ui::splash("Ошибка сохранения");
    const bool visible=ui::screenActive();
    ui::poll(true); // Keep the configured timer and wake; no hike/menu commands in OFF.
    if(!visible&&ui::screenActive())ui::splash("Ошибка сохранения");
  }
  // USB/backfeed can leave the CPU on. Do not delay the HOLD cut for I2C.
  if(g_sliderOff.state()==poweroff::State::Released && !on && !sensorsPaused &&
     uint32_t(millis()-releasedMs)>=100){
    sensors::pauseMeasurements();
    sensorsPaused=true;
  }
  console();delay(5);return true;
}

}  // namespace

// ---------------------------------------------------------------------------
// Самопроверка (ТЗ, раздел 13) — общая для INFO и экрана
// ---------------------------------------------------------------------------

uint8_t buildChecks(proto::Check* c, bool includeSd, uint32_t* sdFreeMb, uint32_t* sdTotalMb) {
  const sensors::Presence& pr = sensors::presence();
  uint8_t n = 0;
  c[n++] = {1, (uint8_t)(pr.display ? 0 : 2), (uint8_t)(pr.display ? 0 : 1), sensors::displayAddress()};
  c[n++] = {2, (uint8_t)(pr.ina ? 0 : 2), (uint8_t)(pr.ina ? 0 : 1), 0x40};
  c[n++] = {3, (uint8_t)(pr.mpu ? 0 : 2), (uint8_t)(pr.mpu ? 0 : 1), 0x69};
  c[n++]={4,(uint8_t)(pr.compass?0:1),compassusb::checkCode(),pr.compassAddr};
  if (!pr.bme) c[n++] = {5, 2, 1, 0x76};
  else if (!pr.bmeIdOk) c[n++] = {5, 2, 2, pr.bmeAddr};
  else c[n++] = {5, 0, 0, pr.bmeAddr};
  if (includeSd) ensureStorage();
  c[n++] = g_sdHealth.check(includeSd, g_sdError || g_incompleteRestore, sdFreeMb, sdTotalMb);
  if (!gps::isOn()) c[n++] = {7, 0, 7, 0};
  else if (gps::onSeconds() > 5 && !gps::alive()) c[n++] = {7, 2, 4, 0};
  else if (N.spoof) c[n++] = {7, 1, 5, 0};
  else if (N.recovering) c[n++] = {7, 1, 6, 0};
  else if (!N.fix) c[n++] = {7, 1, 6, 0};
  else c[n++] = {7, 0, 0, 0};
  if (!N.pwr.batteryKnown()) c[n++] = {8, 1, 12, 0};
  else if (P.power.critical()) c[n++] = {8, 2, 8, 0};
  else if (P.power.low()) c[n++] = {8, 1, 8, 0};
  else c[n++] = {8, 0, 0, 0};
  if (!clockx::rtcPresent()) c[n++] = {9, 2, 1, clockx::ADDR_RTC};
  else if (!clockx::trusted()) c[n++] = {9, 1, 11, clockx::ADDR_RTC};
  else c[n++] = {9, 0, 0, clockx::ADDR_RTC};
  c[n++]={10,0,19,0};
  return n;
}

// ---------------------------------------------------------------------------

// Cold starts only. The diagnostic counters are independent of hike state.
void logBoot() {
  const esp_reset_reason_t rr = esp_reset_reason();
  // This SDK folds USB UART, USB JTAG and power glitches into UNKNOWN.
  // Read CPU0, matching esp_reset_reason_init. Do not clear any RTC flags.
  const uint8_t raw=uint8_t(esp_rom_get_reset_reason(0));
  static_assert(ESP_RST_POWERON==1 && ESP_RST_PANIC==4 && ESP_RST_INT_WDT==5 &&
                ESP_RST_TASK_WDT==6 && ESP_RST_WDT==7 && ESP_RST_BROWNOUT==9,"reset cause mapping");
  const bool fault=rr==ESP_RST_PANIC || rr==ESP_RST_INT_WDT || rr==ESP_RST_TASK_WDT ||
                   rr==ESP_RST_WDT || rr==ESP_RST_BROWNOUT;
  // Preferences::getULong returns the default for an I/O failure too.
  // IDF 4.4 may also report NOT_FOUND after a page read failed.
  // nvs_get_stats checks cached page states, without reading flash.
  // Stop before creating the namespace, updating a counter or claiming
  // success if the driver marked a page INVALID. This is not atomic.
  auto pagesOk=[] {
    nvs_stats_t stats{};
    return nvs_get_stats(nullptr,&stats)==ESP_OK;
  };
  nvs_handle_t handle{};
  const bool opened=pagesOk() && nvs_open("diag",NVS_READWRITE,&handle)==ESP_OK;
  auto read=[&](const char* name,uint32_t& value) {
    const auto err=nvs_get_u32(handle,name,&value);
    if (err==ESP_ERR_NVS_NOT_FOUND) value=0;
    return err==ESP_OK || err==ESP_ERR_NVS_NOT_FOUND;
  };
  uint32_t boots=0, reason=0;
  char key[12];
  snprintf(key,sizeof(key),"r%u",unsigned(rr));
  bool ok=opened && read("boots",boots) && read(key,reason) &&
          boots<UINT32_MAX && reason<UINT32_MAX;
  uint32_t counts[ESP_RST_BROWNOUT+1]{};
  for (auto code : {ESP_RST_POWERON, ESP_RST_PANIC, ESP_RST_INT_WDT,
                   ESP_RST_TASK_WDT, ESP_RST_WDT, ESP_RST_BROWNOUT}) {
    if (!ok) break;
    if (code==rr) counts[code]=reason+1;
    else {
      char name[12];
      snprintf(name,sizeof(name),"r%u",unsigned(code));
      ok=read(name,counts[code]);
    }
  }
  if (ok && !pagesOk()) ok=false;
  if (ok) {
    ++boots;
    ++reason;
    // One commit, not a transaction. Report failures without retrying
    // either key, even if a physical write may already have completed.
    ok=nvs_set_u32(handle,key,reason)==ESP_OK && pagesOk() &&
       nvs_set_u32(handle,"boots",boots)==ESP_OK && pagesOk() &&
       nvs_commit(handle)==ESP_OK;
  }
  if (opened) nvs_close(handle);
  if (!ok) {
    LOGE(M_SYS,"сброс [%u] %u.%u.%u, ошибка NVS ROM=%02X",unsigned(rr),
         unsigned(FW_MAJOR),unsigned(FW_MINOR),unsigned(FW_PATCH),unsigned(raw));
    return;
  }
  bootreport::Lines lines;
  lines.format(boots,rr,FW_MAJOR,FW_MINOR,FW_PATCH,raw);
  lines.summary(counts[ESP_RST_POWERON],counts[ESP_RST_PANIC],
                uint64_t(counts[ESP_RST_INT_WDT])+counts[ESP_RST_TASK_WDT]+counts[ESP_RST_WDT],
                counts[ESP_RST_BROWNOUT]);
  dlog::log(fault ? logbuf::ERR : logbuf::INFO,logbuf::M_SYS,"%s",lines.boot);
  LOGI(M_SYS,"%s",lines.totals);
}

bool saveDeviceOption(options::Item item,uint16_t value) {
  if (!options::save(g_prefs,S,item,value)) return false;
  using options::Item;
  if (item==Item::Gps || item==Item::Pulse) {
    P.pulse=logic::GpsPulse{};
    applySettings();
    if (radio::connected()) sendInfo();
  } else if (item==Item::Moving || item==Item::Camp) {
    applySettings();
    limitRecordingDeadlines();
  }
  return true;
}

const navigation::Track& navigationTrack() {
  if (g_navigationHike != H.id) {
    g_navigationTrack = {};
    if (H.id) {
      ensureStorage();
      storage::forEachPoint([](const proto::Point& point) { g_navigationTrack.append(point); });
      for (uint8_t i = 0; i < P.campN; ++i) {
        proto::Point point{};
        proto::decodePoint(P.campBuf[i], proto::POINT_ALT_SIZE, point);
        g_navigationTrack.append(point);
      }
    }
    g_navigationHike = H.id;
  }
  return g_navigationTrack;
}

const navigation::Coordinate* navigationTarget() {
  return g_activeTarget.enabled && g_activeTarget.hike == H.id &&
      (H.phase == hike::ACTIVE || H.phase == hike::RECOVERY)
      ? &g_activeTarget.position : nullptr;
}

bool navigationTargetPrepared() { return targetPrepared(); }

const navigation::Coordinate* navigationTargetPreview() {
  return targetPrepared() ? &g_pendingTarget.position : navigationTarget();
}


void setup() {
  const uint64_t bootUs = esp_rtc_get_time_us() - uint64_t(esp_timer_get_time());
  const bool backlightOk=backlight::begin(); // Before OTA rollback and peripheral init.
  ota::earlyBoot();
  powergate::begin();
  startSlider();
  setCpuFrequencyMhz(80);  // BLE и датчикам хватает, ток меньше
  Serial.begin(115200);
  g_bootMs = millis();
  dlog::begin(g_deepCycle.logElapsedUs(bootUs,g_parkingRadio));
  if(!backlightOk)LOGW(M_PWR,"LCD supply GPIO init failed; control disabled");
  if(POWER_SLIDER_BENCH)LOGW(M_PWR,"SLIDER_BENCH: USB only, virtual switch; no physical GPIO or OTA receiver");

  esp_sleep_wakeup_cause_t wake = esp_sleep_get_wakeup_cause();
  bool cold = wake == ESP_SLEEP_WAKEUP_UNDEFINED;

  const bool badSnapshot = !cold &&
      !rtcsnapshot::load(P, g_rtcBlob, g_rtcStateCrc, esp_rom_crc32_le, PERSIST_MAGIC);
  if (cold || badSnapshot) { initPersist(); cold=true; }
  guardedboot::inspect(cold);
  if (badSnapshot) LOGW(M_PWR, "RTC: ошибка памяти сна, холодный старт");
  if(cold){g_fixAnnounced=false;g_gpsDiagnostic=false;g_gpsDiagnosticCount=0;}
  if (cold || !g_parkingRadio || wake!=ESP_SLEEP_WAKEUP_TIMER) g_parkSampleUs=0;
  if (!cold && g_parkingRadio) P.stepDet.afterQuietCamp();
  else P.stepDet.resume();
  P.bootCount++;

  // Start the LCD rail early. Loading settings counts towards the 500 ms POR.
  // Only the explicit diagnostic wakes the LCD on EXT0 or timeout.
  // EXT1 is shared by the two buttons and the OFF slider. Sample once
  // so LCD, key gestures and diagnostics agree about the actual source.
  const uint64_t wakeMask=wake==ESP_SLEEP_WAKEUP_EXT1 ? esp_sleep_get_ext1_wakeup_status() : 0;
  const int wakePin=(wakeMask & (1ULL<<PIN_BTN_A)) ? PIN_BTN_A :
                    (wakeMask & (1ULL<<PIN_BTN_B)) ? PIN_BTN_B : -1;
  const bool probeWake = !cold && sensors::trial().sleeping();
  const uint64_t wakeUs=probeWake ? esp_rtc_get_time_us() : 0;
  const bool displayWake = cold || probeWake || wakePin>=0;
  if (displayWake && powergate::switchOn()) backlight::set(true);
  loadSettings();
  applySettings();
  // Only boot waits before opening the shared bus. All later UI wakes and
  // retries use millis() so buttons, BLE and the power switch keep working.
  const uint32_t remaining = backlight::settleRemainingMs();
  if (remaining) delay(remaining);
  i2cguard::begin();
  // Read the latched event and restore the original configuration before
  // accelerometer discovery. A button or fallback wake can never pass.
  if (probeWake) {
    using motionprobe::Wake;
    sensors::trialWake(wake==ESP_SLEEP_WAKEUP_EXT0 ? Wake::External :
                       wake==ESP_SLEEP_WAKEUP_TIMER ? Wake::Timer : Wake::Other,wakeUs);
  }
  auto& motionHistory=sensors::motionHistory();
  motionHistory.load(g_prefs);
  if (probeWake && sensors::trial().result==motionprobe::Result::Pass &&
      !motionHistory.remember(g_prefs,sensors::trial()))
    LOGW(M_PWR,"MOT72 profile save failed");
  bool rtcOk = clockx::begin(cold);
  N.now = clockx::now();
  const uint32_t deepMs = cold || g_parkingRadio ? 0 : g_deepCycle.elapsedMs(bootUs);
  if (cold) {
    g_campStats={}; g_lastResyncS=0; g_tick=0; g_reserveCheckS=0;
    g_maxParkGapMs=0; g_parkSampleUs=0; g_parkingRadio=false;
    initPersist(); P.bootCount=1; P.recording=false; applySettings();
    restoreLoadProfile();
    logBoot();
    if (!rtcOk) LOGE(M_RTC, "DS3231: нет ответа I2C 0x68; проверь питание, SDA/SCL и общий GND");
    else if (!clockx::trusted()) LOGW(M_RTC, "часы не проверены: стояли или не ставились");
  } else {
    P.deepRemainderMs += deepMs;
    P.sleptS += P.deepRemainderMs / 1000;
    P.deepRemainderMs %= 1000;
    dlog::Counters& c = dlog::counters();
    if (wake == ESP_SLEEP_WAKEUP_TIMER) c.wakeTimer++;
    else if (wakePin>=0) c.wakeButton++;
    else if (wake == ESP_SLEEP_WAKEUP_EXT0) c.wakeMotion++;
    if (!rtcOk) LOGW(M_RTC, "DS3231 не ответил после сна — время по внутренним часам");
    if (wake != ESP_SLEEP_WAKEUP_TIMER) {
      LOGD(M_PWR, "проснулся: %s", wakePin>=0 ? "кнопка" :
           (wakeMask & powergate::sliderWakeMask()) ? "ползунок" :
           wake==ESP_SLEEP_WAKEUP_EXT0 ? "движение" : "?");
    }
  }
  loadLifecycle();
  const bool bootPaused=H.phase==hike::ACTIVE && (cold ? coldStartPaused() : !P.recording);
  if (!cold && !bootPaused && !g_parkingRadio && !probeWake) {
    P.deepLastMs = deepMs;
    P.deepLastMa = g_deepCycle.sampleReady(deepMs, wake == ESP_SLEEP_WAKEUP_TIMER)
        ? sensors::readSleepMa() : NAN;
    const float charge = P.dischargeAverage.observeDeep(P.deepLastMa, deepMs);
    if (charge > 0) {
      g_charge.add(P.usedMah,charge);
      ++P.deepSamples;
    } else ++P.deepMissed;
  }
  g_deepCycle = {};
  if (bootPaused) {
    if (cold) sensors::pauseMeasurements();
    N.env={false,NAN,NAN,NAN,NAN,NAN,NAN};
    N.pwr={false,NAN,NAN,0xFF,false};
    N.trend3h=NAN;
  } else {
    sensors::begin(cold);
    checkSensorBus();
  }
  if (cold || wake == ESP_SLEEP_WAKEUP_EXT0 || !sensors::presence().mpu) P.altitudeQuietSleep = false;
  if (!probeWake && !bootPaused && wake == ESP_SLEEP_WAKEUP_EXT0) {
    sensors::clearMotion();
    g_awake.extend(millis(), 30000);  // считаем шаги 30 с: вдруг пошли
  }
  gps::begin();
  ui::begin(cold, wakePin, probeWake && powergate::switchOn(), cold ? ESP.getChipModel() : nullptr);

  if (cold) {
    delay(300);
    Serial.printf("\nvabuGEOde %u.%u.%u, чип %s%s\n", FW_MAJOR, FW_MINOR, FW_PATCH, ESP.getChipModel(),
#ifdef FAKE_SENSORS
                  " [FAKE_SENSORS]"
#else
                  ""
#endif
    );
    ensureStorage();
    {
      const sensors::Presence& pr = sensors::presence();
      uint32_t freeMb=0, totalMb=0;
      if (!storage::sdOk()) LOGE(M_SD, "SD не найдена — трек только в памяти");
      else if (!storage::readCapacityMb(totalMb,freeMb)) LOGW(M_SD, "SD: объём недоступен");
      else LOGI(M_SD, "SD %lu МБ, свободно %lu МБ", (unsigned long)totalMb, (unsigned long)freeMb);
      // The former 80-byte log record lost the LCD and the end of the
      // compass status. Use cached observations only, never probe again.
      busreport::Line bus;
#ifdef FAKE_SENSORS
      constexpr bool simulated=true;
#else
      constexpr bool simulated=false;
#endif
      bus.format(busreport::lcd(pr.display,sensors::softDisplay(),sensors::displayAddress()),
                 bootPaused,simulated,pr.bme,pr.bmeIdOk,pr.ina,sensors::accel72().ready(),pr.mpu,pr.compass);
      LOGI(M_SENS, "%s", bus.text);
      LOGI(M_SYS, "настройки: GPS %s/%u с, маячок %u с, запись %u/%u с, отладка %s", S.gpsMode ? "импульсы" : "всегда",
           S.gpsPulseS, S.beaconS, S.logMovingS, S.logCampS, S.debug ? "вкл" : "выкл");
    }
    loadBlacklist();
    P.hikeStart=H.id;
    g_incompleteRestore=false;
    if (H.id && H.phase!=hike::ERROR) {
      guardedboot::enter(startguard::Phase::Track);
      storage::openHike(H.id);
      P.altitudeEnabled = storage::altitudeTrack();
      AltitudeCheckpoint altitudeState{};
      if (P.altitudeEnabled &&
          g_prefs.optionalBlobs().getBytes("altitude", &altitudeState, sizeof(altitudeState)) == sizeof(altitudeState) &&
          altitudeState.hike == H.id) P.altitudeFilter.restore(altitudeState.filter);
      g_incompleteRestore = !restoreSavedTrack(false) && H.phase!=hike::ENDED;
      EnergyCheckpoint energy{};
      // A failed read can leave a valid hike id and only part of the float.
      if (g_prefs.optionalBlobs().getBytes("energy",&energy,sizeof(energy))==sizeof(energy) &&
          energy.hike==H.id && isfinite(energy.used) && energy.used>=0) P.usedMah=energy.used;
    }
    guardedboot::enter(startguard::Phase::Resume);
    P.recording=false;
    g_shiftFromPoint=g_shiftFromMark=NO_SHIFT;
    P.nextLogAt=N.now; P.nextBeaconAt=N.now;
    guardedboot::mark(startguard::Phase::Recover);
    if (!bootPaused) readEnvAndPower();
    recoverColdBoot();
    guardedboot::mark(startguard::Phase::Clear);
    // После включения 2 мин окно подключения (без сопряжения новых) и не спим
    g_awake.extend(millis(), 120000);
    guardedboot::mark(startguard::Phase::Window);
    radio::openWindow(makeBeacon(), false);
    guardedboot::mark(startguard::Phase::Clear);
  } else if (wakePin>=0) {
    g_awake.extend(millis(), 3000);  // дать кнопке отработать
  }
  // A saved step count alone says nothing about movement while off.
  N.rest.reset(P.stepDet.count());
  if (!cold && !bootPaused) {
    if (wake == ESP_SLEEP_WAKEUP_TIMER && !probeWake) g_timerSampleMs = millis();
    readEnvAndPower();
  }
  if (probeWake && powergate::switchOn()) {
    logMotionTest();
    openButtonReconnectWindow();
  }
  ota::begin();
  if (cold) guardedboot::enter(startguard::Phase::Clear);
  g_lastSecondMs = millis() - 1000;  // первый тик — сразу, не ждать секунду
}

// No step counter or barometric motion filter consumes acceleration outside
// a hike. Retain two health samples per second and full speed for diagnostics.
uint32_t accelIntervalMs() {
  if (H.phase==hike::ACTIVE || ui::screenActive() || compassusb::active() ||
      keyTest || HWCDC::isPlugged()) return g_cadence.period;
  return 500;
}

// Keep the UART running even when walking alone. At 9600 8N1 at most eight
// bytes arrive in an 8 ms wait. Never stretch a step or one-second deadline.
uint32_t backgroundWaitMs() {
  if (!P.power.moving() || H.phase!=hike::ACTIVE || !P.recording ||
      radio::state()!=radio::State::OFF || ui::screenActive() || ui::anyHeld() ||
      ui::busy() || keyTest || compassusb::active() || ota::exclusive() ||
      g_sliderOff.busy() || g_sync.active || g_archive.active() ||
      HWCDC::isPlugged() || !inputsReleased()) return 2;
  for (const auto& job : g_syncWait) if (job.active) return 2;
  const uint32_t now=millis();
  const uint32_t accelAge=now-g_lastAccelMs, tickAge=now-g_lastSecondMs;
  if (accelAge>=campsleep::SampleMs || tickAge>=1000) return 1;
  uint32_t wait=campsleep::SampleMs-accelAge;
  if (1000-tickAge<wait) wait=1000-tickAge;
  return wait<8 ? wait : 8;
}

void loop() {
  uint32_t ms = millis();
  if (sensors::trial().active() && !powergate::switchOn()) sensors::trialStop(motionprobe::Result::Cancel);
  // With USB power the chip can keep running in OFF for hours. Do not
  // count that interval as a stuck loop on return to ON.
  if (serviceSliderOff(ms)) { g_loopTiming.suspend(); return; }
  discardStaleTransfers();
  const auto previous=g_loopTiming.begin(ms,dlog::debug());
  if (previous.total>dlog::counters().maxLoopMs) dlog::counters().maxLoopMs=previous.total;
  if (previous.total>2000) {
    if (previous.stage)
      LOGW(M_SYS,"цикл стоял %lu мс | %s %lu", (unsigned long)previous.total,
           previous.stage,(unsigned long)previous.longest);
    else LOGW(M_SYS,"цикл стоял %lu мс",(unsigned long)previous.total);
  }

  if(ota::exclusive() && ms-g_lastEnvMs>=1000){
    g_lastEnvMs=ms;N.now=clockx::now();readEnvAndPower();
    if (radio::live()) sendCurrentStatus();
  }
  ota::poll(otaConditions(),hike::valid(H)&&powergate::available());
  const bool actionsBlocked=ota::exclusive() || keyTest;
  if (sensors::trial().active()) {
    serviceMotionTest(ms);
    g_loopTiming.suspend();
    return;
  }
  const auto button=ui::poll(actionsBlocked);
  if (keyTest) {
    reportKeys();
    if (uint32_t(ms - keyStart) >= 15000) {
      keyTest = false;
      Serial.println("KEY END");
    }
  }
  if (ui::buttonPressed()) openButtonReconnectWindow();
  if(!actionsBlocked)handleButton(button);
  if (sensors::trial().active()) return;

  if (i2cguard::blocked() && !actionsBlocked && powergate::switchOn() && !g_sliderOff.busy()) {
    timedThrough("FRONT");
    serviceSensorBus();
    timedThrough("I2C");
  }
  if (ota::exclusive() || measurementsPaused()) compassusb::stop();
  else {
    compassusb::poll(S.headingOffset, S.compassInverted);
    ui::refreshCompass();
  }

  // Вращение при калибровке не должно добавлять шаги или имитировать ходьбу.
  static bool wasCalibrating = false;
  const bool calibrating = compassusb::calibrating();
  if (wasCalibrating != calibrating) {
    N.rest.reset(P.stepDet.count());
    g_parkedWalk=0;
    g_campMotion.reset();
    g_cadence.sampled();
    P.stepDet.resume();
    g_altitudeAccelSeen = false;
    g_altitudeQuietSamples = 0;
    P.altitudeQuietSleep = false;
    wasCalibrating = calibrating;
  }
  // Only an eligible quiet light sleep can stretch the usual 25 Hz poll.
  // Expire the idle history on a pause, even if a new hike follows quickly.
  if (measurementsPaused() || H.phase!=hike::ACTIVE || !P.recording) {
    g_campMotion.reset();
    g_cadence.sampled();
    g_parkSampleUs=0;
  }
  ms=millis();
  g_loopTiming.finish(ms,"FRONT");
  if (!calibrating && !measurementsPaused() && ms - g_lastAccelMs >= accelIntervalMs()) {
    if (ms-g_lastAccelMs>5000) N.rest.reset(P.stepDet.count());
    g_lastAccelMs = ms;
    float ax,ay,az;
    if (sensors::readAccel(ax,ay,az)) {
      const bool parked = g_parkSampleUs && g_parkedWalk==1;
      if (g_parkSampleUs) {
        const uint64_t nowUs=esp_rtc_get_time_us();
        if (nowUs>g_parkSampleUs) {
          const uint64_t elapsed=(nowUs-g_parkSampleUs)/1000;
          const uint32_t gap=elapsed>UINT32_MAX ? UINT32_MAX : uint32_t(elapsed);
          if (sensors::accel72().ready()) g_campMotion.resume(g_parkedMotion,gap);
          if (gap>g_maxParkGapMs) g_maxParkGapMs=gap;
        }
        g_parkSampleUs=0;
      }
      const bool step=H.phase==hike::ACTIVE && P.stepDet.feed(ax,ay,az,ms);
      g_campStats.sampled(g_cadence.period);
      g_campMotion.sample(ms,ax,ay,az,step || P.stepDet.recentPeak(ms),g_cadence.planned);
      // Resume only from a short scheduled radio nap with matching axes.
      if (parked && g_campMotion.park().stillMs) N.rest.reset(P.stepDet.count(),true);
      if (P.altitudeEnabled && H.phase == hike::ACTIVE) observeAltitudeMotion(ax, ay, az, ms);
      // Диагностика реальной ходьбы: амплитуда и число отсчётов, доступные в журнале телефона.
      static float lo = 10000, hi = 0;
      static uint32_t samples = 0, at = 0;
      const float mag2 = ax * ax + ay * ay + az * az;
      lo = fminf(lo, mag2);
      hi = fmaxf(hi, mag2);
      samples++;
      // Aggregate the same samples for one minute. Step detection still runs per sample.
      if (ms - at >= 60000) {
        LOGD(M_SENS, "ACC n=%lu g=%.3f..%.3f steps=%lu", (unsigned long)samples, sqrtf(lo), sqrtf(hi),
             (unsigned long)P.stepDet.count());
        lo = 10000; hi = 0; samples = 0; at = ms;
      }
    }
    else {
      N.rest.reset(P.stepDet.count());
      g_campMotion.reset();
      g_parkSampleUs=0;
      g_altitudeAccelSeen = false;
      g_altitudeQuietSamples = 0;
      P.altitudeQuietSleep = false;
      if (sensors::presence().mpu) dlog::counters().accelFail++;
    }
    g_cadence.sampled();
  }

  if(!ota::exclusive() && !measurementsPaused())gps::poll();

  const uint32_t elapsedMs = ms - g_lastSecondMs;
  if (elapsedMs >= 1000) {
    g_lastSecondMs = ms;
    if (!ota::exclusive()) {
      const uint32_t started=millis();
      g_loopTiming.finish(started,"SENSE");
      secondTick(elapsedMs);
      timedThrough("TICK");
      if (H.phase==hike::ACTIVE && P.recording && P.power.state()==logic::CAMP &&
          !sdFault() && sensors::accel72().ready())
        g_campMotion.serviced(millis()-started);
    }
  }

  uint8_t cmd[247];
  size_t len;
  timedThrough("SENSE");
  while (radio::popCommand(cmd, len)) handleCommand(cmd, len);
  timedThrough("CMD");
  discardStaleTransfers();
  if(!ota::exclusive()) {
    pumpSync();
    timedThrough("SYNC");
    if (elapsedMs >= 1000 && H.phase == hike::ACTIVE && g_storageReady && !g_sync.active &&
        !g_archive.active() && clockx::uptimeS() - g_reserveCheckS >= 60) {
      g_reserveCheckS = clockx::uptimeS();
      guardedboot::mark(startguard::Phase::Reserve);
      if (storage::sdOk() && storage::archivePressure() == 2 && !storage::ensureArchiveReserve())
        LOGW(M_SD,"Мало места на SD, нет подтверждённых копий для очистки");
      guardedboot::mark(startguard::Phase::Clear);
    }
  }
  serviceLogRotation();
  timedThrough("CARD");
  radio::poll();
  timedThrough("BLE");
  console();
  timedThrough("USB");

  const auto sleep = sleepAction(millis());
  // A transient shunt configuration failure is not a permanent failure
  // of the GPIO/timer wake path. Stay at 25 Hz until normal mode is
  // restored and several fresh measurements have been possible.
  static campsleep::AwakeTimer inaCooldown;
  static bool restoringIna=false, warnedInaCamp=false;
  constexpr uint32_t InaRetryMs=30000;
  const bool waitIna=inaCooldown.active(millis()) || restoringIna;
  const auto action=waitIna && (sleep==campsleep::Action::Light || sleep==campsleep::Action::WalkLight ||
      sleep==campsleep::Action::ParkRadio) ? campsleep::Action::Awake : sleep;
  g_cadence.select(action,g_campMotion);
  if (action == campsleep::Action::Light || action == campsleep::Action::WalkLight) {
    if (!sensors::campAveraging(true)) {
      ++g_campStats.failures;
      inaCooldown.extend(millis(),InaRetryMs);
      g_cadence.sampled();
      if (!warnedInaCamp) LOGW(M_PWR,"INA219 camp averaging failed");
      warnedInaCamp=true;
    } else {
      warnedInaCamp=false;
      if (shortNap(action==campsleep::Action::WalkLight)) return;
    }
    if (g_lightFailed) g_cadence.sampled();
  } else {
    const bool restored=sensors::campAveraging(false);
    if (!restored && !restoringIna && !g_lightFailed) {
      ++g_campStats.failures;
      LOGW(M_PWR,"INA219 normal mode failed");
    }
    if (restored && restoringIna) inaCooldown.extend(millis(),InaRetryMs);
    restoringIna=!restored;
    if (restored && action == campsleep::Action::ParkRadio) goToSleep(0,true);
    if (action == campsleep::Action::Deep) goToSleep();
  }
  delay(action==campsleep::Action::Awake ? backgroundWaitMs() : 2);
}
