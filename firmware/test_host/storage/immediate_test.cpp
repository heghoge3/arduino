#include "fixture.h"
#include <algorithm>

namespace {
void exercise(bool altitude,size_t cut) {
  setup(altitude);
  assert(storage::appendImmediatePoint(point(1),{}));
  storage::openHike(hikeId);
  const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
  const auto initial=SD.data[track];
  if (!cut) SD.shortWrite=1;
  else if (cut==width) SD.underreport=true;
  else SD.partial=cut;
  SD.reads=0;
  bool saved=storage::appendImmediatePoint(point(2),{});
  if (!saved) fprintf(stderr,"cut=%zu: saved=0, size=%zu, before=%zu\n",cut,SD.data[track].size(),initial.size());
  assert(saved);
  // A retry is only accepted after a closed, exact binary readback.
  assert(SD.reads>=1 && SD.reads<=2);
  assert(std::equal(initial.begin(),initial.end(),SD.data[track].begin()));
  assert(storage::pointCount()==2 && SD.data[track].size()==2*width);
  assert(storage::verifyClosedCheckpoint());
  storage::openHike(hikeId);
  proto::Point p{};
  for (unsigned i=0;i<2;++i) assert(storage::readPoint(i,p) && p.steps==i+1);
  assert(!storage::readPoint(2,p));
  assert(std::count(SD.data[csv].begin(),SD.data[csv].end(),'\n')==3);
}

void guards(bool altitude) {
  setup(altitude);
  SD.reads=0;
  assert(storage::appendImmediatePoint(point(1),{}) && SD.reads==0);
  // A failed CSV after a successful binary append must not duplicate POINT.
  SD.shortCsv=1;
  assert(!storage::appendImmediatePoint(point(2),{}));
  assert(SD.shortCsv==0 && storage::pointCount()==2 && storage::verifyClosedCheckpoint());
  const auto width=SD.data[track].size()/2;
  uint8_t bytes[proto::POINT_ALT_SIZE];
  proto::encodePoint(point(3),bytes,sizeof(bytes),true);
  auto& trackBytes=SD.data[track];
  trackBytes.insert(trackBytes.end(),bytes,bytes+5); // Foreign but identical prefix.
  const auto old=SD.data;
  assert(!storage::appendImmediatePoint(point(3),{}));
  assert(SD.data==old && !storage::verifyClosedCheckpoint());

  setup(altitude);
  SD.partial=width-1;
  SD.failSeek=1;
  assert(!storage::appendImmediatePoint(point(1),{}));
  assert(SD.data[track].size()==width-1 && !storage::verifyClosedCheckpoint());
  assert(storage::pointCount()==1);
  proto::Point p{};
  assert(storage::readPoint(0,p) && p.steps==1);
  setup(altitude);
  SD.refuseFurtherWrites=true;
  const auto before=SD.attempts;
  assert(!storage::appendImmediatePoint(point(1),{}));
  assert(SD.attempts==before+2 && !storage::verifyClosedCheckpoint());
}
}

int main() {
  for (bool psram : {false,true}) for (bool altitude : {false,true}) {
    fakePsram=psram;
    const auto width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
    for (size_t cut=0;cut<=width;++cut) exercise(altitude,cut);
    guards(altitude);
  }
  puts("PASS: immediate append 226 cuts and false short returns with/without PSRAM, no extra healthy reads, failed CSV, prefix, seek and persistent write guards");
}
