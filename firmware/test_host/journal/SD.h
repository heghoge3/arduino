#pragma once
#include <algorithm>
#include <cstdint>
#include <map>
#include <string>
#include <vector>

// Minimal filesystem for dlog.cpp. Tests use synthetic bytes in memory.
constexpr const char* FILE_READ="r";
constexpr const char* FILE_APPEND="a";
using Bytes=std::vector<uint8_t>;
inline size_t partial=0;
inline unsigned writes=0;
struct File {
  Bytes* data=nullptr;
  size_t position=0;
  explicit operator bool() const { return data!=nullptr; }
  const char* name() const { return ""; }
  File openNextFile() { return {}; }
  size_t size() const { return data?data->size():0; }
  bool seek(size_t at) { position=at; return data && at<=size(); }
  size_t read(uint8_t* out,size_t n) {
    if (!data || position>=size()) return 0;
    n=std::min(n,size()-position);
    memcpy(out,data->data()+position,n);
    position+=n;
    return n;
  }
  size_t write(const uint8_t* bytes,size_t n) {
    if (!data) return 0;
    ++writes;
    if (partial) { n=std::min(n,partial); partial=0; }
    data->insert(data->end(),bytes,bytes+n);
    return n;
  }
  void close() { data=nullptr; }
};
struct TestSD {
  std::map<std::string,Bytes> records;
  bool exists(const char* path) { return records.count(path); }
  bool mkdir(const char*) { return true; }
  bool rename(const char* from,const char* to) {
    if (!exists(from)) return false;
    records[to]=records[from]; records.erase(from);
    return true;
  }
  bool remove(const char* path) { return records.erase(path)!=0; }
  File open(const char* path,const char* mode=FILE_READ) {
    if (mode[0]=='r' && !exists(path)) return {};
    return {&records[path],0};
  }
};
inline TestSD SD;
