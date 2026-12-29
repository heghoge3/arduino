#include "fixture.h"
namespace {
constexpr unsigned CAMP_BUF=15, SD_FLUSH_S=600;
struct State {
  uint32_t lastFlushAt=hikeId,lastPointTime=hikeId;
  uint8_t campN=0;
  uint8_t campBuf[CAMP_BUF][proto::POINT_ALT_SIZE];
  bool measurementGapPending=false,gpsBreakPending=false;
  struct { bool broken=false; void breakGeometry() { broken=true; } } distance;
} P;
struct { uint32_t now=hikeId+17; } N;
bool g_sdError;
unsigned released,attempts;
uint32_t lastBeforeFlush;
void flushCamp() {
  if (++attempts==1) lastBeforeFlush=P.lastPointTime;
  const auto saved=std::min<unsigned>(P.campN,released);
  P.campN-=saved;
  memmove(P.campBuf,P.campBuf+saved,P.campN*proto::POINT_ALT_SIZE);
  if (P.campN) g_sdError=true;
}
void log(const proto::Point& p) {
#include "queue.inc"
}
void exercise(unsigned count,unsigned saved) {
  P=State{};
  g_sdError=false;
  attempts=0;
  released=saved;
  for(unsigned i=0;i<count;++i)
    proto::encodePoint(point(i+1),P.campBuf[P.campN++],proto::POINT_ALT_SIZE,true);
  P.lastPointTime=hikeId+count;
  const auto original=P;
  log(point(17));
  if (count==CAMP_BUF && !saved) {
    if (P.lastPointTime!=original.lastPointTime)
      fprintf(stderr,"dropped point time advertised: %u instead of %u\n",P.lastPointTime,original.lastPointTime);
    assert(P.lastPointTime==original.lastPointTime);
    assert(g_sdError && P.measurementGapPending && P.gpsBreakPending && P.distance.broken);
    assert(attempts==1 && P.campN==CAMP_BUF && !memcmp(original.campBuf,P.campBuf,sizeof(P.campBuf)));
  } else {
    assert(P.lastPointTime==hikeId+17);
    assert(!P.measurementGapPending && !P.gpsBreakPending && !P.distance.broken);
    if (count==CAMP_BUF) assert(lastBeforeFlush==original.lastPointTime);
    assert(P.campN<=CAMP_BUF);
    if (P.campN) {
      proto::Point last{};
      assert(proto::decodePoint(P.campBuf[P.campN-1],proto::POINT_ALT_SIZE,last) && last.time==hikeId+17);
    }
  }
}
}
int main() {
  (void)setup;
  for(unsigned count=0;count<=CAMP_BUF;++count)
    for(unsigned saved=0;saved<=CAMP_BUF;++saved) exercise(count,saved);
  puts("PASS: 256 queue sizes and flush outcomes, dropped sample never advertised");
}
