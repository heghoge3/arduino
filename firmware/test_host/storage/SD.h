#pragma once
// Host-only byte store for storage.cpp. Faults affect one operation.
#include <algorithm>
#include <cstring>
#include <map>
#include <set>
#include <cstdio>
#include <string>
#include <vector>

using String = std::string;
inline bool fakePsram=true;
inline void* ps_malloc(size_t n) { return fakePsram ? malloc(n) : nullptr; }
constexpr int CARD_NONE = 0;
constexpr const char* FILE_READ = "r";
constexpr const char* FILE_WRITE = "w";
constexpr const char* FILE_APPEND = "a";
constexpr int SeekEnd=2;

struct FakeSD {
  using Bytes = std::vector<uint8_t>;
  std::map<String,Bytes> data;
  std::set<String> dirs;
  Bytes directoryHandle;
  bool failMkdir=false;
  int failSeek=0, shortRead=0, shortWrite=0;
  // Arduino-ESP32 2.0.17 caches stat() before fopen. On a newly created
  // file the first size() can be stale. The open stream is still empty.
  size_t newFileSize=0x5a5a5a5a;
  String staleOnly;
  unsigned staleQueries=0, failEnd=0, failPosition=0;
  unsigned shortCsv=0;
  size_t partialCsv=0;
  bool underreportCsv=false;
  unsigned csvOpens=0, csvCloses=0, csvSyncs=0, binaryOpens=0;
  bool singleHandle=false;
  unsigned limitedOpens=0;
  String watchCsv, watchBin;
  bool loseWrite=false;
  String missOnce;
  size_t partial=0;
  unsigned reads=0, attempts=0, seeks=0, dropOnWrite=0;
  bool refuseFurtherWrites=false, underreport=false;
  bool begin(int,int,int) { return true; }
  int cardType() { return 1; }
  uint64_t volume=1024u*1024*1024,occupied=1024u*1024;
  unsigned totalCalls=0,usedCalls=0,failAt=0;
  uint64_t totalBytes() { ++totalCalls; return totalCalls+usedCalls==failAt ? 0 : volume; }
  uint64_t usedBytes() { ++usedCalls; return totalCalls+usedCalls==failAt ? 0 : occupied; }
  bool exists(const char* path) {
    if (missOnce==path) { missOnce.clear(); return false; }
    return data.count(path)||dirs.count(path);
  }
  bool mkdir(const char* path) {
    if (failMkdir || data.count(path)) return false;
    if (dirs.insert(path).second) changed();
    return true;
  }
  struct Cut {};
  unsigned mutations=0,cutAfter=0,failRename=0,failCreate=0,failRemove=0;
  void changed() {
    if (++mutations==cutAfter) throw Cut{};
  }
  bool rename(const char* from,const char* to) {
    if ((failRename && !--failRename) || !data.count(from) || data.count(to)) return false;
    data[to]=std::move(data[from]);
    data.erase(from);
    changed();
    return true;
  }
  bool remove(const char* path) {
    if ((failRemove && !--failRemove) || !data.erase(path)) return false;
    changed();
    return true;
  }
  struct File {
    Bytes* bytes;
    FakeSD& sd;
    size_t pos;
    bool directory=false;
    bool stale=false;
    size_t cachedSize=0;
    File();
    File(Bytes* b, FakeSD& owner, size_t offset, bool dir=false) :
        bytes(b), sd(owner), pos(offset), directory(dir) {}
    File(const File&)=default;
    bool watched() const { return bytes && !sd.watchCsv.empty() && bytes==&sd.data[sd.watchCsv]; }
    bool isDirectory() const { return directory; }
    explicit operator bool() const { return bytes; }
    size_t size() const {
      if (bytes && stale) { ++sd.staleQueries; return cachedSize; }
      return bytes?bytes->size():0;
    }
    bool seek(size_t at,int origin) {
      if (!bytes || directory || origin!=SeekEnd || at || (sd.failEnd && !--sd.failEnd)) return false;
      pos=bytes->size();
      return true;
    }
    size_t position() const {
      if (sd.failPosition && !--sd.failPosition) return SIZE_MAX;
      return pos;
    }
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
      stale=false;
      ++sd.attempts;
      if (sd.dropOnWrite && !--sd.dropOnWrite) return n;
      if (sd.refuseFurtherWrites) return 0;
      if (sd.loseWrite) { sd.loseWrite=false; return n; }
      if (sd.shortWrite && !--sd.shortWrite) return 0;
      if (sd.partial) { n=sd.partial; sd.partial=0; }
      if (pos+n>size()) bytes->resize(pos+n);
      memcpy(bytes->data()+pos,src,n);
      pos+=n;
      sd.changed();
      if (sd.underreport && n) { sd.underreport=false; return n-1; }
      return n;
    }
    size_t println(const char* line="") {
      if (sd.shortCsv) { --sd.shortCsv; return 0; }
      if (sd.partialCsv) { sd.partial=sd.partialCsv; sd.partialCsv=0; }
      if (sd.underreportCsv) { sd.underreport=true; sd.underreportCsv=false; }
      const String s=String(line)+"\r\n";
      return write(reinterpret_cast<const uint8_t*>(s.data()),s.size());
    }
    void close() { if (watched()) ++sd.csvCloses; bytes=nullptr; }
    void flush() { if (watched()) ++sd.csvSyncs; }
    String readString() { return String(bytes->begin(),bytes->end()); }
    size_t print(const char* text) { return write(reinterpret_cast<const uint8_t*>(text),strlen(text)); }
    template<class... Args> size_t printf(const char* fmt,Args... args) {
      char line[128];
      const int n=snprintf(line,sizeof(line),fmt,args...);
      return n>0 && size_t(n)<sizeof(line)?print(line):0;
    }
    File& operator=(File other) { bytes=other.bytes; pos=other.pos; directory=other.directory;
      stale=other.stale; cachedSize=other.cachedSize; return *this; }
  };
  File open(const char* path,const char* mode) {
    if (*mode=='r' && !exists(path)) return {nullptr,*this,0};
    if (dirs.count(path)) return {*mode=='r'?&directoryHandle:nullptr,*this,0,true};
    if (*mode=='w' && failCreate && !--failCreate) return {nullptr,*this,0};
    if (*mode=='a' && watchBin==path) {
      if (singleHandle && csvOpens>csvCloses) { ++limitedOpens; return {nullptr,*this,0}; }
      ++binaryOpens;
    }
    if (watchCsv==path) ++csvOpens;  // Includes tail reads, as does close().
    const bool absent=!data.count(path);
    const bool created=*mode=='a' && absent;
    auto& b=data[path];
    const auto previous=b.size();
    if (created) changed();
    if (*mode=='w') { b.clear(); changed(); }
    File result(&b,*this,*mode=='a'?b.size():0);
    result.stale=(created || *mode=='w') && (staleOnly.empty() || staleOnly==path);
    result.cachedSize=absent ? newFileSize : previous;
    return result;
  }
};
using File=FakeSD::File;
inline FakeSD SD;
inline FakeSD::File::File() : bytes(nullptr),sd(SD),pos(0) {}
