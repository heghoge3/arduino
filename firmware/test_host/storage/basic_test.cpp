#include "fixture.h"

int main() {
  for (bool altitude : {false,true}) {
    setup(altitude);
    assert(storage::appendPoint(point(1), {}));
    assert(storage::appendPoint(point(2), {}));
    assert(storage::pointCount()==2);
    assert(storage::firstPointSince(hikeId+2)==1);
    proto::Point p{};
    assert(storage::readPoint(1,p) && p.time==hikeId+2 && p.steps==2);
    assert(!storage::readPoint(2,p));
    assert(storage::verifyClosedCheckpoint());
  }
  puts("PASS: both binary track formats and closed checkpoint");
}
