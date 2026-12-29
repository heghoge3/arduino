#include "fixture.h"
#include <sys/wait.h>
#include <unistd.h>
namespace {
constexpr size_t Width=100;
constexpr unsigned Rows=(2u*1024*1024)/Width;
const char* Old="/logs/old.bin";
const char* Active="/logs/all.bin";
enum Scenario {
  Healthy, NoPrevious, EmptyPrevious, RefuseDelete, RefuseMove, NoMoveNoOld,
  DeleteAckLost, MoveAckLost, DeleteLied, MoveLied, ReadAfterDelete, ReadAfterMove,
  PreviousUnreadable, CurrentUnreadable, PreviousPartial, PreviousCorrupt, Overlap,
  CurrentCorrupt, CurrentShort, BelowThreshold, NextScenario
};
void seed(const char* path,unsigned first,size_t count) {
  auto& bytes=SD.records[path];
  bytes.resize(count*Width);
  proto::LogLine row{};
  row.level=logbuf::INFO;
  row.module=logbuf::M_PWR;
  row.time=1790000000;
  for(unsigned i=0;i<count;++i) {
    row.seq=first+i;
    auto* out=bytes.data()+i*Width;
    out[0]=uint8_t(proto::encodeLog(row,out+1,Width-1));
    assert(out[0]);
  }
}
unsigned count(const char* path) {
  return SD.exists(path)?unsigned(SD.records[path].size()/Width):0;
}
uint32_t read(unsigned index) {
  uint8_t bytes[Width];
  proto::LogLine row{};
  const auto n=dlog::syncRead(index,bytes,sizeof(bytes));
  assert(n && proto::decodeLog(bytes,n,row));
  return row.seq;
}
void drain() {
  for (unsigned i=0;i<5 && dlog::rotationPending();++i) {
    awakeUs+=40000;
    dlog::serviceRotation();
  }
  assert(!dlog::rotationPending());
}
void exercise(Scenario fault) {
  const unsigned before=fault==BelowThreshold?Rows-1:Rows;
  if (fault!=NoPrevious && fault!=NoMoveNoOld) seed(Old,98,fault==EmptyPrevious?0:3);
  seed(Active,101,before);
  if (fault==PreviousPartial) SD.records[Old].push_back(4);
  if (fault==PreviousCorrupt) SD.records[Old][0]=0;
  if (fault==Overlap) seed(Old,99,3);
  if (fault==CurrentCorrupt) SD.records[Active][0]=0;
  dlog::begin(0);
  dlog::attachStorage();
  const unsigned oldCount=count(Old);
  const auto oldBytes=SD.exists(Old)?SD.records[Old]:Bytes{};
  assert(dlog::syncEnd()==before+oldCount);
  if (fault==RefuseDelete) SD.removeEffect=Effect::Refuse;
  if (fault==RefuseMove || fault==NoMoveNoOld) SD.renameEffect=Effect::Refuse;
  if (fault==DeleteAckLost) SD.removeEffect=Effect::LostAck;
  if (fault==MoveAckLost) SD.renameEffect=Effect::LostAck;
  if (fault==DeleteLied) SD.removeEffect=Effect::NoChange;
  if (fault==MoveLied) SD.renameEffect=Effect::NoChange;
  if (fault==ReadAfterDelete) SD.failAfterRemove=true;
  if (fault==ReadAfterMove) SD.failAfterRename=true;
  if (fault==PreviousUnreadable) SD.denyRead=Old;
  if (fault==CurrentUnreadable) SD.denyRead=Active;
  if (fault==CurrentShort) partial=23;
  LOGI(M_PWR,"cross boundary");
  dlog::flush();
  if (fault==CurrentShort) {
    assert(!SD.removes && !SD.renames && dlog::pending()==1);
    dlog::flush();
  }
  assert(!SD.removes && !SD.renames);
  drain();
  SD.denyRead.clear();
  assert(!dlog::pending());
  const unsigned physical=count(Old)+count(Active);
  const bool saved=dlog::flushForShutdown();
  if (!saved || dlog::syncEnd()!=physical)
    fprintf(stderr,"case %u: SD old=%u current=%u index=%u shutdown=%d\n",
            unsigned(fault),count(Old),count(Active),dlog::syncEnd(),saved);
  assert(saved && dlog::syncEnd()==physical);
  assert(read(physical-1)==101+before);
  if (fault==Healthy || fault==NoPrevious || fault==EmptyPrevious || fault==CurrentShort) {
    assert(count(Old)==Rows+1 && !SD.exists(Active));
    assert(SD.renames==1 && bool(dlog::counters().sdFail)==(fault==CurrentShort));
  }
  if (fault==BelowThreshold) assert(!SD.renames && !SD.removes);
  if (fault==PreviousUnreadable || fault==CurrentUnreadable || fault==PreviousPartial ||
      fault==PreviousCorrupt || fault==Overlap || fault==CurrentCorrupt || fault==BelowThreshold ||
      fault==RefuseDelete || fault==DeleteLied) {
    assert(SD.records[Old]==oldBytes && count(Active)==before+1);
    assert(!SD.renames);
  }
  if (fault==RefuseMove || fault==NoMoveNoOld || fault==MoveLied)
    assert(count(Active)==before+1);
  if (fault==RefuseDelete || fault==RefuseMove || fault==NoMoveNoOld ||
      fault==DeleteAckLost || fault==MoveAckLost || fault==DeleteLied || fault==MoveLied)
    assert(dlog::counters().sdFail>0);
  SD.removeEffect=SD.renameEffect=Effect::Normal;
  SD.failAfterRename=SD.failAfterRemove=false;
  LOGI(M_PWR,"next flush");
  assert(dlog::flushForShutdown());
  drain();
  assert(dlog::syncEnd()==count(Old)+count(Active));
  const uint32_t end=dlog::syncEnd();
  assert(read(end-1)==102+before && read(end-2)==101+before);
  assert(dlog::syncStart(101+before)==end-1);
  if (fault!=PreviousPartial && fault!=PreviousCorrupt && fault!=CurrentCorrupt && fault!=Overlap) {
    assert(read(0)==101);
    assert(dlog::syncStart(0)==end-500);
  }
}
}
int main() {
  // A fresh run per scenario, without test-only reset APIs in firmware.
  unsigned errors=0;
  for(unsigned i=0;i<NextScenario;++i) {
    const auto child=fork();
    assert(child>=0);
    if (!child) { exercise(Scenario(i)); _exit(0); }
    int status=0;
    assert(waitpid(child,&status,0)==child);
    if (!WIFEXITED(status) || WEXITSTATUS(status)) {
      fprintf(stderr,"failed rotation scenario %u\n",i);
      ++errors;
    }
  }
  printf("%u of %u rotation scenarios passed\n",NextScenario-errors,unsigned(NextScenario));
  return errors?1:0;
}
