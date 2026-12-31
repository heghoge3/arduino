#include "fixture.h"
int main() {
  dlog::begin(0);
  dlog::attachStorage();
  char day[12], path[32];
  logbuf::dayName(clockx::now(),day,sizeof(day));
  snprintf(path,sizeof(path),"/logs/%s.log",day);
  auto& stats=dlog::counters();
  auto& txt=SD.records[path];
  auto& bin=SD.records["/logs/all.bin"];
  const auto emit=[](){ LOGI(M_SYS,"sample"); };
  emit();
  dlog::flush();
  const auto row=txt;
  assert(row.size()>=30 && !stats.sdFail && writes==2 && row.back()=='\n');
  unsigned count=1;
  refuseOpen=path;
  for(unsigned i=0;i<5;i++) { emit(); ++count; }
  dlog::flush();
  assert(stats.sdFail==1 && !dlog::pending() && bin.size()==count*100 && txt==row);
  refuseOpen.clear();
  for(size_t cut=0;cut<row.size();++cut) {
    auto before=txt.size();
    shortFile=&txt;
    shortLimit=cut;
    emit(); emit();
    count+=2;
    dlog::flush();
    assert(stats.sdFail==cut+2 && !dlog::pending() && bin.size()==count*100);
    assert(txt.size()==before+cut+(cut?1:0)+row.size());
    assert(std::equal(row.begin(),row.end(),txt.end()-row.size()));
    assert(txt[txt.size()-row.size()-1]=='\n');
  }
  shortFile=&txt;
  shortLimit=4;
  emit();
  dlog::flush();
  emit();
  assert(dlog::flushForShutdown());
  assert(txt[txt.size()-row.size()-1]=='\n');
  assert(std::equal(row.begin(),row.end(),txt.end()-row.size()));
  assert(bin.size()==(count+2)*100 && dlog::syncEnd()==count+2);
  assert(stats.sdFail==row.size()+2);
  printf("PASS: missing daily file and %zu short writes, next line separated, %u binary records intact\n",
         row.size(),count+2);
}
