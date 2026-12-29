#pragma once
#include <stdint.h>

// Preferences returns its fallback on missing keys and read errors. Always
// choose a different fallback so neither condition can acknowledge a write.
// Check the stored value on retries too: a previous write may have completed
// even though its readback failed and the live setting did not change.
namespace settingstore {
template<class Store>
bool write8(Store& store,const char* key,uint8_t value) {
  auto matches=[&] { return store.getUChar(key,uint8_t(~value))==value; };
  return matches() || (store.putUChar(key,value)==1 && matches());
}
template<class Store>
bool write16(Store& store,const char* key,uint16_t value) {
  auto matches=[&] { return store.getUShort(key,uint16_t(~value))==value; };
  return matches() || (store.putUShort(key,value)==2 && matches());
}
template<class Store>
bool writeSigned(Store& store,const char* key,int16_t value) {
  auto matches=[&] { return store.getShort(key,value?0:1)==value; };
  return matches() || (store.putShort(key,value)==2 && matches());
}
} // namespace settingstore
