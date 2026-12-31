#include <initializer_list>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <cassert>
#include <cmath>
#include "setting_store.h"
#include "hike_target.h"

struct Preferences {
  bool begin() { _started=true; return true; }
 protected:
  bool _started=false;
  uint32_t _handle=28;
};
enum {ESP_OK=0, ESP_ERR_NVS_NOT_FOUND=0x1102};
unsigned calls=0, errors=0;
char message[128];
#define log_e(...) do { ++errors; snprintf(message,sizeof(message),__VA_ARGS__); } while(0)
int result=0;
size_t returned=0;
hike::TargetRecord anchor(123,42,{600000000,160000000},1);
float value=0.87f;
int nvs_get_blob(uint32_t handle,const char* key,void* destination,size_t* size) {
  assert(handle==28 && destination);
  ++calls;
  const bool target=!strcmp(key,"navNext");
  assert(*size==(target?sizeof(anchor):sizeof(value)));
  // Even if data was copied, a subsequent non-OK return must win.
  if (target) memcpy(destination,&anchor,*size);
  else memcpy(destination,&value,*size);
  *size=returned;
  return result;
}
#include "boot_preferences.h"

int main() {
  BootPreferences store;
  auto optional=store.optionalBlobs();
  hike::TargetRecord point;
  assert(!hike::readTarget(optional,"navNext",point));
  assert(!calls && !errors);
  store.begin();
  for(int status:std::initializer_list<int>{ESP_OK,ESP_ERR_NVS_NOT_FOUND,0x1103,0x110b,0x110c,-1}) {
    result=status;
    for(returned=0;returned<=sizeof(anchor)+1;returned++) {
      unsigned before=errors;
      const bool ok=hike::readTarget(optional,"navNext",point);
      assert(ok==(!status && returned==sizeof(anchor)));
      if (ok) assert(point==anchor);
      assert(errors-before==unsigned(!ok && status!=ESP_ERR_NVS_NOT_FOUND));
      if(errors>before) assert(strstr(message,"navNext"));
      before=errors;
      const float parsed=settingstore::readFloat(optional,"stride",.75f);
      const bool complete=!status && returned==sizeof(value);
      assert(parsed==(complete?value:.75f));
      assert(errors-before==unsigned(!complete && status!=ESP_ERR_NVS_NOT_FOUND));
      if(errors>before) assert(strstr(message,"stride"));
    }
  }
  assert(calls==264 && errors==218);
  puts("PASS: 264 optional startup reads, 44 missing defaults, 218 malformed or failed, 2 valid");
}
