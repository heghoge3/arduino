#include "gps.h"

#include <Arduino.h>
#include <math.h>

#include "clock.h"
#include "pins.h"

namespace gps {

namespace {

nmea::Parser g_parser;
bool g_on = false;
bool g_newFix = false;
uint32_t g_lastFixCount = 0;
nmea::FixWindow g_fixWindow;
bool g_echo = false;
uint32_t g_lastSentenceMs = 0;
uint32_t g_onSinceMs = 0;
#ifndef FAKE_SENSORS
uint32_t g_lastPollMs = 0;
#endif

void resetReception() {
  g_parser.resetForPowerCycle();
  g_fixWindow.reset();
  g_newFix = false;
  g_lastFixCount = 0;
}

#ifdef FAKE_SENSORS
// Two minutes of spoofing at the end of each ten-minute simulated walk.
uint32_t g_fakeLastMs = 0;
double g_fakeLat = 60.1580, g_fakeLon = 30.5150;
float g_fakeHeading = 40;
bool g_fakeAnchored = false;

void fakeTick() {
  uint32_t ms = millis();
  if (ms - g_fakeLastMs < 1000) return;
  g_fakeLastMs = ms;
  if (ms - g_onSinceMs < 4000) return;  // «горячий старт»
  // Keep the 1.2 m step at the poles and across the date line. Rotate the
  // local up vector towards the requested direction, then recover lat/lon.
  constexpr double rad = PI / 180.0, step = 1.2 / 6371000.0;
  g_fakeHeading = fmod(g_fakeHeading + random(-100, 101) * 0.08 + 360.0, 360.0);
  const double phi = g_fakeLat * rad, bearing = g_fakeHeading * rad;
  const double north = sin(step) * cos(bearing), east = sin(step) * sin(bearing);
  const double horizontal = cos(step) * cos(phi) - north * sin(phi);
  const double vertical = cos(step) * sin(phi) + north * cos(phi);
  g_fakeLat = atan2(vertical, hypot(horizontal, east)) / rad;
  g_fakeLon = fmod(g_fakeLon + atan2(east, horizontal) / rad + 540.0, 360.0) - 180.0;

  bool spoof = (ms / 1000) % 600 >= 480;  // последние 2 мин каждых 10 мин
  double lat = spoof ? 60.0346 : g_fakeLat;
  double lon = spoof ? 30.5693 : g_fakeLon;
  uint32_t t = clockx::now();
  char body[120], line[140];
  // Round before splitting degrees from minutes; 59.99996' carries to 00.0000'.
  const unsigned latUnits = lround(fabs(lat) * 600000);
  const unsigned lonUnits = lround(fabs(lon) * 600000);
  char coords[40];
  snprintf(coords, sizeof(coords), "%02u%02u.%04u,%c,%03u%02u.%04u,%c",
           latUnits / 600000, latUnits / 10000 % 60, latUnits % 10000, lat < 0 ? 'S' : 'N',
           lonUnits / 600000, lonUnits / 10000 % 60, lonUnits % 10000, lon < 0 ? 'W' : 'E');
  const unsigned sod = t % 86400;
  // Дата для RMC из Unix-времени
  long z = t / 86400 + 719468, era = z / 146097;
  unsigned doe = z - era * 146097, yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
  unsigned doy = doe - (365 * yoe + yoe / 4 - yoe / 100), mp = (5 * doy + 2) / 153;
  unsigned day = doy - (153 * mp + 2) / 5 + 1, mon = mp < 10 ? mp + 3 : mp - 9;
  int year = yoe + era * 400 + (mon <= 2);

  const unsigned course = lround(g_fakeHeading * 10) % 3600;
  snprintf(body, sizeof(body), "GNRMC,%02u%02u%02u.000,A,%s,2.3,%u.%u,%02u%02u%02d,,,A",
           sod / 3600, (sod / 60) % 60, sod % 60, coords, course / 10, course % 10, day, mon, year % 100);
  nmea::buildCommand(body, line, sizeof(line));
  g_parser.parseLine(line,ms);
  snprintf(body, sizeof(body), "GNGGA,%02u%02u%02u.000,%s,1,%02d,%.1f,%.1f,M,15.0,M,,",
           sod / 3600, (sod / 60) % 60, sod % 60, coords, 6, spoof ? 0.7 : 1.1, spoof ? 12.0 : 70.0);
  nmea::buildCommand(body, line, sizeof(line));
  g_parser.parseLine(line,ms);
  // Спутники: при подмене — подозрительно одинаковый сигнал
  snprintf(body, sizeof(body), "GPGSA,A,3,03,06,09,12,15,18,,,,,,,1.6,%.1f,1.3,1", spoof ? 0.7 : 1.1);
  nmea::buildCommand(body, line, sizeof(line));
  g_parser.parseLine(line,ms);
  // Два сообщения GSV: 6 спутников, как в GGA/GSA (проверке SNR нужно ≥5)
  if (spoof) snprintf(body, sizeof(body), "GPGSV,2,1,06,03,40,100,41,06,40,100,42,09,40,100,41,12,40,100,42,0");
  else snprintf(body, sizeof(body), "GPGSV,2,1,06,03,40,100,23,06,40,100,38,09,40,100,31,12,40,100,44,0");
  nmea::buildCommand(body, line, sizeof(line));
  g_parser.parseLine(line,ms);
  if (spoof) snprintf(body, sizeof(body), "GPGSV,2,2,06,15,40,100,41,18,40,100,42,0");
  else snprintf(body, sizeof(body), "GPGSV,2,2,06,15,40,100,27,18,40,100,35,0");
  nmea::buildCommand(body, line, sizeof(line));
  g_parser.parseLine(line,ms);
  g_lastSentenceMs = ms;
}
#endif

}  // namespace

void begin() {
  pinMode(PIN_GPS_EN, OUTPUT);
  digitalWrite(PIN_GPS_EN, HIGH);  // выкл
  pinMode(PIN_GPS_RX, INPUT);
  pinMode(PIN_GPS_TX, INPUT);
  g_on = false;
  g_parser.reset();
}

void power(bool on) {
  if (on == g_on) return;
  g_on = on;
  if (on) {
    digitalWrite(PIN_GPS_EN, LOW);
    // 9600 бод ≈ 1 КБ/с: стандартных 256 байт хватает на ~0,25 с. Запись на SD или выгрузка по BLE
    // иногда держат цикл дольше — без запаса теряются предложения NMEA
    Serial1.setRxBufferSize(2048);
    Serial1.begin(9600, SERIAL_8N1, PIN_GPS_RX, PIN_GPS_TX);
    g_onSinceMs = millis();
#ifndef FAKE_SENSORS
    g_lastPollMs = g_onSinceMs;
#endif
  } else {
    Serial1.end();
    // Иначе модуль паразитно питается через TX/RX (ТЗ, раздел 2)
    pinMode(PIN_GPS_RX, INPUT);
    pinMode(PIN_GPS_TX, INPUT);
    digitalWrite(PIN_GPS_EN, HIGH);
    resetReception();
  }
}

bool isOn() { return g_on; }

#ifdef FAKE_SENSORS
bool fakeAnchor(double lat, double lon) {
  if (g_fakeAnchored || !isfinite(lat) || !isfinite(lon) ||
      fabs(lat) > 90 || fabs(lon) > 180) return false;
  g_fakeAnchored = true;
  g_fakeLat = lat;
  g_fakeLon = lon;
  return true;
}
#endif

void poll() {
  if (!g_on) return;
#ifdef FAKE_SENSORS
  fakeTick();
#else
  // A stall (e.g. a long SD write) can leave a complete but expired
  // position in the RX queue. UART bytes carry no reception timestamp.
  // Drop only the ambiguous batch, including any unfinished sentence.
  const uint32_t now = millis();
  const bool stalled = now - g_lastPollMs >= nmea::FIX_LIFETIME_MS;
  if (stalled) resetReception();
  // HardwareSerial::read(buffer, size) is nonblocking on this ESP32 core.
  // Limit work to the queued bytes, and never retry a zero-length read.
  uint8_t bytes[64];
  size_t remaining = Serial1.available();
  while (remaining > 0) {
    const size_t count = Serial1.read(bytes, remaining < sizeof(bytes) ? remaining : sizeof(bytes));
    if (!count) break;
    remaining -= count;
    for (size_t i = 0; i < count; ++i) {
      const char c = static_cast<char>(bytes[i]);
      if (g_echo) Serial.write(c);
      if (!stalled && g_parser.feed(c, now)) g_lastSentenceMs = now;
    }
  }
  // If the driver returned zero with bytes pending, they still belong
  // to this batch on retry. Do not silently renew their timestamp.
  if (!remaining) g_lastPollMs = now;
#endif
  // Новый фикс — по RMC с достоверной позицией (раз в секунду)
  if (g_parser.validFixes() != g_lastFixCount) {
    g_lastFixCount = g_parser.validFixes();
    g_newFix = true;
  }
}

const nmea::Parser& parser() { return g_parser; }

bool takeNewFix() {
  bool v = g_newFix;
  g_newFix = false;
  return v && g_fixWindow.take(g_parser, millis());
}

bool fixFresh() { return g_on && g_fixWindow.fresh(g_parser, millis()); }

bool alive() { return g_on && millis() - g_lastSentenceMs < 3000; }

uint32_t onSeconds() { return g_on ? (millis() - g_onSinceMs) / 1000 : 0; }

void sendCommand(const char* body) {
  char line[96];
  if (!g_on) return;
  size_t n = nmea::buildCommand(body, line, sizeof(line));
  if (n) Serial1.write(reinterpret_cast<const uint8_t*>(line), n);
}

void setEcho(bool on) { g_echo = on; }

}  // namespace gps
