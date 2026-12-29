#pragma once
#include <cstdio>
#include <string>
#include <sys/stat.h>
#include <unistd.h>

// Isolated temporary files, using the stdio calls behind Arduino ESP32 VFS.
// Process exits model interruption between returned operations, not torn FAT.
inline const char* FILE_READ="r";
inline const char* FILE_APPEND="a";
constexpr int SeekEnd=SEEK_END;
struct File {
  FILE* handle=nullptr;
  explicit operator bool() const { return handle!=nullptr; }
  bool isDirectory() const { return false; }
  const char* name() const { return ""; }
  File openNextFile() { return {}; }
  bool seek(size_t at,int origin=SEEK_SET) { return handle && !fseek(handle,long(at),origin); }
  size_t position() const { return size_t(ftell(handle)); }
  size_t size() const {
    struct stat s{};
    return handle && !fstat(fileno(handle),&s)?size_t(s.st_size):0;
  }
  size_t read(uint8_t* bytes,size_t n) { return fread(bytes,1,n,handle); }
  size_t write(const uint8_t* bytes,size_t n) { return fwrite(bytes,1,n,handle); }
  void close() { if (handle) fclose(handle); handle=nullptr; }
};
struct TempSD {
  int cut=0;
  std::string root;
  bool exists(const char* p) { return !access((root+p).c_str(),F_OK); }
  bool mkdir(const char* p) { return !::mkdir((root+p).c_str(),0700); }
  bool rename(const char* a,const char* b) {
    if (exists(b) || std::rename((root+a).c_str(),(root+b).c_str())) return false;
    if (cut==3) _exit(33);
    return true;
  }
  bool remove(const char* p) {
    if (cut==1) _exit(31);
    if (std::remove((root+p).c_str())) return false;
    if (cut==2) _exit(32);
    return true;
  }
  File open(const char* p,const char* mode=FILE_READ) {
    return {fopen((root+p).c_str(),mode)};
  }
};
inline TempSD SD;
