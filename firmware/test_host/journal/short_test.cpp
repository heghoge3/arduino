#include "fixture.h"
static const char* path="/logs/all.bin";
static constexpr size_t width=100;
static void check(unsigned total) {
  assert(SD.records[path].size()==total*width);
  assert(!dlog::pending());
  assert(dlog::syncEnd()==total);
  uint8_t bytes[width];
  const auto n=dlog::syncRead(total-1,bytes,sizeof(bytes));
  proto::LogLine row{};
  assert(n && proto::decodeLog(bytes,n,row) && row.seq==total);
}
int main() {
  dlog::begin(0);
  dlog::attachStorage();
  LOGI(M_PWR,"before");
  assert(dlog::flushForShutdown());
  unsigned total=1;
  for(unsigned cut=1;cut<width;++cut) {
    LOGI(M_PWR,"short %u",cut);
    partial=cut;
    const bool saved=dlog::flushForShutdown();
    if(!saved) {
      dlog::flush();
      fprintf(stderr,"cut=%u: next flush left %zu bytes, pending=%u, shutdown=%d\n",
        cut,SD.records[path].size(),dlog::pending(),dlog::flushForShutdown());
    }
    assert(saved);
    check(++total);
  }
  LOGI(M_PWR,"full but short reported");
  underreport=true;
  assert(dlog::flushForShutdown());
  check(++total);
  LOGI(M_PWR,"twice interrupted");
  LOGI(M_PWR,"after");
  partial=4;
  dlog::flush();
  assert(dlog::pending()==2);
  partial=3;
  dlog::flush();
  assert(dlog::pending()==2 && SD.records[path].size()==total*width+7);
  assert(dlog::flushForShutdown());
  total+=2;
  check(total);
  LOGI(M_PWR,"persistent error");
  refuseWrite=true;
  const auto attempts=writes;
  assert(!dlog::flushForShutdown() && writes==attempts+2 && dlog::pending()==1);
  refuseWrite=false;
  assert(dlog::flushForShutdown());
  check(++total);
  LOGI(M_PWR,"test mismatch");
  partial=46;
  dlog::flush();
  auto& bytes=SD.records[path];
  const auto intact=bytes;
  refuseSeek=true;
  assert(!dlog::flushForShutdown() && bytes==intact);
  refuseSeek=false;
  refuseRead=true;
  assert(!dlog::flushForShutdown() && bytes==intact);
  refuseRead=false;
  bytes.back()^=1;
  const auto damaged=bytes;
  const auto before=writes;
  assert(!dlog::flushForShutdown());
  assert(bytes==damaged && writes==before && dlog::pending()==1);
  bytes.back()^=1;
  assert(dlog::flushForShutdown());
  check(++total);
  // A stale or foreign tail is never blindly extended, even if it is only one byte.
  bytes.push_back(9);
  LOGI(M_PWR,"unrelated");
  const auto foreign=bytes;
  assert(!dlog::flushForShutdown());
  assert(bytes==foreign && dlog::pending()==1);
  puts("PASS: 99 cut positions, full write underreported, repeated interruption, read/seek/write errors, mismatched and foreign tails");
}
