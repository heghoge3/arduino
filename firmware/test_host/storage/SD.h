#pragma once
// Host-only byte store for storage.cpp. Faults affect one operation.
#include <algorithm>
#include <cstring>
#include <map>
#include <string>
#include <vector>

using String = std::string;
inline bool fakePsram=true;
inline void* ps_malloc(size_t n) { return fakePsram ? malloc(n) : nullptr; }
constexpr int CARD_NONE = 0;
constexpr const char* FILE_READ = "r";
constexpr const char* FILE_WRITE = "w";
constexpr const char* FILE_APPEND = "a";

struct FakeSD {
  using Bytes = std::vector<uint8_t>;
  std::map<String,Bytes> data;
  int failSeek=0, shortRead=0, shortWrite=0;
  unsigned shortCsv=0;
  bool loseWrite=false;
  String missOnce;
  size_t partial=0;
  unsigned reads=0, attempts=0, seeks=0, dropOnWrite=0;
  bool refuseFurtherWrites=false, underreport=false;
  bool begin(int,int,int) { return true; }
  int cardType() { return 1; }
  uint64_t totalBytes() { return 1024u*1024*1024; }
  uint64_t usedBytes() { return 1024u*1024; }
  bool exists(const char* path) {
    if (missOnce==path) { missOnce.clear(); return false; }
    return data.count(path);
  }
  void mkdir(const char*) {}
  void rename(const char*,const char*) {}
  struct File {
    Bytes* bytes;
    FakeSD& sd;
    size_t pos;
    explicit operator bool() const { return bytes; }
    size_t size() const { return bytes?bytes->size():0; }
    bool seek(size_t at) {
      ++sd.seeks;
      if (sd.failSeek && !--sd.failSeek) return false;
      pos=at; return true;
    }
    int read(uint8_t* dst,size_t n) {
      ++sd.reads;
      if (pos>=size()) return 0;
      n=std::min(n,size()-pos);
      if (sd.shortRead && !--sd.shortRead) --n;
      memcpy(dst,bytes->data()+pos,n);
      pos+=n; return int(n);
    }
    size_t write(const uint8_t* src,size_t n) {
      ++sd.attempts;
      if (sd.dropOnWrite && !--sd.dropOnWrite) return n;
      if (sd.refuseFurtherWrites) return 0;
      if (sd.loseWrite) { sd.loseWrite=false; return n; }
      if (sd.shortWrite && !--sd.shortWrite) return 0;
      if (sd.partial) { n=sd.partial; sd.partial=0; }
      if (pos+n>size()) bytes->resize(pos+n);
      memcpy(bytes->data()+pos,src,n);
      pos+=n;
      if (sd.underreport && n) { sd.underreport=false; return n-1; }
      return n;
    }
    size_t println(const char* line="") {
      if (sd.shortCsv) { --sd.shortCsv; return 0; }
      const String s=String(line)+"\r\n";
      return write(reinterpret_cast<const uint8_t*>(s.data()),s.size());
    }
    void close() { bytes=nullptr; }
    void flush() {}
    String readString() { return {}; }
    void print(const char*) {}
    void printf(const char*,...) {}
    File& operator=(File other) { bytes=other.bytes; pos=other.pos; return *this; }
  };
  File open(const char* path,const char* mode) {
    if (*mode=='r' && !exists(path)) return {nullptr,*this,0};
    auto& b=data[path];
    if (*mode=='w') b.clear();
    return {&b,*this,*mode=='a'?b.size():0};
  }
};
using File=FakeSD::File;
inline FakeSD SD;
