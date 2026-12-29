#include "fixture.h"
namespace {
void correction(bool altitude, int fault) {
  setup(altitude);
  for(unsigned i=1;i<=3;i++) {
    assert(storage::appendPoint(point(i),{}));
    proto::Mark m{}; m.time=hikeId+i;
    assert(storage::appendMark(m)==marks::Status::Stored);
  }
  const auto initial=SD.data;
  if (fault==1) SD.failSeek=2;   // First point, reposition before write.
  if (fault==2) SD.failSeek=8;   // First mark, after three points.
  if (fault==3) SD.shortRead=1;
  if (fault==4) SD.shortWrite=1;
  storage::shiftTimes(0,0,120);
  if(fault) {
    if(fault!=2) assert(SD.data[track]==initial.at(track));
    assert(SD.data[markFile]==initial.at(markFile));
    assert(!storage::sdOk());
    assert(!storage::verifyClosedCheckpoint());
  } else {
    assert(storage::sdOk());
    assert(storage::verifyClosedCheckpoint());
  }
  for(unsigned i=0;i<3;i++) {
    proto::Point p{};
    proto::Mark m{};
    assert(storage::readPoint(i,p) && p.time==hikeId+i+121 && p.steps==i+1);
    assert(storage::readMark(i,m) && m.time==hikeId+i+121 && m.id==i+1);
  }
}
}

int main() {
  for(bool altitude : {false,true})
    for(int fault=0;fault<=4;fault++) correction(altitude,fault);
  puts("PASS: track and mark correction in 10 scenarios");
}
