#pragma once
#include "fixture.h"
#include "current_sync.h"
constexpr unsigned rows=2u*1024*1024/100;
void seed(const char* path,unsigned first,size_t count) {
  auto& bytes=SD.records[path];
  bytes.resize(count*100);
  proto::LogLine row{};
  row.level=logbuf::INFO;
  row.module=logbuf::M_PWR;
  row.time=1790000000;
  for(unsigned i=0;i<count;++i) {
    row.seq=first+i;
    auto* out=bytes.data()+i*100;
    out[0]=uint8_t(proto::encodeLog(row,out+1,99));
    assert(out[0]);
  }
}
void prepareJournal() {
  seed("/logs/old.bin",98,3);
  seed("/logs/all.bin",101,rows);
  dlog::begin(0);
  dlog::attachStorage();
}
uint32_t sequence(uint32_t index) {
  uint8_t bytes[100];
  proto::LogLine row{};
  const auto n=dlog::syncRead(index,bytes,sizeof(bytes));
  assert(n && proto::decodeLog(bytes,n,row));
  return row.seq;
}
