#include "Arduino.h"
#include "SD.h"
#include "dlog.h"
#include <cassert>
#include <sys/wait.h>
#include <unistd.h>
namespace storage { bool sdOk() { return true; } }
namespace clockx {
uint32_t t=1790000000;
bool trusted() { return false; }
uint32_t now() { return t; }
}
namespace {
void exercise(size_t cut,unsigned fault) {
  const uint32_t first=clockx::t;
  dlog::begin(0);
  dlog::attachStorage();
  size_t records=0;
  auto emit=[&]() {
    LOGI(M_SYS,"next");
    dlog::flush();
    assert(dlog::pending()==0 && SD.records["/logs/all.bin"].size()==100*(++records));
  };
  for (auto time : {first,first+86400,0u}) {
    clockx::t=time;
    char day[12]="nodate";
    if(time) logbuf::dayName(time,day,sizeof(day));
    auto& txt=SD.records[std::string("/logs/")+day+".log"];
    txt={'a','b','c','\n'};
    std::string text="start 1234567890\r\n";
    txt.insert(txt.end(),text.begin(),text.begin()+cut);
    auto expected=txt;
    auto failures=dlog::counters().sdFail;
    if(fault) {
      refuseRead=fault==1;
      refuseFileSeek=fault==2?&txt:nullptr;
      if(fault==3) { shortFile=&txt; shortLimit=0; }
      LOGI(M_SYS,"during failure");
      dlog::flush();
      ++records;
      assert(txt==expected && dlog::counters().sdFail==failures+1);
      refuseRead=false; refuseFileSeek=nullptr;
    }
    emit();
    if(expected.back()!='\n') expected.push_back('\n');
    assert(txt.size()>expected.size() && std::equal(expected.begin(),expected.end(),txt.begin()));
    auto current=Bytes(txt.begin()+expected.size(),txt.end());
    assert(current.front()!='\n' && current.back()=='\n');
    assert(std::count(current.begin(),current.end(),'\n')==1);
    auto io=ioCalls;
    emit();
    assert(ioCalls-io==5); // No tail reread on every batch.
    assert(txt.size()==expected.size()+current.size()*2);
  }
  assert(dlog::flushForShutdown());
}
}
int main() {
  unsigned n=0;
  for(unsigned fault : {0,1,2,3}) for(size_t cut=0;cut<=18;++cut) {
    auto pid=fork();
    assert(pid>=0);
    if(!pid) { exercise(cut,fault); _exit(0); }
    int status=0;
    assert(waitpid(pid,&status,0)==pid && WIFEXITED(status) && WEXITSTATUS(status)==0);
    n+=3;
  }
  printf("PASS: %u daily restarts/date changes including nodate, read/seek/zero-write faults\n",n);
}
