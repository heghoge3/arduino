// The receiver's UART can hold an old, perfectly valid pair during a slow SD operation.
#include <Arduino.h>
#include "gps.h"
#include <stdio.h>
#include <string>

uint32_t ms;
uint32_t millis() { return ms; }
void pinMode(int, int) {}
void digitalWrite(int, int) {}

static std::string sentence(const std::string &body) {
  char line[160];
  assert(nmea::buildCommand(body.c_str(), line, sizeof(line)));
  return line;
}

static std::string sample(const std::string &time) {
  return sentence("GNRMC," + time + ".00,A,5000.0000,N,02000.0000,E,2.4,90,210926,,,A")
       + sentence("GNGGA," + time + ".00,5000.0000,N,02000.0000,E,1,08,1.0,12,M,0,M,,");
}

static void feed(const std::string &data) {
  Serial1.input = data;
  Serial1.cursor = 0;
  gps::poll();
  assert(Serial1.cursor == data.size());
}

static void run(uint32_t start) {
  ms = start;
  gps::begin();
  gps::power(true);
  feed(sample("080001"));
  assert(gps::takeNewFix() && gps::fixFresh());
  const auto pending = sample("080002");
  ms += 9000;
  feed(pending);
  assert(!gps::takeNewFix() && !gps::fixFresh());
  assert(!gps::alive());

  // A new signal immediately after the gap must get through.
  ms += 100;
  feed(sample("080010"));
  assert(gps::takeNewFix() && gps::fixFresh() && gps::parser().qualityFresh(ms));
  ms += nmea::FIX_LIFETIME_MS - 1;
  feed(sample("080012"));
  assert(gps::takeNewFix() && gps::fixFresh());

  // No stitching an RMC prefix received before a stall to its remainder
  // received afterwards, even when the UART was empty during recovery.
  const auto partial = sample("080013");
  ms += 10;
  feed(partial.substr(0, 20));
  ms += nmea::FIX_LIFETIME_MS;
  feed("");
  ms += 1;
  feed(partial.substr(20));
  assert(!gps::takeNewFix() && !gps::fixFresh());
  ms += 1000;
  feed(sample("080017"));
  assert(gps::takeNewFix() && gps::fixFresh());

  // A silent receiver is different: we have kept checking the port.
  for (int i = 0; i < 80; ++i) {
    ms += 100;
    feed("");
  }
  feed(sample("080025"));
  assert(gps::takeNewFix() && gps::fixFresh());
  gps::power(false);
  ms += 300000;
  gps::power(true);
  ms += 800;
  feed(sample("080525"));
  assert(gps::takeNewFix() && gps::fixFresh());
  gps::power(false);
}

int main() {
  run(0);
  run(UINT32_MAX-4000);
  run(UINT32_MAX-12600);
  puts("UART gap, partial RMC, recovery, empty polls, restarts, millis wrap OK");
}
