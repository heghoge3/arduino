// Count calls to Arduino's UART API, compare against per-byte parsing on every tick.
#include <Arduino.h>
#include "gps.h"
#include <stdio.h>
#include <string>

uint32_t ms, clockReads;
uint32_t millis() { ++clockReads; return ms; }
void pinMode(int, int) {}
void digitalWrite(int, int) {}

static std::string sentence(const std::string &body) {
  char line[160];
  assert(nmea::buildCommand(body.c_str(), line, sizeof(line)));
  return line;
}

static void stream(unsigned interval, unsigned maxRead) {
  Serial1 = Uart{};
  ms = UINT32_MAX-2500;
  gps::begin();
  gps::power(true);
  Serial1.maxRead = maxRead;
  const auto initialSentences = gps::parser().sentences();
  const auto initialErrors = gps::parser().checksumErrors();
  clockReads = 0;
  nmea::Parser reference;
  std::string data;
  for (unsigned s = 0; s < 120; ++s) {
    char field[16];
    snprintf(field,sizeof(field),"08%02u%02u.00",s/60,s%60);
    std::string time(field);
    data += sentence("GNRMC," + time + ",A,5000.0000,N,02000.0000,E,2.4,90,210926,,,A")
          + sentence("GNGGA," + time + ",5000.0000,N,02000.0000,E,1,08,1.0,12,M,0,M,,")
          + sentence("GPGSA,A,3,03,06,09,12,15,18,,,,,,,1.6,0.8,1.3,1")
          + sentence("GPGSV,1,1,04,03,40,100,23,06,40,100,38,09,40,100,31,12,40,100,44,0");
    if (s % 15 == 0) data += "$GNRMC,018822*00\r\n";
    // Schedule one set of messages per second on a 9600-baud 8N1 line.
    for (unsigned start = 0; start < 1000; start += interval) {
      const auto len = interval < 1000-start ? interval : 1000-start;
      const auto n = (start+len) * 960 / 1000;
      const auto end = n < data.size() ? n : data.size();
      ms += len;
      Serial1.cursor = 0;
      const auto begin = start * 960 / 1000;
      Serial1.input = begin < end ? data.substr(begin,end-begin) : "";
      for (char c : Serial1.input) reference.feed(c,ms);
      gps::poll();
      assert(Serial1.cursor == Serial1.input.size());
      const auto &actual = gps::parser();
      assert(actual.validFixes() == reference.validFixes());
      assert(actual.sentences() - initialSentences == reference.sentences());
      assert(actual.checksumErrors() - initialErrors == reference.checksumErrors());
      assert(actual.fix().utc == reference.fix().utc);
      assert(actual.qualityFresh(ms) == reference.qualityFresh(ms));
      assert(actual.satellitesInView(ms) == reference.satellitesInView(ms));
      assert(actual.fixAgeMs(ms) == reference.fixAgeMs(ms));
    }
    assert(gps::takeNewFix() && !gps::takeNewFix());
    data.clear();
  }
  assert(gps::parser().validFixes() == 120);
  assert(gps::parser().checksumErrors() - initialErrors == 8);
  const unsigned calls = Serial1.availableCalls + Serial1.readCalls;
  printf("ms=%u cap=%u uart=%u ready=%u reads=%u clocks=%u fixes=120 checksumErrors=8\n",
         interval,maxRead,calls,Serial1.availableCalls,Serial1.readCalls,clockReads);
  gps::power(false);
}

static void temporaryZeroRead(bool stalled) {
  Serial1 = Uart{};
  ms = 100;
  gps::begin();
  gps::power(true);
  if (stalled) ms += 9000;
  Serial1.input = sentence("GNRMC,080000.00,A,5000.0000,N,02000.0000,E,2.4,90,210926,,,A");
  Serial1.maxRead = 0;
  gps::poll();
  assert(Serial1.readCalls == 1 && !gps::takeNewFix());
  ms += 2;
  Serial1.maxRead = 7;
  gps::poll();
  assert(Serial1.cursor == Serial1.input.size());
  assert(gps::takeNewFix() == !stalled);
  Serial1.input += sentence("GNRMC,080001.00,A,5000.0000,N,02000.0000,E,2.4,90,210926,,,A");
  ms += 1000;
  gps::poll();
  assert(gps::takeNewFix());
  gps::power(false);
}

int main() {
  temporaryZeroRead(false);
  temporaryZeroRead(true);
  for (unsigned step : {2,5,8,10,20,100,250,1000}) stream(step,64);
  for (unsigned cap : {1,7,23}) stream(500,cap);
}
