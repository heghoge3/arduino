#pragma once
#include "../Arduino.h"
#include <cassert>
#include <string>

constexpr int INPUT=0, SERIAL_8N1=8;
struct Uart {
  std::string input;
  size_t cursor=0;
  bool running=false;
  unsigned starts=0, stops=0;
  void setRxBufferSize(size_t) {}
  void begin(int baud,int,int,int) { assert(!running && baud==9600); running=true; ++starts; }
  void end() { assert(running); running=false; ++stops; input.clear(); cursor=0; }
  bool available() const { assert(running); return cursor<input.size(); }
  char read() { return input.at(cursor++); }
  void write(char) {}
  void write(const uint8_t*,size_t) {}
};
inline Uart Serial1,Serial;

#ifdef FAKE_SENSORS
constexpr double PI = 3.141592653589793;
long random(long, long);
#endif
