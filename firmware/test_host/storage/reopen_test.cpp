#include "fixture.h"
#include "current_sync.h"

namespace {
void checkPoint(uint32_t index,uint32_t steps,uint32_t delta=0) {
  proto::Point p{};
  assert(storage::readPoint(index,p));
  assert(p.steps==steps && p.time==hikeId+steps+delta);
}

void reopened(bool altitude,uint32_t prefix) {
  setup(altitude);
  for(unsigned i=1;i<=prefix;i++) assert(storage::appendPoint(point(i),{}));
  storage::openHike(hikeId);  // New boot: no PSRAM copy of the old track.
  assert(storage::verifyClosedCheckpoint());
  SyncJob snapshot{};
  snapshot.what=proto::CMD_SYNC_TRACK;
  snapshot.end=storage::pointCount();
  snapshot.checkSnapshot(storage::verifyClosedCheckpoint());
  assert(snapshot.end==prefix && !snapshot.failed);
  SD.shortWrite=1;
  assert(!storage::appendPoint(point(prefix+1),{}));
  if (prefix) checkPoint(0,1);  // Never send the pending point as the first one.
  assert(storage::pointCount()==prefix+1);
  assert(!storage::verifyClosedCheckpoint());
  assert(storage::firstPointSince(hikeId)==0);
  assert(storage::firstPointSince(hikeId+prefix+1)==prefix);
  checkPoint(prefix,prefix+1);
  while (snapshot.idx<snapshot.end) {
    proto::Point p{};
    uint8_t bytes[proto::POINT_ALT_SIZE];
    assert(storage::readPoint(snapshot.idx,p));
    const auto size=proto::encodePoint(p,bytes,sizeof(bytes),altitude);
    assert(snapshot.push(bytes,size,[&](const uint8_t* src,size_t len) {
      proto::Point sent{};
      return proto::decodePoint(src,len,sent) && sent.steps==snapshot.idx+1;
    }));
  }
  assert(snapshot.doneCount()==prefix);
  if (prefix) {
    SD.shortRead=1;
    assert(storage::firstPointSince(0)==prefix);
    assert(!storage::verifyClosedCheckpoint());
  }
  assert(storage::appendPoint(point(prefix+1),{}));
  assert(storage::verifyClosedCheckpoint());
  assert(storage::pointCount()==prefix+1);
  // A second fault followed by another sample latches the SD error.
  SD.shortWrite=1;
  assert(!storage::appendPoint(point(prefix+2),{}));
  assert(!storage::appendPoint(point(prefix+3),{}));
  assert(!storage::sdOk());
  assert(storage::pointCount()==prefix+3);
  assert(storage::firstPointSince(0)==prefix);
  proto::Point p{};
  if (prefix) assert(!storage::readPoint(prefix-1,p));  // No stale slot from a previous boot.
  for (uint32_t i=prefix;i<prefix+3;i++) checkPoint(i,i+1);
  static unsigned visited;
  visited=0;
  storage::forEachPoint([](const proto::Point&) { ++visited; });
  assert(visited==3);
  storage::shiftTimes(prefix+1,0,120);
  checkPoint(prefix,prefix+1);
  for (uint32_t i=prefix+1;i<prefix+3;i++) checkPoint(i,i+1,120);
}

void wrap(bool altitude) {
  setup(altitude);
  for(unsigned i=1;i<=9;i++) assert(storage::appendPoint(point(i),{}));
  storage::openHike(hikeId);
  SD.shortWrite=1;
  for(unsigned i=10;i<=8012;i++) assert(!storage::appendPoint(point(i),{}));
  assert(storage::pointCount()==8012);
  assert(storage::firstPointSince(0)==12);
  proto::Point p{};
  assert(!storage::readPoint(11,p));
  for(unsigned i=12;i<8012;i++) checkPoint(i,i+1);
  assert(!storage::readPoint(8012,p));
  assert(storage::lastPointTime()==hikeId+8012);
}
}

int main() {
  for(bool altitude : {false,true}) {
    for(unsigned n : {1u,0u,37u,7999u,8000u,8001u}) reopened(altitude,n);
    wrap(altitude);
  }
  puts("PASS: reopened track, 14 PSRAM fallback and wrap scenarios");
}
