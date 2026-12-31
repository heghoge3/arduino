#pragma once
#include <Arduino.h>
#include "SD.h"
#include "storage.h"
#include "hike_files.h"
#include <cassert>
#include <cstdio>
#include <cmath>

namespace {
constexpr uint32_t hikeId=1790000000;
char csv[40], track[40], marksCsv[40], markFile[40];
proto::Point point(unsigned n) {
  proto::Point p{};
  p.time=hikeId+n;
  p.steps=n;
  return p;
}

void setup(bool altitude) {
  SD=FakeSD{};
  hikefiles::pathsForHike(hikeId,csv,track,marksCsv,markFile);
  if (altitude) hikefiles::altitudeTrackPath(hikeId,track);
  SD.data[track].clear();
  SD.data[markFile].clear();
  assert(storage::begin());
  storage::openHike(hikeId);
  assert(storage::altitudeTrack()==altitude);
}

}
