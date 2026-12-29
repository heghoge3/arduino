#include "Arduino.h"
#include "SD.h"
#include "dlog.h"
#include <cassert>
#include <sys/wait.h>

namespace storage { bool sdOk() { return true; } }
namespace clockx {
bool trusted() { return false; }
uint32_t now() { return 1790000000; }
}

namespace {
constexpr unsigned width=100;
constexpr unsigned rows=2u*1024*1024/width;
void seed(const char* path,unsigned first,unsigned count) {
  File f=SD.open(path,FILE_APPEND);
  assert(f && !f.size());
  for(unsigned i=0;i<count;++i) {
    proto::LogLine row{};
    row.level=logbuf::INFO;
    row.module=logbuf::M_PWR;
    row.time=clockx::now();
    row.seq=first+i;
    uint8_t bytes[width]={};
    bytes[0]=uint8_t(proto::encodeLog(row,bytes+1,width-1));
    assert(bytes[0] && f.write(bytes,width)==width);
  }
  f.close();
}
uint32_t read(unsigned index) {
  uint8_t bytes[width];
  proto::LogLine row{};
  const auto n=dlog::syncRead(index,bytes,sizeof(bytes));
  assert(n && proto::decodeLog(bytes,n,row));
  return row.seq;
}
void restart(int cut) {
  dlog::begin(0);
  dlog::attachStorage();
  const unsigned end=rows+1+(cut==1?3:0);
  assert(dlog::syncEnd()==end && read(end-1)==101+rows);
  LOGI(M_PWR,"after simulated power loss");
  assert(dlog::flushForShutdown());
  assert(read(dlog::syncEnd()-1)==102+rows && read(dlog::syncEnd()-2)==101+rows);
}
void step(int cut,bool after) {
  const pid_t child=fork();
  assert(child>=0);
  if (!child) {
    if (after) {
      restart(cut);
      _exit(0);
    }
    SD.cut=cut;
    seed("/logs/old.bin",98,3);
    seed("/logs/all.bin",101,rows);
    dlog::begin(0);
    dlog::attachStorage();
    LOGI(M_PWR,"on rotation");
    dlog::flush();
    for (unsigned i=0;i<4;i++) { awakeUs+=40000; dlog::serviceRotation(); }
    _exit(1); // Must have interrupted the selected operation by now.
  }
  int status=0;
  assert(waitpid(child,&status,0)==child && WIFEXITED(status));
  assert(WEXITSTATUS(status)==(after?0:30+cut));
}
}
int main(int argc,char** argv) {
  assert(argc==3);
  SD.root=argv[1];
  const int cut=atoi(argv[2]);
  assert(cut>=1 && cut<=3 && SD.mkdir("/logs"));
  step(cut,false);
  step(cut,true);
  printf("PASS: file-backed rotation restart at stage %d\n",cut);
}
