#include "fixture.h"
namespace {
void counts(const uint8_t* retained,uint32_t points,uint32_t marks) {
  const auto before=SD.reads;
  const auto writes=SD.attempts;
  auto tail=storage::volatileTail(retained);
  assert(tail.points==points && tail.marks==marks);
  assert(before==SD.reads && writes==SD.attempts);
}
void exercise(bool altitude) {
  setup(altitude);
  counts(nullptr,0,0);
  assert(storage::appendPoint(point(1),{}));
  counts(nullptr,0,0);
  SD.shortCsv=1;
  assert(!storage::appendPoint(point(2),{}));
  counts(nullptr,0,0); // Confirmed binary, no missing measurement.
  SD.shortWrite=1;
  assert(!storage::appendPoint(point(3),{}));
  counts(nullptr,1,0);
  uint8_t head[proto::POINT_ALT_SIZE];
  proto::encodePoint(point(3),head,sizeof(head),true);
  counts(head,0,0); // Same queued packet survives in RTC.
  head[13]^=1;
  counts(head,1,0);
  head[13]^=1;
  storage::retainCampHead(head);
  for(unsigned n=4;n<=8004;++n) assert(!storage::appendPoint(point(n),{}));
  counts(nullptr,8002,0);
  counts(head,8001,0); // The RTC head is still safe after a ring overwrite.
  for(unsigned n=0;n<201;++n) {
    proto::Mark m{}; m.time=hikeId+n;
    assert(storage::appendMark(m)==(fakePsram?marks::Status::Volatile:marks::Status::Failed));
  }
  counts(head,8001,fakePsram?201:0);
  storage::restoreCampHead(nullptr);
  setup(altitude);
  counts(nullptr,0,0);
}
}
int main() {
  for(bool psram : {false,true}) for(bool altitude : {false,true}) {
    fakePsram=psram;
    exercise(altitude);
  }
  puts("PASS: volatile points/marks, true copy in RTC, PSRAM exhaustion, no additional I/O");
}
