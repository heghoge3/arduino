#include "fixture.h"

namespace {
// The previous session's return values did not survive a power cut. Seed a
// disk prefix, never report a partial write in the session that resumes it.
void exercise(bool altitude) {
  setup(altitude);
  auto header=SD.data[csv];
  assert(storage::appendImmediatePoint(point(1),{}));
  const auto first=SD.data[csv], binary=SD.data[track];
  assert(storage::appendImmediatePoint(point(2),{}));
  const auto both=SD.data[csv], full=SD.data[track];
  unsigned glued=0;
  auto load=[&](size_t end) {
    // Successful writes on a different hike must not validate this file.
    char otherCsv[40],otherTrack[40],otherMarks[40],otherBin[40];
    hikefiles::pathsForHike(hikeId+99,otherCsv,otherTrack,otherMarks,otherBin);
    SD=FakeSD{};
    SD.data[otherTrack].clear();
    SD.data[otherBin].clear();
    assert(storage::begin());
    storage::openHike(hikeId+99);
    assert(storage::appendImmediatePoint(point(99),{}));
    SD=FakeSD{};
    SD.data[csv]={first.begin(),first.begin()+end};
    SD.data[track]=binary;
    SD.data[markFile].clear();
    assert(storage::begin());
    storage::openHike(hikeId);
    assert(storage::pointCount()==1);
    SD.reads=0;
  };
  for (size_t end=header.size();end<=first.size();++end) {
    load(end);
    auto expected=SD.data[csv];
    if (expected.back()!='\n') {
      if (expected.back()!='\r') expected.push_back('\r');
      expected.push_back('\n');
    }
    expected.insert(expected.end(),both.begin()+first.size(),both.end());
    assert(storage::appendImmediatePoint(point(2),{}));
    assert(SD.data[track]==full);
    glued+=SD.data[csv]!=expected;
    storage::openHike(hikeId);
    SD.reads=0;
    assert(storage::appendImmediatePoint(point(3),{}) && SD.reads==0);
  }
  fprintf(stderr,"Restart CSV altitude=%d, %zu prefixes, %u joined rows\n",
          altitude,first.size()-header.size()+1,glued);
  assert(!glued);
  // An empty human-readable file must not disable later appends.
  load(0);
  assert(storage::appendImmediatePoint(point(2),{}));
  auto recovered=header;
  recovered.insert(recovered.end(),both.begin()+first.size(),both.end());
  assert(SD.data[csv]==recovered && SD.data[track]==full);
  for(unsigned fault:{1u,2u,3u,4u,5u}) {
    load(header.size()+7);
    if(fault==1) SD.shortRead=1;
    if(fault==2) SD.failSeek=1;
    if(fault==3) SD.shortWrite=2;
    if(fault==4) SD.shortRead=2;
    if(fault==5) SD.failSeek=2;
    assert(!storage::appendImmediatePoint(point(2),{}));
    assert(SD.data[track]==full && storage::pointCount()==2);
    assert(storage::appendImmediatePoint(point(3),{}));
    assert(SD.data[csv].at(header.size()+7)=='\r' && SD.data[csv].at(header.size()+8)=='\n');
    assert(storage::verifyClosedCheckpoint());
  }
}
}
int main() {
  exercise(false);
  exercise(true);
}
