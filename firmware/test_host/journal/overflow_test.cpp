#include "fixture.h"
#include <cstring>

uint32_t readSeq(unsigned index) {
  uint8_t bytes[100];
  const auto length=dlog::syncRead(index,bytes,sizeof(bytes));
  proto::LogLine row{};
  assert(length && proto::decodeLog(bytes,length,row));
  return row.seq;
}

int main() {
  dlog::begin(0);
  dlog::attachStorage();
  LOGI(M_PWR,"before");
  assert(dlog::flushForShutdown());
  assert(readSeq(0)==1);
  auto& bytes=SD.records["/logs/all.bin"];
  unsigned count=1, seq=1;
  for (unsigned cut=1;cut<100;++cut) {
    LOGI(M_PWR,"short %u",cut);
    partial=cut;
    dlog::flush();
    assert(bytes.size()==100*count+cut);
    const auto original=bytes;
    // The short row is pushed out while SD remains unavailable.
    for (unsigned j=0;j<logbuf::RING_N+3;++j) LOGI(M_PWR,"pending %u",j);
    assert(dlog::pending()==logbuf::RING_N);
    bytes.back()^=4;
    const auto damaged=bytes;
    assert(!dlog::flushForShutdown() && bytes==damaged);
    bytes.back()^=4;
    assert(dlog::flushForShutdown());
    assert(!memcmp(original.data(),bytes.data(),original.size()));
    assert(readSeq(count)==seq+1);
    seq+=4;
    count++;
    for (unsigned j=0;j<logbuf::RING_N;++j) assert(readSeq(count++)==++seq);
    assert(dlog::syncEnd()==count && bytes.size()==count*100);
  }
  puts("PASS: 99 displaced partial rows, mismatch refusal, aligned log and sequence gaps");
}
