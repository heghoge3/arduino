#include "fixture.h"
namespace {
// Compile the original body of flushCamp() with only its peripheral dependencies stubbed.
struct {
  uint8_t campN;
  uint8_t campBuf[3][proto::POINT_ALT_SIZE];
  storage::CsvExtra campCsv[3];
  uint32_t lastFlushAt;
} P;
struct { uint32_t now; } N;
storage::WriteFault g_sdError;
void ensureStorage() {}
void saveRecordCheckpoint() {}
namespace dlog { void flush() {} }
#include "flush.inc"

void camp(bool altitude,int fault,size_t cut=1) {
  setup(altitude);
  g_sdError=false;
  P.campN=3;
  for(unsigned i=0;i<3;i++)
    assert(proto::encodePoint(point(i+1),P.campBuf[i],proto::POINT_ALT_SIZE,true)==proto::POINT_ALT_SIZE);
  const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
  if (fault==1) SD.shortCsv=true;
  if (fault==2) SD.shortWrite=1;
  if (fault==3) { SD.shortCsv=true; SD.loseWrite=true; }
  if (fault==4) { SD.shortCsv=true; SD.shortRead=1; }
  if (fault==5) SD.data[track].resize(width); // Unexpected but aligned tail.
  if (fault==6 || fault==7) SD.partial=cut;
  if (fault==8) SD.data[track].assign(P.campBuf[0],P.campBuf[0]+cut);
  if (fault==9) SD.shortWrite=1;
  if (fault==10) SD.shortCsv=3;
  SD.reads=0;
  flushCamp();
  if (fault) assert(g_sdError);
  else assert(SD.reads==0);
  // One binary verification per CSV failure plus one boundary check
  // before the next row. No extra reads on a healthy batch.
  if (fault==1) assert(!P.campN && SD.reads==2);
  if (fault==10) assert(!P.campN && SD.reads==5);
  if (fault>=2 && fault<=9) {
    assert(P.campN==3);
    proto::Point cached{};
    assert(storage::pointCount()==1 && storage::readPoint(0,cached) && cached.steps==1);
    assert(!storage::verifyClosedCheckpoint());
    if (fault==5 || fault==7 || fault==8) {
      if (fault==7) SD.data[track][0]^=1;
      const auto original=SD.data[track];
      flushCamp();
      assert(SD.data[track]==original && P.campN==3);
      return;
    }
    if (fault==9) {
      for (int i=0;i<8001;i++) {
        SD.shortWrite=1;
        flushCamp();
        assert(storage::pointCount()==1 && P.campN==3);
      }
    }
  }
  flushCamp();
  assert(SD.data[track].size()==3*width);
  assert(!P.campN);
  assert(storage::pointCount()==3);
  assert(storage::verifyClosedCheckpoint());
  // Force a fallback. The RAM tail must have each of the original points once.
  SD.shortWrite=1;
  assert(!storage::appendPoint(point(4),{}));
  assert(storage::pointCount()==4);
  assert(storage::firstPointSince(hikeId+3)==2);
  for(unsigned i=0;i<3;i++) {
    proto::Point p{};
    assert(storage::readPoint(i,p) && p.steps==i+1);
  }
}
}

int main() {
  for(bool altitude : {false,true}) {
    for(int fault=0;fault<=5;fault++) camp(altitude,fault);
    camp(altitude,9);
    camp(altitude,10);
    const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
    for (size_t cut=1;cut<width;cut++)
      for (int fault=6;fault<=8;fault++) camp(altitude,fault,cut);
  }
  puts("PASS: camp flush, 343 cases across both track formats");
}
