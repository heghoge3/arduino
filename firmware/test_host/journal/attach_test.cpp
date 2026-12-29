#include "fixture.h"
int main() {
  const char* path="/logs/all.bin";
  const char* old="/logs/old.bin";
  // A device can wake with a rotated log. Recover the next sequence from
  // the last available *complete* packet, never from a failed read.
  auto& previous=SD.records[old];
  previous.resize(100);
  proto::LogLine last{};
  last.seq=400;
  last.time=1790000000;
  last.level=logbuf::INFO;
  last.module=logbuf::M_PWR;
  previous[0]=proto::encodeLog(last,previous.data()+1,99);
  assert(previous[0]);
  const auto original=previous;
  dlog::begin(0);
  LOGI(M_PWR,"before attach");
  refuseRead=true;
  dlog::attachStorage();
  LOGI(M_PWR,"after attach");
  bool first=dlog::flushForShutdown();
  fprintf(stderr,"No tail read: saved=%d pending=%u, writes=%u\n",first,dlog::pending(),writes);
  assert(!first && !writes && dlog::pending()==2);
  refuseRead=false;
  refuseOpen=old;
  assert(!dlog::flushForShutdown() && !writes);
  refuseOpen.clear();
  refuseSeek=true;
  assert(!dlog::flushForShutdown() && !writes);
  refuseSeek=false;
  assert(dlog::flushForShutdown());
  assert(previous==original && SD.records[path].size()==200);
  assert(dlog::syncEnd()==3 && !dlog::pending());
  for(unsigned i=0;i<3;i++) {
    uint8_t bytes[100];
    auto n=dlog::syncRead(i,bytes,sizeof(bytes));
    proto::LogLine row{};
    assert(n && proto::decodeLog(bytes,n,row) && row.seq==400+i);
  }
  puts("PASS: delayed attachment, previous log read/open/seek failures, monotonic 400..402");
}
