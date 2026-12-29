#include "fixture.h"
#include <algorithm>
namespace {
proto::Mark marker(unsigned n) {
  proto::Mark m{};
  m.time=hikeId+n;
  m.type=2;
  m.textLen=uint8_t(snprintf(m.text,sizeof(m.text),"Camp %u",n));
  return m;
}
void exercise(bool altitude,unsigned fault) {
  setup(altitude);
  auto a=marker(1), b=marker(2), c=marker(3);
  assert(storage::appendMark(a)==marks::Status::Stored);
  storage::openHike(hikeId);
  constexpr size_t width=marks::RECORD;
  const auto before=SD.data[markFile];
  if (fault==0) SD.shortWrite=1;
  else if (fault<width) SD.partial=fault;
  else if (fault==width) SD.loseWrite=true;
  else if (fault==width+1) SD.shortRead=1;
  else if (fault==width+2) SD.failSeek=1;
  else if (fault==width+3) SD.missOnce=markFile;
  SD.reads=0;
  auto result=storage::appendMark(b);
  if (result!=marks::Status::Stored)
    fprintf(stderr,"fault=%u: status=%u, saved bytes=%zu\n",fault,unsigned(result),SD.data[markFile].size());
  assert(result==marks::Status::Stored);
  assert(SD.reads>=1 && SD.reads<=2);
  if (fault==width+4) assert(SD.reads==1); // No extra healthy read.
  assert(std::equal(before.begin(),before.end(),SD.data[markFile].begin()));
  assert(storage::verifyClosedCheckpoint());
  storage::openHike(hikeId); // Deep wake
  assert(storage::markCount()==2 && SD.data[markFile].size()==2*width);
  assert(storage::appendMark(c)==marks::Status::Stored);
  assert(a.id==1 && b.id==2 && c.id==3);
  assert(std::count(SD.data[marksCsv].begin(),SD.data[marksCsv].end(),'\n')==4);
  for(unsigned i=0;i<3;i++) {
    proto::Mark saved{};
    assert(storage::readMark(i,saved) && saved.id==i+1 && saved.time==hikeId+i+1);
  }
  assert(storage::verifyClosedCheckpoint());
}
void foreign(bool altitude,size_t n) {
  setup(altitude);
  auto a=marker(1);
  a.id=1;
  uint8_t bytes[marks::RECORD]={};
  bytes[0]=uint8_t(proto::encodeMark(a,bytes+1,sizeof(bytes)-1));
  SD.data[markFile].assign(bytes,bytes+n);
  const auto old=SD.data;
  assert(storage::appendMark(a)==(fakePsram?marks::Status::Volatile:marks::Status::Failed));
  assert(SD.data==old && !storage::verifyClosedCheckpoint());
}
}
int main() {
  (void)point(0);
  for(bool psram : {false,true}) for(bool altitude : {false,true}) {
    fakePsram=psram;
    for(unsigned n=0;n<=marks::RECORD+4;n++) exercise(altitude,n);
    for(size_t n=1;n<=marks::RECORD;n++) foreign(altitude,n);
  }
  puts("PASS: 660 mark cases with/without PSRAM, torn and lost write, read/seek/open, foreign prefixes");
}
