#include "boot_report.h"
#include "logbuf.h"
#include <cassert>
#include <cstdarg>
#include <map>
#include <string>
#include <vector>

using esp_reset_reason_t=int;
using esp_err_t=int;
using nvs_handle_t=unsigned;
constexpr int ESP_OK=0,ESP_ERR_NVS_NOT_FOUND=1,NVS_READWRITE=1;
constexpr int ESP_RST_POWERON=1, ESP_RST_PANIC=4, ESP_RST_INT_WDT=5,
              ESP_RST_TASK_WDT=6, ESP_RST_WDT=7, ESP_RST_BROWNOUT=9;
constexpr unsigned FW_MAJOR=0,FW_MINOR=1,FW_PATCH=62;
struct Scenario {
  int reason=1,rom=1;
  bool open=false,refuseOpen=false,refuseCommit=false;
  unsigned sets=0,failAt=0,commits=0;
  unsigned opens=0, stats=0, badPageAt=0;
  bool masked=false;
  std::string badKey;
  std::map<std::string,uint32_t> counters;
  std::vector<std::string> log;
} state;
struct nvs_stats_t{};
int nvs_get_stats(const char* part,nvs_stats_t* out) {
  assert(!part && out);
  return state.masked || ++state.stats==state.badPageAt ? 2 : ESP_OK;
}
int esp_reset_reason(){return state.reason;}
int esp_rom_get_reset_reason(int cpu){assert(cpu==0);return state.rom;}
int nvs_open(const char* key,int mode,nvs_handle_t *handle){
  assert(std::string(key)=="diag" && mode==NVS_READWRITE && !state.open);
  ++state.opens;
  if (state.refuseOpen) return 2;
  state.open=true; *handle=7; return ESP_OK;
}
void nvs_close(nvs_handle_t handle){assert(state.open && handle==7);state.open=false;}
int nvs_get_u32(nvs_handle_t handle,const char* key,uint32_t *value){
  assert(state.open && handle==7);
  if (key==std::string("boots") && state.badKey=="masked") {
    state.masked=true;
    return ESP_ERR_NVS_NOT_FOUND;
  }
  if (key==state.badKey) return 2;
  auto it=state.counters.find(key);
  if (it==state.counters.end()) return ESP_ERR_NVS_NOT_FOUND;
  *value=it->second;
  return ESP_OK;
}
int nvs_set_u32(nvs_handle_t handle,const char* key,uint32_t value){
  assert(state.open && handle==7);
  if (++state.sets==state.failAt) return 2;
  state.counters[key]=value;
  return ESP_OK;
}
int nvs_commit(nvs_handle_t handle){
  assert(state.open && handle==7);
  ++state.commits;
  return state.refuseCommit?2:ESP_OK;
}
namespace dlog {
void log(uint8_t,uint8_t,const char* format,...){
  char buf[128];
  va_list ap;va_start(ap,format);
  int n=vsnprintf(buf,sizeof(buf),format,ap);va_end(ap);
  assert(n>0 && unsigned(n)<=proto::MAX_LOG_TEXT);
  state.log.emplace_back(buf);
}
}
#define LOGE(m, ...) dlog::log(logbuf::ERR,logbuf::m,__VA_ARGS__)
#define LOGI(m, ...) dlog::log(logbuf::INFO,logbuf::m,__VA_ARGS__)
#include "boot.inc"
static void error(){
  assert(!state.open && state.log.size()==1);
  assert(state.log.front().find("NVS ROM=")!=std::string::npos);
}
int main(){
  state={};state.counters={{"boots",101},{"r1",53}};
  state.badKey="masked";
  logBoot();error();
  assert(state.masked && !state.sets && !state.commits);
  assert(state.counters.at("boots")==101 && state.counters.at("r1")==53);
  for(unsigned at=1;at<=4;++at) {
    state={};state.badPageAt=at;
    logBoot();error();
    assert(state.stats==at && state.opens==(at>1 ? 1u:0u));
    assert(state.sets==(at>2 ? at-2:0) && state.commits==0);
  }
  puts("PASS: masked missing counter, 4 invalid page checkpoints");
  for(auto key:{"boots","r1","r4","r5","r6","r7","r9","r0"}) {
    state={};state.badKey=key;
    if (state.badKey=="r0") { state.reason=0; state.rom=0x15; }
    state.counters={{"boots",4302},{"r1",4254},{"r9",2},{key,52}};
    auto original=state.counters;
    logBoot();
    assert(state.counters==original && !state.sets && !state.commits);
    error();
  }
  for(auto key:{"boots","r1"}) {
    state={};state.counters[key]=UINT32_MAX;
    logBoot();error();assert(!state.sets);
  }
  for(int mode=0;mode<4;++mode){
    state={};state.refuseOpen=!mode;state.refuseCommit=mode==3;state.failAt=mode;
    logBoot();error();
  }
  for(int reason=0;reason<=10;reason++){
    state={};state.reason=reason;
    logBoot();
    assert(!state.open && state.sets==2 && state.commits==1);
    assert(state.counters.at("boots")==1 && state.counters.at("r"+std::to_string(reason))==1);
    assert(state.log.size()==2);
    assert(state.log.back().find(reason>=5&&reason<=7?"WDT 1":"WDT 0")!=std::string::npos);
  }
  state={};state.counters={{"boots",101},{"r1",53},{"r9",2}};
  for(unsigned i=0;i<4201;++i) logBoot();
  assert(state.counters.at("boots")==4302 && state.counters.at("r1")==4254);
  assert(state.log.back()=="пит 4254 сбой 0 WDT 0 спад U 2");
  assert(state.commits==4201 && state.sets==8402 && !state.open);
  puts("PASS: 8 read faults, 2 saturated keys, 4 open/write/commit failures, 11 causes, 4201 starts");
}
