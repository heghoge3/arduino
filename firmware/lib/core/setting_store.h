#pragma once
#include <stdint.h>
#include <stddef.h>
#include <string.h>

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

// Preferences::getFloat copies a short blob over part of its fallback.
// Reject the entire value when it is not exactly one complete float.
template<class Store>
float readFloat(Store& store,const char* key,float fallback) {
  float value;
  return store.getBytes(key,&value,sizeof(value))==sizeof(value) ? value:fallback;
}

// The existing NVS layout stores a command in up to three independent
// keys. Do not publish live values until the complete group reads back.
struct Edit {
  enum Type : uint8_t { U8, U16, Float };
  const char* key;
  Type type;
  uint32_t before,after;

  static uint32_t bits(float value) {
    static_assert(sizeof(float)==sizeof(uint32_t),"Unexpected NVS float width");
    uint32_t result;
    memcpy(&result,&value,sizeof(result));
    return result;
  }
  static Edit real(const char* key,float from,float to) {
    return {key,Float,bits(from),bits(to)};
  }
  template<class Store>
  bool matches(Store& store,uint32_t expected) const {
    if (type==U8) return store.getUChar(key,uint8_t(~expected))==expected;
    if (type==U16) return store.getUShort(key,uint16_t(~expected))==expected;
    uint32_t value=0;
    return store.getBytes(key,&value,sizeof(value))==sizeof(value) && value==expected;
  }
  template<class Store>
  bool write(Store& store,uint32_t value) const {
    if (type==U8) return store.putUChar(key,uint8_t(value))==1;
    if (type==U16) return store.putUShort(key,uint16_t(value))==2;
    return store.putBytes(key,&value,sizeof(value))==sizeof(value);
  }
};

template<class Store,size_t N>
bool commit(Store& store,const Edit (&edits)[N]) {
  bool changed[N]={};
  for (size_t i=0;i<N;++i) {
    const auto& edit=edits[i];
    if (edit.matches(store,edit.after)) continue;
    changed[i]=true;
    if (edit.write(store,edit.after) && edit.matches(store,edit.after)) continue;
    // Best effort for ordinary I/O failures. Never rewrite a key that no
    // longer contains our value. An interrupted group needs an explicit retry.
    for (size_t j=i+1;j>0;--j) {
      const auto& e=edits[j-1];
      if (changed[j-1] && e.before!=e.after && e.matches(store,e.after))
        e.write(store,e.before);
    }
    return false;
  }
  return true;
}
} // namespace settingstore
