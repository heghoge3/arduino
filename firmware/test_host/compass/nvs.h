#pragma once
#include "Preferences.h"
enum { ESP_OK=0,ESP_FAIL=-1,ESP_ERR_NVS_NOT_FOUND=0x1102,ESP_ERR_NVS_TYPE_MISMATCH=0x1103 };
inline int nvs_get_u8(uint32_t handle,const char* key,uint8_t* value) {
  assert(handle==1 && !strcmp(key,"active"));
  if (flash.denyRead==key) return ESP_FAIL;
  if (!flash.data.count(key)) return ESP_ERR_NVS_NOT_FOUND;
  if (flash.data.at(key).type!=TypedStore::U8) return ESP_ERR_NVS_TYPE_MISMATCH;
  *value=flash.getUChar(key,0xff);
  return ESP_OK;
}
