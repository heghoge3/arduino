#include "fixture.h"
namespace {
struct State {
  uint8_t campN=0;
  uint8_t campBuf[15][proto::POINT_ALT_SIZE];
  storage::CsvExtra campCsv[15];
  uint32_t lastFlushAt=0;
} P;
struct { uint32_t now=hikeId+17; } N;
storage::WriteFault g_sdError;
unsigned checkpoints;
void saveRecordCheckpoint() { ++checkpoints; }
void ensureStorage() {}
namespace dlog { void flush() {} }
#include "flush.inc"

void prepare(bool altitude,unsigned n,bool limited) {
  setup(altitude);
  SD.watchCsv=csv; SD.watchBin=track; SD.singleHandle=limited;
  P=State{}; P.campN=n; checkpoints=0; g_sdError=false;
  for(unsigned i=0;i<n;++i) {
    auto p=point(i+1);
    p.tempRaw100=-1000+i;
    p.tempCorr100=500+i;
    p.battMv=4050;
    P.campCsv[i]={float(7*i), i==5 ? NAN : 15.3f + i*0.5f};
    assert(proto::encodePoint(p,P.campBuf[i],proto::POINT_ALT_SIZE,true)==proto::POINT_ALT_SIZE);
  }
}
void exercise(bool altitude,unsigned n,bool limited) {
  prepare(altitude,n,limited);
  const auto initial=SD.data[csv];
  flushCamp();
  assert(!P.campN && !g_sdError && checkpoints==(n?1u:0u));
  assert(SD.binaryOpens==n && SD.csvCloses==SD.csvOpens);
  // If the second handle was unavailable the already synced first row
  // is closed once more. Do not retry the two-handle path for each row.
  assert(SD.limitedOpens<=1 && SD.csvSyncs+SD.csvCloses==n+SD.limitedOpens);
  assert(SD.csvOpens==(limited?n:n>0?1u:0u));
  const auto binary=SD.data[track], text=SD.data[csv];
  assert(n==0||text.size()>initial.size());
  assert(storage::verifyClosedCheckpoint());
  setup(altitude);
  for(unsigned i=0;i<n;++i) {
    proto::Point p{};
    assert(proto::decodePoint(P.campBuf[i],proto::POINT_ALT_SIZE,p));
    assert(storage::appendPoint(p,P.campCsv[i]));
  }
  assert(binary==SD.data[track] && text==SD.data[csv]);
}
void failedWrite(bool altitude,unsigned where) {
  prepare(altitude,15,false);
  flushCamp();
  const auto full=SD.data[csv];
  prepare(altitude,15,false);
  SD.shortWrite=where;
  flushCamp();
  assert(g_sdError && SD.csvCloses==SD.csvOpens);
  if (where%2==1) {
    assert(P.campN==15-where/2);
    flushCamp();
    assert(!g_sdError);
    assert(SD.data[csv]==full); // The delayed current still belongs to this row.
  } else assert(g_sdError);
  assert(!P.campN && SD.csvCloses==SD.csvOpens && storage::pointCount()==15);
  for(unsigned i=0;i<15;i++) {
    proto::Point p{};
    assert(storage::readPoint(i,p) && p.steps==i+1);
  }
  assert(storage::verifyClosedCheckpoint());
}
void latchSafety(bool alt) {
  for (unsigned fault=0;fault<9;++fault) {
    storage::restoreCampHead(nullptr);
    prepare(alt,1,false);
    if(fault==0) g_sdError=true; // earlier fault
    if(fault==2) SD.shortCsv=1;
    else if(fault==3) SD.partial=13;
    else SD.shortWrite=1;
    flushCamp();
    assert(g_sdError);
    if(fault==1) g_sdError=true; // unrelated failure during retry window
    if(fault==3) SD.data[track][0]^=1; // conflicting partial record
    if(fault==4) P.campBuf[0][2]^=1; // different head
    if(fault==5) SD.shortRead=2; // final checkpoint readback
    if(fault==6) SD.shortCsv=1; // CSV failure during recovery
    if(fault==7) SD.loseWrite=true;
    if(fault==8) SD.data[track].assign(3,255); // unknown prefix
    const auto previous=SD.data;
    flushCamp();
    assert(g_sdError);
    if(fault==3 || fault==4 || fault==8) assert(P.campN==1 && SD.data==previous);
  }
  storage::restoreCampHead(nullptr);
}
}
int main() {
  for (bool alt:{false,true}) {
    latchSafety(alt);
    for(bool limited:{false,true}) for(unsigned n=0;n<=15;n++) exercise(alt,n,limited);
    for(unsigned write=1;write<=30;write++) failedWrite(alt,write);
  }
  prepare(true,15,false);
  flushCamp();
  printf("PASS: 64 sizes/layouts/descriptor limits and 60 interrupted writes; 15 samples -> %u binary + %u CSV opens, %u CSV syncs/closes\n",
      SD.binaryOpens,SD.csvOpens,SD.csvSyncs+SD.csvCloses);
}
