#pragma once
#include "config.h"
#include "schedule_fixture.h"
namespace {
SyncJob g_sync, g_syncWait[3];
uint32_t g_lastAccelMs=0,g_lastSecondMs=0;
bool held=false, paused=false, off=false, archive=false, updating=false;
unsigned pressOnIo=0;
bool inputsReleased() { return !held && (!pressOnIo || ioCalls<pressOnIo); }
bool measurementsPaused() { return paused; }
struct { bool busy() const { return off; } } g_sliderOff;
struct {
  bool active() const { return archive; }
  bool belongsTo(uint32_t) const { return true; }
  void cancel() { archive=false; }
} g_archive;
namespace ota { bool exclusive() { return updating; } }
namespace radio {
uint32_t epoch=42;
bool connected=true;
uint32_t clientEpoch() { return epoch; }
bool secured() { return connected; }
}
#include "rotation.inc"
SyncJob page(uint32_t after) {
  SyncJob j;
  j.what=proto::CMD_SYNC_LOG;
  j.idx=dlog::syncStart(after);
  j.end=dlog::syncEnd();
  j.epoch=radio::epoch;
  j.active=true;
  return j;
}
unsigned step(unsigned accelAge=0,unsigned tickAge=0) {
  awakeUs+=42000;
  g_lastAccelMs=millis()-accelAge;
  g_lastSecondMs=millis()-tickAge;
  ioCalls=0;
  serviceLogRotation();
  return ioCalls;
}
}
