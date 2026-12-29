#pragma once
#include "Preferences.h"
#include "setting_store.h"
#include "app.h"
#include "hike_target.h"
#include <cstdio>
#include <cmath>

using std::isfinite;
Settings S;
Persist P;
Snapshot N;
hike::State H;
Preferences g_prefs;
hike::TargetRecord g_pendingTarget,g_activeTarget;
namespace sensors {
float pressure=0;
int16_t temperature=0;
void setSeaLevel(float hpa) { pressure=hpa; }
void setTemperatureOffset(int16_t value) { temperature=value; }
}
namespace dlog {
bool verbose=true;
void setDebug(bool enabled) { verbose=enabled; }
}
#include "load.inc"

void reboot() {
  S=Settings{};
  g_prefs.restart();
  loadSettings();
  assert(g_prefs.writes.empty());
}
