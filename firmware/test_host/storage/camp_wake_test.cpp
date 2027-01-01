#include "fixture.h"
namespace {
struct State {
  uint32_t hikeStart=hikeId,lastFlushAt=0;
  uint8_t campN=0;
  uint8_t campBuf[3][proto::POINT_ALT_SIZE];
  storage::CsvExtra campCsv[3];
} P;
struct { uint32_t now=hikeId+4; } N;
bool g_storageReady;
storage::WriteFault g_sdError;
void saveRecordCheckpoint() {}
namespace dlog { void flush() {} void attachStorage() {} }
#define LOGW(...) ((void)0)
#include "ensure.inc"
#include "flush.inc"
void wake() {
  g_storageReady=g_sdError=false;
  ensureStorage();
}

void prepare(bool altitude,size_t cut) {
  g_storageReady=true;
  g_sdError=false;
  P=State{};
  storage::restoreCampHead(nullptr); // No pending queue from any other test.
  setup(altitude);
  assert(storage::appendPoint(point(1),{}));
  P.campN=2;
  for(unsigned i=0;i<2;++i)
    assert(proto::encodePoint(point(i+2),P.campBuf[i],proto::POINT_ALT_SIZE,true)==proto::POINT_ALT_SIZE);
  P.campCsv[0]={25.0f,17.4f};
  P.campCsv[1]={35.0f,38.2f};
  auto width=SD.data[track].size();
  if (cut==width+1) { SD.shortCsv=1; SD.shortRead=1; }
  else if (cut==width) SD.underreport=true;
  else if (cut) SD.partial=cut;
  else SD.shortWrite=1;
  flushCamp();
  assert(g_sdError && P.campN==2);
  assert(SD.data[track].size()==width+std::min(cut,width));
}

void complete(size_t width) {
  flushCamp();
  const auto size=SD.data[track].size();
  if (size!=3*width || P.campN)
    fprintf(stderr,"after deep: %zu bytes, expected %zu, queued=%u\n",size,3*width,P.campN);
  assert(!P.campN && size==3*width && storage::pointCount()==3);
  assert(storage::verifyClosedCheckpoint());
  for (unsigned i=0;i<3;i++) {
    proto::Point p{};
    assert(storage::readPoint(i,p) && p.steps==i+1);
  }
  wake();
  assert(!P.campN && !g_sdError && storage::verifyClosedCheckpoint());
}

unsigned reportedSuccess=0;
#define LOGI(...) (++reportedSuccess)
void correctClock(int32_t d) {
  constexpr uint32_t g_shiftFromPoint=0, g_shiftFromMark=0;
#include "correction.inc"
}

void correctDuringRetry(bool altitude,size_t cut,bool sleep,int32_t d) {
  prepare(altitude,cut);
  if (sleep) wake();
  correctClock(d);
  wake();
  complete(altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE);
  const auto& text=SD.data[csv];
  const std::string rows(text.begin(),text.end());
  assert(rows.find(",38.2,3,")!=std::string::npos);
  if (cut < (altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE))
    assert(rows.find(",17.4,2,")!=std::string::npos);
  for(unsigned i=0;i<3;i++) {
    proto::Point p{};
    assert(storage::readPoint(i,p));
    assert(p.time==uint32_t(hikeId+1+i+d));
  }
}

void correctionBlocked(bool altitude,bool sleep,bool foreign) {
  prepare(altitude,17);
  if (sleep) wake();
  g_sdError=false;
  const auto original=SD.data;
  if (foreign) SD.data[track].back()^=1;
  else SD.refuseFurtherWrites=true;
  const auto blocked=SD.data;
  const auto state=P;
  correctClock(7200);
  assert(g_sdError && P.campN==state.campN && SD.data==blocked);
  assert(!memcmp(P.campBuf,state.campBuf,sizeof(P.campBuf)));
  SD.refuseFurtherWrites=false;
  SD.data=original;
  wake();
  complete(altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE);
  for(unsigned i=0;i<3;i++) {
    proto::Point p{};
    assert(storage::readPoint(i,p) && p.time==hikeId+1+i);
  }
}

void failedCorrection(bool altitude) {
  setup(altitude);
  P=State{};
  g_storageReady=true;
  g_sdError=false;
  reportedSuccess=0;
  assert(storage::appendPoint(point(1),{}));
  SD.loseWrite=true;
  correctClock(7200);
  assert(!storage::sdOk() && g_sdError && reportedSuccess==0);
}

void healthyCorrection(bool altitude) {
  setup(altitude);
  P=State{};
  g_storageReady=true;
  g_sdError=false;
  assert(proto::encodePoint(point(1),P.campBuf[0],proto::POINT_ALT_SIZE,true)==proto::POINT_ALT_SIZE);
  P.campN=1;
  const auto before=SD.attempts;
  correctClock(7200);
  assert(SD.attempts==before && !g_sdError && P.campN==1);
  flushCamp();
  proto::Point p{};
  assert(!P.campN && storage::readPoint(0,p) && p.time==hikeId+7201);
}

void exercise(bool altitude,size_t cut) {
  prepare(altitude,cut);
  const auto old=SD.data;
  wake();
  assert(!g_sdError && old==SD.data);
  // A second deep sleep can happen before the next flush.
  wake();
  assert(!g_sdError && old==SD.data);
  complete(altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE);
}
void firstRow(bool altitude,size_t cut) {
  g_storageReady=true;
  g_sdError=false;
  P=State{};
  storage::restoreCampHead(nullptr);
  setup(altitude);
  P.campN=1;
  assert(proto::encodePoint(point(1),P.campBuf[0],proto::POINT_ALT_SIZE,true)==proto::POINT_ALT_SIZE);
  const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
  if (cut==width) SD.underreport=true;
  else if (cut) SD.partial=cut;
  else SD.shortWrite=1;
  flushCamp();
  assert(g_sdError && P.campN==1);
  wake();
  assert(!g_sdError);
  flushCamp();
  assert(!g_sdError && !P.campN && SD.data[track].size()==width);
  assert(storage::pointCount()==1 && storage::verifyClosedCheckpoint());
}
void conflict(bool altitude,size_t cut,int fault) {
  prepare(altitude,cut);
  const auto original=SD.data;
  if (fault==0) SD.data[track].back()^=1;
  if (fault==1) SD.data[track].resize(3*(altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE));
  if (fault==2) SD.shortRead=1;
  if (fault==3) SD.failSeek=1;
  if (fault==4) SD.data.erase(track);
  if (fault==6) SD.data[track][0]^=1; // Replacement prefix, same length and matching attempted row.
  if (fault==7 || fault==8) {
    char second[40];
    if (altitude) hikefiles::pathsForHike(hikeId,csv,second,marksCsv,markFile);
    else hikefiles::altitudeTrackPath(hikeId,second);
    SD.data[second].clear();
    if (fault==8) SD.data.erase(track);
  }
  if (fault==5) P.campBuf[0][2]^=1;
  const auto old=SD.data;
  g_storageReady=g_sdError=false;
  ensureStorage();
  if (!g_sdError) fprintf(stderr,"unexpected success for fault=%d, cut=%zu\n",fault,cut);
  assert(g_sdError);
  flushCamp();
  assert(old==SD.data && P.campN==2);
  if (fault==5) P.campBuf[0][2]^=1;
  SD.data=original;
  wake();
  assert(!g_sdError);
  complete(altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE);
}
}
int main() {
  for(bool psram : {false,true}) for(bool altitude : {false,true}) {
    fakePsram=psram;
    const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
    for(size_t cut=0;cut<=width+1;++cut)
      for(bool sleep:{false,true})
        for(int32_t d:{-3600,7200}) correctDuringRetry(altitude,cut,sleep,d);
    for(bool sleep:{false,true})
      for(bool foreign:{false,true}) correctionBlocked(altitude,sleep,foreign);
    failedCorrection(altitude);
    healthyCorrection(altitude);
    assert(reportedSuccess==1);
    exercise(altitude,width);
    exercise(altitude,width+1);
    for(size_t cut=0;cut<width;++cut) exercise(altitude,cut);
    for(size_t cut=0;cut<=width;++cut) firstRow(altitude,cut);
    for(int fault=0;fault<9;++fault) {
      conflict(altitude,width,fault);
      conflict(altitude,17,fault);
    }
  }
  puts("PASS: 920 clock changes after cuts, 16 persistent/conflicting cases, 4 healthy queues");
  puts("PASS: 528 deep wake camp cases, retries, full/partial conflicts and SD read failures");
}
