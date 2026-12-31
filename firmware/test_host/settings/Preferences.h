#pragma once
#include <cassert>
#include <cstdint>
#include <cstring>
#include <map>
#include <string>
#include <vector>

// Synthetic, typed keys only. A negative acknowledgement can arrive either
// before or after a write took effect. Simulated power loss is at a key boundary.
struct Preferences {
  enum Type { U8, U16, I16, U32, Blob };
  enum Fault { None, Refuse, LostAck, NoChange, Unreadable, PowerLoss };
  struct Cut {};
  struct Entry {
    Type type;
    std::vector<uint8_t> bytes;
  };
  std::map<std::string,Entry> data;
  std::vector<std::string> writes;
  std::map<std::string,unsigned> changes;
  std::string denyRead,denyWrite;
  unsigned hit=0,reads=0;
  Fault fault=None;
  bool available=true;
  bool begin(const char*,bool) { return available; }
  void restart() {
    hit=reads=0;
    writes.clear();
    changes.clear();
    denyRead.clear();
    denyWrite.clear();
    fault=None;
    available=true;
  }
  bool isKey(const char* key) { return available && denyRead!=key && data.count(key); }
  size_t put(const char* key,Type type,const void* source,size_t size) {
    writes.push_back(key);
    const auto fail=hit==writes.size()?fault:None;
    if (!available || denyWrite==key || fail==Refuse) return 0;
    if (fail==NoChange) return size;
    const auto* p=static_cast<const uint8_t*>(source);
    // IDF checks existing scalar/blob bytes before adding a new item.
    const std::vector<uint8_t> bytes(p,p+size);
    auto previous=data.find(key);
    if (previous==data.end() || previous->second.type!=type || previous->second.bytes!=bytes) ++changes[key];
    data[key]={type,bytes};
    if (fail==PowerLoss) throw Cut{};
    if (fail==Unreadable) denyRead=key;
    return fail==LostAck?0:size;
  }
  size_t get(const char* key,Type type,void* out,size_t cap) {
    ++reads;
    if (!isKey(key)) return 0;
    const auto& entry=data.at(key);
    if (entry.type!=type || entry.bytes.size()>cap) return 0;
    memcpy(out,entry.bytes.data(),entry.bytes.size());
    return entry.bytes.size();
  }
  auto& optionalBlobs() { return *this; }
  size_t getBytesLength(const char* key) {
    return isKey(key) && data.at(key).type==Blob ? data.at(key).bytes.size():0;
  }
  size_t getBytes(const char* k,void* p,size_t n) { return get(k,Blob,p,n); }
  size_t putBytes(const char* k,const void* p,size_t n) { return put(k,Blob,p,n); }
  size_t putUChar(const char* k,uint8_t v) { return put(k,U8,&v,1); }
  size_t putUShort(const char* k,uint16_t v) { return put(k,U16,&v,2); }
  size_t putShort(const char* k,int16_t v) { return put(k,I16,&v,2); }
  size_t putULong(const char* k,uint32_t v) { return put(k,U32,&v,4); }
  size_t putFloat(const char* k,float v) { return putBytes(k,&v,4); }
  size_t putBool(const char* k,bool v) { return putUChar(k,v); }
  uint8_t getUChar(const char* k,uint8_t v) { get(k,U8,&v,1); return v; }
  uint16_t getUShort(const char* k,uint16_t v) { get(k,U16,&v,2); return v; }
  int16_t getShort(const char* k,int16_t v) { get(k,I16,&v,2); return v; }
  uint32_t getULong(const char* k,uint32_t v) { get(k,U32,&v,4); return v; }
  float getFloat(const char* k,float v) { getBytes(k,&v,4); return v; }
  bool getBool(const char* k,bool v) { return getUChar(k,v)==1; }
};
