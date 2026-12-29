#pragma once
#include "Preferences.h"
extern Preferences g_prefs;
using nvs_handle_t=uint32_t;
using esp_err_t=int;
enum { NVS_READONLY=0,ESP_OK=0,ESP_FAIL=-1,ESP_ERR_NVS_NOT_FOUND=0x1102,ESP_ERR_NVS_TYPE_MISMATCH=0x1103 };
bool openFailed=false;
unsigned opens=0,closes=0;
esp_err_t nvs_open(const char* name,int mode,nvs_handle_t* handle) {
  assert(!strcmp(name,"vabu") && mode==NVS_READONLY);
  if (!g_prefs.available || openFailed) return ESP_FAIL;
  *handle=++opens;
  return ESP_OK;
}
void nvs_close(nvs_handle_t handle) { assert(handle==opens); ++closes; }
esp_err_t status(nvs_handle_t handle,const char* key,Preferences::Type type) {
  assert(handle==opens && opens>closes);
  if (g_prefs.denyRead==key) return ESP_FAIL;
  if (!g_prefs.data.count(key)) return ESP_ERR_NVS_NOT_FOUND;
  return g_prefs.data.at(key).type==type ? ESP_OK:ESP_ERR_NVS_TYPE_MISMATCH;
}
esp_err_t nvs_get_blob(nvs_handle_t handle,const char* key,void* out,size_t* n) {
  auto err=status(handle,key,Preferences::Blob);
  if (err==ESP_OK) {
    if (out) *n=g_prefs.getBytes(key,out,*n);
    else *n=g_prefs.getBytesLength(key);
  }
  return err;
}
esp_err_t nvs_get_u32(nvs_handle_t handle,const char* key,uint32_t* out) {
  auto err=status(handle,key,Preferences::U32);
  if (err==ESP_OK) *out=g_prefs.getULong(key,0);
  return err;
}
esp_err_t nvs_get_u8(nvs_handle_t handle,const char* key,uint8_t* out) {
  auto err=status(handle,key,Preferences::U8);
  if (err==ESP_OK) *out=g_prefs.getUChar(key,0);
  return err;
}
