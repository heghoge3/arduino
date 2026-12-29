#pragma once
// Reuse the firmware settings fixture across the short-lived Preferences handles.
#define Preferences TypedStore
#include "../settings/Preferences.h"
#undef Preferences

inline TypedStore flash;
struct Preferences {
 protected:
  uint32_t _handle=0;
 public:
  bool begin(const char* key,bool) {
    assert(!strcmp(key,"compass"));
    _handle=flash.available;
    return _handle!=0;
  }
  void end() { _handle=0; }
  bool isKey(const char* key) { return flash.isKey(key); }
  size_t getBytesLength(const char* key) { return flash.getBytesLength(key); }
  size_t getBytes(const char* k,void* p,size_t n) { return flash.getBytes(k,p,n); }
  size_t putBytes(const char* k,const void* p,size_t n) { return flash.putBytes(k,p,n); }
  uint8_t getUChar(const char* k,uint8_t v) { return flash.getUChar(k,v); }
  size_t putUChar(const char* k,uint8_t v) { return flash.putUChar(k,v); }
};
