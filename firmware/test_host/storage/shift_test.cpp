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
  if (fault==2) SD.failSeek=5;   // First mark, after one verified point block.
  if (fault==3) SD.shortRead=1;
  if (fault==4) SD.shortWrite=1;
  if (fault==5) SD.loseWrite=true; // Controller accepts a write that never reaches the file.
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

void bulk(bool altitude,unsigned n,unsigned first,unsigned drop=0) {
  setup(altitude);
  for(unsigned i=1;i<=n;++i) {
    assert(storage::appendPoint(point(i),{}));
    proto::Mark m{}; m.time=hikeId+i;
    assert(storage::appendMark(m)==marks::Status::Stored);
  }
  SD.dropOnWrite=drop;
  SD.seeks=SD.reads=SD.attempts=0;
  storage::shiftTimes(first,first,-3600);
  if(drop) {
    assert(!storage::sdOk() && !storage::verifyClosedCheckpoint());
    assert(SD.attempts==drop);
    return;
  }
  assert(storage::sdOk());
  const unsigned rows=n-first;
  const unsigned batches=(rows+3)/4 + (rows+2)/3;
  assert(SD.attempts==batches && SD.seeks==3*batches && SD.reads==2*batches);
  if(n==200)
    printf("%u points + %u marks: %u seeks %u reads %u writes\n",n,n,SD.seeks,SD.reads,SD.attempts);
  assert(storage::verifyClosedCheckpoint());
  storage::openHike(hikeId);
  for(unsigned i=0;i<n;++i) {
    proto::Point p{};
    proto::Mark m{};
    const auto time=hikeId+i+1-(i<first?0:3600);
    assert(storage::readPoint(i,p) && p.time==time && p.steps==i+1);
    assert(storage::readMark(i,m) && m.time==time && m.id==i+1);
  }
}

}

int main() {
  for(bool altitude : {false,true}) bulk(altitude,200,0);
  fflush(stdout);
  for(bool altitude : {false,true})
    for(int fault=0;fault<=5;fault++) correction(altitude,fault);
  for(bool altitude : {false,true}) {
    for(unsigned n=1;n<=19;++n)
      for(unsigned first=0;first<=n;++first) bulk(altitude,n,first);
    // 13 points and 13 marks need four and five writes respectively.
    for(unsigned drop=1;drop<=9;++drop) bulk(altitude,13,0,drop);
  }
  puts("PASS: 12 corrections, 418 ranges, 18 silently dropped blocks, two 400-record runs");
}
