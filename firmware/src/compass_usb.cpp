#include "compass_usb.h"
#include <Arduino.h>
#include <Preferences.h>
#include <Wire.h>
#include "qmc5883p.h"
#include "sensors.h"

namespace compassusb {
namespace {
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
compass::Calibration cal;
uint32_t polledAt, reportedAt;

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

void save(uint32_t now) {
  compass::Calibration candidate;
  const auto result = session.candidate(now, candidate);
  if (result != qmc::Check::Ready) {
    Serial.printf("COMPASS %s\n", hint(result));
    return;
  }
  Preferences prefs;
  const bool saved = prefs.begin("compass", false) && qmc::save(prefs, candidate);
  prefs.end();
  if (!saved) {
    Serial.println("COMPASS SAVE_ERROR — прежняя калибровка сохранена");
    return;
  }
  cal = candidate;
  Serial.printf("COMPASS SAVED n=%lu field=%.0f\n", (unsigned long)session.samples(), cal.field);
  session.begin(qmc::Mode::Preview, millis());
  reportedAt = millis() - 1000;
}

void start(bool calibration) {
  if (!detected()) {
    Serial.println("COMPASS NO_QMC5883P — нужен адрес 0x2C и ID 0x80");
    return;
  }
  if (calibration && !sensors::presence().mpu) {
    Serial.println("COMPASS NO_ACCEL — проверь diag");
    return;
  }
  if (session.calibrating()) { progress(millis()); return; }
  if (!session.active()) {
    const auto result = qmc::start(bus);
    if (result != qmc::Result::Ok) {
      Serial.printf("COMPASS %s\n", result == qmc::Result::WrongId ? "WRONG_ID" :
                    (result == qmc::Result::Io ? "I2C_ERROR" : "CONFIG_ERROR"));
      return;
    }
  }
  polledAt = millis();
  reportedAt = polledAt - 1000;
  session.begin(calibration ? qmc::Mode::Calibration : qmc::Mode::Preview, polledAt);
  Serial.printf("COMPASS QMC5883P addr=0x2C id=0x80 cal=%d\n", compass::valid(cal));
  Serial.println(calibration ?
      "COMPASS CAL — 20–180 с, вращай по трём осям, затем положи горизонтально. compass save / compass cancel" :
      "COMPASS LIVE — 20 с, для калибровки введи compass cal");
}
}

void begin() {
  if (!detected() || active()) return;
  qmc::standby(bus);
  Preferences prefs;
  // Opening the empty namespace on first boot avoids a spurious NOT_FOUND.
  if (prefs.begin("compass", false)) {
    qmc::load(prefs, cal);
    prefs.end();
  }
}

bool active() { return session.active(); }
bool calibrating() { return session.calibrating(); }
float heading() { return session.angle(millis()); }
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
  if (!active()) return;
  session.stop();
  if (!qmc::standby(bus)) Serial.println("COMPASS STANDBY_ERROR");
}

bool command(const char* line, bool paused) {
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
  if (!active()) return;
  const uint32_t now = millis();
  if (session.expired(now) || !detected()) {
    Serial.println(!detected() ? "COMPASS LOST" : calibrating() ? "COMPASS CAL TIMEOUT" : "COMPASS END");
    stop();
    return;
  }
  if (now - polledAt < 40) return;
  polledAt = now;
  float m[3], g[3];
  const auto result = qmc::read(bus, m);
  if (result != qmc::Result::Ok) {
    if (result != qmc::Result::Waiting) session.invalidate();
    if (session.stalled(now)) {
      Serial.printf("COMPASS %s\n", result == qmc::Result::Io ? "I2C_ERROR" :
          result == qmc::Result::Overflow ? "OVERFLOW" : result == qmc::Result::Invalid ? "INVALID" : "NO_DATA");
      stop();
    }
    return;
  }
  const bool accel = sensors::readAccel(g[0],g[1],g[2]);
  session.add(now, m, accel ? g : nullptr, cal, offset, inverted);
  if (now - reportedAt < 1000) return;
  reportedAt = now;
  if (calibrating()) { progress(now); return; }
  const float angle = session.angle(now);
  Serial.printf("COMPASS X=%.0f Y=%.0f Z=%.0f ", m[0], m[1], m[2]);
  if (isfinite(angle)) Serial.printf("angle=%.1f deg\n", angle);
  else Serial.println(!compass::valid(cal) ? "UNCAL" : !accel ? "NO_ACCEL" :
                      !session.level() ? "LEVEL" : "FIELD");
}
}
