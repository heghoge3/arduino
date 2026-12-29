#pragma once
#include <stdint.h>
#include <cstring>
#include <string>
#include <cstdio>

inline uint32_t nowMs;
inline uint32_t millis() { return nowMs; }
struct TestSerial {
  std::string text;
  void println(const char* line) { text+=line; text+='\n'; }
  template<class... Ts> void printf(const char* fmt,Ts... values) {
    char buf[384];
    std::snprintf(buf,sizeof(buf),fmt,values...);
    text+=buf;
  }
};
inline TestSerial Serial;
