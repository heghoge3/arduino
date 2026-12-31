#include "fixture.h"
namespace {
void exercise(bool altitude) {
  setup(altitude);
  const auto header=SD.data[csv];
  assert(storage::appendImmediatePoint(point(1),{}));
  const auto first=SD.data[csv];
  assert(storage::appendImmediatePoint(point(2),{}));
  const auto both=SD.data[csv];
  for (size_t cut=1;cut<first.size()-header.size();++cut) {
    setup(altitude);
    SD.partialCsv=cut;
    assert(!storage::appendImmediatePoint(point(1),{}));
    assert(storage::pointCount()==1);
    const auto prefix=SD.data[csv];
    assert(prefix.size()==header.size()+cut);
    if (cut%2) storage::openHike(hikeId);
    assert(storage::appendImmediatePoint(point(2),{}));
    auto expected=prefix;
    if (prefix.back()!='\r') expected.push_back('\r');
    expected.push_back('\n');
    expected.insert(expected.end(),both.begin()+first.size(),both.end());
    assert(expected==SD.data[csv]);
    assert(storage::pointCount()==2 && storage::verifyClosedCheckpoint());
  }
  setup(altitude);
  SD.underreportCsv=true;
  assert(!storage::appendImmediatePoint(point(1),{}));
  assert(storage::appendImmediatePoint(point(2),{}));
  assert(SD.data[csv]==both);

  for(unsigned fault:{1u,2u,3u}) {
    setup(altitude);
    SD.partialCsv=5;
    assert(!storage::appendImmediatePoint(point(1),{}));
    const auto prefix=SD.data[csv];
    if (fault==1) SD.shortRead=1;
    if (fault==2) SD.shortWrite=2;
    if (fault==3) SD.failSeek=1;
    assert(!storage::appendImmediatePoint(point(2),{}));
    assert(SD.data[csv]==prefix && storage::pointCount()==2);
    assert(storage::appendImmediatePoint(point(3),{}));
    assert(SD.data[csv].at(prefix.size())=='\r' && SD.data[csv].at(prefix.size()+1)=='\n');
    assert(storage::pointCount()==3 && storage::verifyClosedCheckpoint());
  }
  printf("PASS: %zu CSV cuts, false short and 3 tail failures, altitude=%d\n", first.size()-header.size()-1,altitude);
}
}
int main() {
  exercise(false);
  exercise(true);
}
