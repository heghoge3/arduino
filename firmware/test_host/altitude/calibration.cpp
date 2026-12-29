// Use the actual command handler, settings validation and calibration function
// with an injected BME reading. No connected device or files required.
#include "sensors.h"
#include "config.h"
#include "setting_store.h"
#include "../settings/Preferences.h"
#include "proto.h"
#include <cassert>
#include <cmath>
#include <cstdio>
#include <initializer_list>
using std::isfinite;

struct Settings { float seaLevelHpa; bool baroCalibrated; } S;
struct Snapshot { sensors::Env env; } N;
Preferences g_prefs;
bool paused;
unsigned saves, reads;
bool measurementsPaused() { return paused; }
void updatePressureTrend() { ++saves; }
namespace sensors {
float g_seaLevel;
Env next;
Env readEnv() { ++reads; return next; }
void setSeaLevel(float value) { g_seaLevel=value; }
float seaLevel() { return g_seaLevel; }
#include "calibrate.inc"
}  // namespace sensors

#include "altitude.inc"
uint8_t command(int16_t dm) {
  struct { int16_t altDm; } c{dm};
  uint8_t res = proto::ACK_OK;
  switch (proto::CMD_CALIB_ALT) {
#include "command.inc"
    default: assert(false);
  }
  return res;
}
void load() {
#include "load.inc"
}

int main() {
  using namespace sensors;
  g_seaLevel = 1001;
  S = {1001, false};
  N.env.altBaro = 824;
  next = {false, NAN, NAN, NAN, NAN, NAN, NAN};
  const auto missing = command(1230);
  std::printf("Missing sensor: ack=%u saves=%u calibrated=%d\n", missing, saves, S.baroCalibrated);
  std::fflush(stdout);
  assert(missing == proto::ACK_BUSY && saves == 0 && !S.baroCalibrated);
  assert(S.seaLevelHpa == 1001 && g_seaLevel == 1001 && N.env.altBaro == 824);
  next.ok = true;
  for (float bad : {NAN, INFINITY, -INFINITY, 0.f, 299.f, 1101.f}) {
    next.pressHpa = bad;
    assert(command(10) == proto::ACK_BUSY && !S.baroCalibrated && !saves);
    assert(g_seaLevel == 1001 && S.seaLevelHpa == 1001 && N.env.altBaro == 824);
  }
  next.pressHpa = 972;
  paused = true;
  const auto previous = reads;
  assert(command(320) == proto::ACK_BUSY && !saves && reads == previous);
  paused = false;
  unsigned checked = 0;
  for (int dm : {-32768, -1000, 0, 1234, 32767}) {
    for (float hpa : {300.f, 822.f, 1013.25f, 1100.f}) {
      next.pressHpa = hpa;
      assert(command(dm) == proto::ACK_OK && S.baroCalibrated && saves == ++checked);
      assert(g_seaLevel == S.seaLevelHpa && isfinite(g_seaLevel) && g_seaLevel > 0);
      assert(std::abs(44330.0*(1.0-std::pow(hpa/g_seaLevel,1.0/5.255))-dm/10.) < 0.02);
      assert(N.env.altBaro == dm / 10.0f && N.env.pressHpa == hpa);
    }
  }
  next.ok = false;
  const float last = g_seaLevel;
  assert(command(560) == proto::ACK_BUSY && S.baroCalibrated && saves == checked);
  assert(g_seaLevel == last && S.seaLevelHpa == last);
  for (float bad : {NAN, INFINITY, -INFINITY, 0.f, -1.f}) {
    g_prefs.putFloat("sl",bad);
    load();
    assert(S.seaLevelHpa == DEF_SEA_LEVEL_HPA && !S.baroCalibrated);
  }
  g_prefs.putFloat("sl",last);
  load();
  assert(S.seaLevelHpa == last && S.baroCalibrated);
  std::puts("PASS: missing, invalid and paused, 20 valid calibrations and persisted settings");
}
