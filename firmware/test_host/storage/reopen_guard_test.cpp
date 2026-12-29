#include "fixture.h"
namespace {
void check(bool altitude,int fault) {
  setup(altitude);
  assert(storage::appendPoint(point(1),{}));
  if (fault==0) SD.data.erase(track);
  if (fault==1) {
    char second[40];
    if (altitude) hikefiles::pathsForHike(hikeId,csv,second,marksCsv,markFile);
    else hikefiles::altitudeTrackPath(hikeId,second);
    SD.data[second].clear();
  }
  if (fault==2) SD.missOnce=track;
  if (fault==3) SD.data[track].push_back(0);
  const auto original=SD.data;
  storage::openHike(fault==4?0:hikeId);
  if (fault!=4) {
    assert(!storage::verifyClosedCheckpoint());
    assert(!storage::forEachPoint([](const proto::Point&){}));
  }
  assert(!storage::appendPoint(point(2),{}));
  assert(SD.data==original); // No phantom .bin, replacement file or appended bytes.
  if (fault==3) {
    proto::Point p{};
    assert(storage::readPoint(0,p) && p.steps==1);
  }
  if (fault==2) {
    storage::openHike(hikeId);
    assert(storage::verifyClosedCheckpoint());
    assert(storage::appendPoint(point(2),{}));
    assert(storage::pointCount()==2 && storage::verifyClosedCheckpoint());
  }
}
}
int main() {
  for (bool altitude : {false,true}) {
    for(int fault=0;fault<=4;fault++) check(altitude,fault);
    setup(altitude);
    SD.data.erase(track);
    assert(!storage::verifyClosedCheckpoint()); // Even an empty prepared file cannot vanish.
    setup(altitude);
    SD.data.erase(markFile);
    storage::openHike(hikeId);
    assert(storage::verifyClosedCheckpoint()); // Old firmware only created this on the first mark.
  }
  puts("PASS: missing, ambiguous, torn and closed current track, 14 cases");
}
