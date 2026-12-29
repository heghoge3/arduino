#include "compass_usb.h"
#include <Arduino.h>
#include <Preferences.h>
#include <nvs.h>
#include <Wire.h>
#include "qmc5883p.h"
#include "sensors.h"
#include "body_navigation.h"

namespace compassusb {
namespace {
// Preferences::isKey cannot distinguish an absent selector from an I/O
// failure. Only NOT_FOUND denotes the legacy single-slot calibration.
struct CalibrationStore : Preferences {
  uint8_t activeSlot() const {
    uint8_t value=0xff;
    const auto rc=nvs_get_u8(_handle,"active",&value);
    if (rc==ESP_ERR_NVS_NOT_FOUND) return 0;
    return rc==ESP_OK && (value==1 || value==2) ? value:0xff;
  }
};

struct Bus {
  bool read(uint8_t reg, uint8_t* dst, uint8_t count) {
    Wire.beginTransmission(qmc::Address);
    Wire.write(reg);
    if (Wire.endTransmission(false) || Wire.requestFrom(qmc::Address, count) != count)
      return false;
    for (unsigned i = 0; i < count; ++i) {
      const int value = Wire.read();
      if (value < 0) return false;
      dst[i] = uint8_t(value);
    }
    return true;
  }
  bool write(uint8_t reg, uint8_t value) {
    Wire.beginTransmission(qmc::Address);
    Wire.write(reg);
    Wire.write(value);
    return Wire.endTransmission() == 0;
  }
} bus;
qmc::Session session;
navigation::BearingFilter navFilter;
float sampledOffset;
bool sampledInverted;
compass::Calibration cal;
uint32_t polledAt, reportedAt, lastAccelAt;
bool failedRead=false;
void backOff() {
  // Start the delay after the blocking transfer, not before a 50 ms timeout.
  polledAt=millis();
  failedRead=true;
}
using compasspage::State;
bool local = false, haveSample = false, haveAccel = false;
bool savedOnPage = false, saveError = false;
State inactiveState = State::Stopped;

// A failed stop is not proof that the QMC left 50 Hz mode. Retry on
// existing wakeups only, with bounded bus traffic during a long fault.
uint32_t standbyAt, standbyDelay;
void deferStandby() {
  sensors::compassStandbyPending=true;
  standbyAt=millis();
  standbyDelay=!standbyDelay ? 250 : standbyDelay==250 ? 1000 :
               standbyDelay==1000 ? 5000 : 30000;
}
void standby() {
  if (qmc::standby(bus)) {
    sensors::compassStandbyPending=false;
    standbyDelay=0;
  } else {
    if (!standbyDelay) Serial.println("COMPASS STANDBY_ERROR");
    deferStandby();
  }
}
void retryStandby() {
#ifndef FAKE_SENSORS
  if (sensors::compassStandbyPending && millis()-standbyAt>=standbyDelay)
    standby();  // Always rechecks the ID before any write.
#endif
}

bool detected() {
#ifdef FAKE_SENSORS
  return false;
#else
  const auto& p = sensors::presence();
  return p.compass && p.compassAddr == qmc::Address;
#endif
}

const char* hint(qmc::Check result) {
  switch (result) {
    case qmc::Check::Ready: return "READY — введи compass save";
    case qmc::Check::More: return "MORE — вращай по трём осям";
    case qmc::Check::Rotate: return "ROTATE — нужен больший размах по всем осям";
    case qmc::Check::Level: return "LEVEL — положи плату горизонтально и подожди секунду";
    case qmc::Check::Field: return "FIELD — проверь помехи, повтори вдали от металла";
    case qmc::Check::Stale: return "STALE — нет свежего замера";
    case qmc::Check::Timeout: return "TIMEOUT";
    default: return "IDLE — сначала compass cal";
  }
}

void progress(uint32_t now) {
  compass::Calibration tmp;
  const uint8_t axes = session.axes();
  Serial.printf("COMPASS CAL t=%lus n=%lu axes=%c%c%c %s\n",
      (unsigned long)(session.elapsed(now)/1000), (unsigned long)session.samples(),
      axes&1 ? 'X':'-', axes&2 ? 'Y':'-', axes&4 ? 'Z':'-', hint(session.candidate(now, tmp)));
}

bool save(uint32_t now) {
  compass::Calibration candidate;
  const auto result = session.candidate(now, candidate);
  if (result != qmc::Check::Ready) {
    Serial.printf("COMPASS %s\n", hint(result));
    return false;
  }
  CalibrationStore prefs;
  const bool saved = prefs.begin("compass", false) && qmc::save(prefs, candidate);
  prefs.end();
  saveError = !saved;
  if (!saved) {
    Serial.println("COMPASS SAVE_ERROR — запись не подтверждена, повтори compass save");
    return false;
  }
  cal = candidate;
  Serial.printf("COMPASS SAVED n=%lu field=%.0f\n", (unsigned long)session.samples(), cal.field);
  savedOnPage = local;
  haveSample = false;
  session.begin(local ? qmc::Mode::Display : qmc::Mode::Preview, millis());
  reportedAt = millis() - 1000;
  return true;
}

void loadCalibration() {
  CalibrationStore prefs;
  // Opening the empty namespace on first boot avoids a spurious NOT_FOUND.
  if (prefs.begin("compass", false)) {
    qmc::load(prefs, cal);
    prefs.end();
  }
}

void start(bool calibration, bool onPage = false) {
  if (!detected()) {
    inactiveState = State::Missing;
    Serial.println("COMPASS NO_QMC5883P — нужен адрес 0x2C и ID 0x80");
    return;
  }
  if ((calibration || onPage) && !sensors::presence().mpu) {
    inactiveState = State::NoAccel;
    Serial.println("COMPASS NO_ACCEL — проверь diag");
    return;
  }
  if (session.calibrating()) { progress(millis()); return; }
  if (!session.active()) {
    // A transient NVS error at boot need not force a new calibration.
    if (!compass::valid(cal)) loadCalibration();
    const auto result = qmc::start(bus);
    if (result != qmc::Result::Ok) {
      // start() tried to stop after a partial configuration. Verify
      // again later in case power was enabled just as the bus failed.
      if (result==qmc::Result::Config) deferStandby();
      inactiveState = State::Failed;
      Serial.printf("COMPASS %s\n", result == qmc::Result::WrongId ? "WRONG_ID" :
                    (result == qmc::Result::Io ? "I2C_ERROR" : "CONFIG_ERROR"));
      return;
    }
  }
  sensors::compassStandbyPending=false;
  standbyDelay=0;
  navFilter.reset();
  local = onPage;
  savedOnPage = saveError = haveSample = haveAccel = false;
  inactiveState = State::Stopped;
  failedRead=false;
  polledAt = lastAccelAt = millis();
  reportedAt = polledAt - 1000;
  session.begin(calibration ? qmc::Mode::Calibration :
                local ? qmc::Mode::Display : qmc::Mode::Preview, polledAt);
  if (local) return;
  Serial.printf("COMPASS QMC5883P addr=0x2C id=0x80 cal=%d\n", compass::valid(cal));
  Serial.println(calibration ?
      "COMPASS CAL — 20–180 с, вращай по трём осям, затем положи горизонтально. compass save / compass cancel" :
      "COMPASS LIVE — 20 с, для калибровки введи compass cal");
}
}

void begin() {
  if (!detected() || active()) return;
  standby();
  loadCalibration();
}

bool active() { return session.active(); }
bool calibrating() { return session.calibrating(); }
float heading() { return session.angle(millis()); }
float navigationHeading() {
  return local && !calibrating() && isfinite(heading()) ? navFilter.read(millis()) : NAN;
}
uint8_t checkCode() {
  if (!sensors::presence().compass) return 1;
  if (!detected()) return 18;
  if (calibrating()) return 13;
  return compass::valid(cal) ? 0 : 3;
}
void diagnostics() {
  Serial.printf("COMPASS detected=%d addr=0x%02X cal=%d mode=%s\n", detected(),
      sensors::presence().compassAddr, compass::valid(cal),
      calibrating() ? "CAL" : active() ? "LIVE" : "IDLE");
}
void stop() {
  if (!active()) { retryStandby(); return; }
  navFilter.reset();
  session.stop();
  local = false;
  standby();
}

void openPage(bool paused) {
  if (active()) return;
  inactiveState = State::Stopped;
  if (!paused) start(false, true);
}

void closePage() {
  if (local) stop();
}

bool pageCalibrating() { return local && calibrating(); }

compasspage::View pageView(bool paused) {
  compasspage::View v;
  const uint32_t now = millis();
  const float angle = session.angle(now);
  if (paused) v.state = State::Paused;
  else if (!active()) v.state = inactiveState;
  else if (!local) v.state = State::UsbBusy;
  else if (!detected()) v.state = State::Missing;
  else if (calibrating()) {
    compass::Calibration tmp;
    v.state = State::Collecting;
    v.check = session.candidate(now, tmp);
    v.axes = session.axes();
    v.seconds = session.elapsed(now)/1000;
    v.saveError = saveError;
  } else {
    v.saved = savedOnPage && session.elapsed(now) < 2200;
    if (!haveSample || !session.fresh(now)) v.state = State::Waiting;
    else if (!haveAccel) v.state = State::NoAccel;
    else if (!compass::valid(cal)) v.state = State::Uncalibrated;
    else if (isfinite(angle)) {
      v.state = State::Bearing;
      v.degrees = compasspage::roundedBearing(angle);
    } else v.state = session.level() ? State::Field : State::Level;
  }
  return v;
}

Result pageAction(compasspage::Action action, bool paused) {
  using compasspage::Action;
  if (paused || (active() && !local)) return Result::Ignored;
  if (action == Action::Cancel || action == Action::Retry) {
    closePage();
    openPage(false);
    return local && active() ? Result::Done : Result::Failed;
  } else if (action == Action::Start && local && !calibrating()) {
    start(true, true);
    return pageCalibrating() ? Result::Done : Result::Failed;
  } else if (action == Action::Save && pageCalibrating()) {
    // Revalidate the current sample even if READY was displayed.
    return save(millis()) ? Result::Done : Result::Failed;
  }
  return Result::Ignored;
}

bool command(const char* line, bool paused) {
  if (local && (!strcmp(line, "compass") || !strncmp(line, "compass ", 8))) {
    Serial.println("COMPASS LCD_BUSY — выйди со страницы компаса");
    return true;
  }
  if (!strcmp(line,"compass cancel") || !strcmp(line,"compass off")) {
    stop();
    Serial.println("COMPASS STOP");
  } else if (!strcmp(line,"compass") || !strcmp(line,"compass cal") || !strcmp(line,"compass save")) {
    if (paused) Serial.println("COMPASS PAUSED — измерения на паузе");
    else if (!strcmp(line,"compass save")) save(millis());
    else start(!strcmp(line,"compass cal"));
  } else return false;
  return true;
}

void poll(float offset, bool inverted) {
  if (!active()) { retryStandby(); return; }
  const uint32_t now = millis();
  if (session.expired(now) || !detected()) {
    inactiveState = !detected() ? State::Missing : State::Timeout;
    Serial.println(!detected() ? "COMPASS LOST" : calibrating() ? "COMPASS CAL TIMEOUT" : "COMPASS END");
    stop();
    return;
  }
  // A mounting change is a new coordinate frame, not a physical turn.
  // Hide the old bearing even between samples, without losing calibration.
  if (!calibrating() && (sampledOffset!=offset || sampledInverted!=inverted)) {
    sampledOffset=offset;
    sampledInverted=inverted;
    session.invalidate();
    navFilter.reset();
    haveSample=false;
  }

  if (now - polledAt < (failedRead ? 120u : 40u)) return;
  failedRead=false;
  polledAt = now;
  float m[3], g[3];
  const auto result = qmc::read(bus, m);
  if (result != qmc::Result::Ok) {
    if (result != qmc::Result::Waiting) {
      session.invalidate();
      navFilter.reset();
      haveSample = false;
    }
    if (result==qmc::Result::Io) backOff();
    if (session.stalled(millis())) {
      inactiveState = State::Failed;
      Serial.printf("COMPASS %s\n", result == qmc::Result::Io ? "I2C_ERROR" :
          result == qmc::Result::Overflow ? "OVERFLOW" : result == qmc::Result::Invalid ? "INVALID" : "NO_DATA");
      stop();
    }
    return;
  }
  const bool accel = sensors::readAccel(g[0],g[1],g[2]);
  if (accel) lastAccelAt = now;
  else {
    // USB preview can show raw XYZ without an MPU. Calibration needs
    // gravity and suspends normal step counting for its entire lifetime.
    if ((local || calibrating()) && millis() - lastAccelAt >= 1500) {
      inactiveState = State::NoAccel;
      Serial.println("COMPASS NO_ACCEL");
      stop();
      return;
    }
    if (sensors::presence().mpu) backOff();
  }
  session.add(now, m, accel ? g : nullptr, cal, offset, inverted);
  haveSample = true;
  haveAccel = accel;
  if (local && !calibrating()) navFilter.add(session.angle(now),now);
  if (local || now - reportedAt < 1000) return;
  reportedAt = now;
  if (calibrating()) { progress(now); return; }
  const float angle = session.angle(now);
  Serial.printf("COMPASS X=%.0f Y=%.0f Z=%.0f ", m[0], m[1], m[2]);
  if (isfinite(angle)) Serial.printf("angle=%.1f deg\n", angle);
  else Serial.println(!compass::valid(cal) ? "UNCAL" : !accel ? "NO_ACCEL" :
                      !session.level() ? "LEVEL" : "FIELD");
}
}
