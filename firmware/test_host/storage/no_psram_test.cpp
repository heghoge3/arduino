#include "fixture.h"
namespace {
void retry(bool altitude,size_t cut) {
  setup(altitude);
  assert(storage::appendPoint(point(1),{}));
  storage::openHike(hikeId);
  if (cut) SD.partial=cut;
  else SD.shortWrite=1;
  bool verified=false;
  assert(!storage::appendPoint(point(2),{},&verified) && !verified);
  assert(!storage::verifyClosedCheckpoint());
  proto::Point p{};
  assert(storage::readPoint(0,p) && p.steps==1);
  assert(storage::readPoint(1,p) && p.steps==2);
  assert(storage::appendPoint(point(2),{},&verified));
  assert(storage::pointCount()==2 && storage::verifyClosedCheckpoint());
  assert(storage::readPoint(1,p) && p.steps==2);
  SD.data[track].back()^=1;
  assert(!storage::verifyClosedCheckpoint()); // Full-size but not the saved bytes.
}
void onlyLatest(bool altitude) {
  setup(altitude);
  assert(storage::appendPoint(point(1),{}));
  SD.shortWrite=1;
  assert(!storage::appendPoint(point(2),{}));
  assert(!storage::appendPoint(point(3),{}));
  assert(!storage::sdOk());
  assert(storage::pointCount()==3 && storage::firstPointSince(0)==2);
  proto::Point p{};
  assert(!storage::readPoint(0,p) && !storage::readPoint(1,p));
  assert(storage::readPoint(2,p) && p.steps==3);
  storage::shiftTimes(0,0,120);
  assert(storage::lastPointTime()==hikeId+123);
  unsigned n=0;
  storage::forEachPoint([&](const proto::Point& q) { ++n; assert(q.steps==3); });
  assert(n==1);
  assert(!storage::appendPoint(point(4),{}));
  assert(storage::pointCount()==4 && storage::firstPointSince(0)==3);
  assert(!storage::readPoint(2,p));
  assert(storage::readPoint(3,p) && p.steps==4);
}
}
int main() {
  fakePsram=false;
  for(bool altitude : {false,true}) {
    const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
    for(size_t cut=0;cut<width;++cut) retry(altitude,cut);
    onlyLatest(altitude);
  }
  puts("PASS: emergency point without PSRAM, 113 samples and retries");
}
