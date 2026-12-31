#pragma once
#include "Arduino.h"
#include <algorithm>
#include <cstdint>
#include <map>
#include <string>
#include <vector>

// Minimal filesystem for dlog.cpp. Tests use synthetic bytes in memory.
constexpr const char* FILE_READ="r";
constexpr const char* FILE_APPEND="a";
using Bytes=std::vector<uint8_t>;
inline unsigned ioCalls=0, ioUs=0;
inline void (*duringIO)()=nullptr;
inline void operation() {
  ++ioCalls;
  awakeUs+=ioUs;
  if (duringIO) duringIO();
}
inline size_t partial=0;
inline Bytes* refuseFileSeek=nullptr;
inline Bytes* shortFile=nullptr;
inline size_t shortLimit=0;
inline unsigned writes=0;
inline std::string refuseOpen;
enum class Effect { Normal, Refuse, LostAck, NoChange };
inline bool underreport=false, refuseWrite=false, refuseRead=false, refuseSeek=false;
constexpr int SeekEnd=2;
struct File {
  Bytes* data=nullptr;
  size_t pos=0;
  explicit operator bool() const { return data!=nullptr; }
  bool isDirectory() const { return false; }
  const char* name() const { return ""; }
  File openNextFile() { return {}; }
  size_t size() const { return data?data->size():0; }
  bool seek(size_t at,int how=0) { operation(); pos=how==SeekEnd?size()+at:at; return data && data!=refuseFileSeek && !refuseSeek && pos<=size(); }
  size_t position() const { return pos; }
  size_t read(uint8_t* out,size_t n) {
    operation();
    if (!data || refuseRead || pos>=size()) return 0;
    n=std::min(n,size()-pos);
    memcpy(out,data->data()+pos,n);
    pos+=n;
    return n;
  }
  size_t write(const uint8_t* bytes,size_t n) {
    operation();
    if (!data) return 0;
    ++writes;
    if (refuseWrite) return 0;
    if (shortFile==data) {
      n=std::min(n,shortLimit);
      shortFile=nullptr;
    }
    if (partial) { n=std::min(n,partial); partial=0; }
    data->insert(data->end(),bytes,bytes+n);
    if (underreport && n) { underreport=false; return n-1; }
    return n;
  }
  void close() { data=nullptr; }
};
struct TestSD {
  std::map<std::string,Bytes> records;
  Effect removeEffect=Effect::Normal, renameEffect=Effect::Normal;
  unsigned removes=0, renames=0, failReads=0;
  bool failAfterRename=false, failAfterRemove=false;
  std::string denyRead;
  bool exists(const char* path) { operation(); return records.count(path); }
  bool mkdir(const char*) { return true; }
  bool rename(const char* from,const char* to) {
    operation();
    ++renames;
    // FatFs will not move a file over an existing destination.
    if (!exists(from) || exists(to) || renameEffect==Effect::Refuse) return false;
    if (renameEffect!=Effect::NoChange) {
      records[to]=records[from];
      records.erase(from);
    }
    if (failAfterRename) failReads=1;
    return renameEffect!=Effect::LostAck;
  }
  bool remove(const char* path) {
    operation();
    ++removes;
    if (!exists(path) || removeEffect==Effect::Refuse) return false;
    if (removeEffect!=Effect::NoChange) records.erase(path);
    if (failAfterRemove) failReads=1;
    return removeEffect!=Effect::LostAck;
  }
  File open(const char* path,const char* mode=FILE_READ) {
    operation();
    if (mode[0]=='r' && denyRead==path) return {};
    if (mode[0]=='r' && failReads) { --failReads; return {}; }
    if (refuseOpen==path || (mode[0]=='r' && !exists(path))) return {};
    return {&records[path],0};
  }
};
inline TestSD SD;
