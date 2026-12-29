#pragma once
#include <assert.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

// Model DS3231 register transactions only. No access to real I2C.
struct ClockBus {
  uint8_t reg[128]{}, tx[8]{}, pointer=0;
  bool present=true, failDateWrite=false;
  unsigned writes=0, len=0;
  void beginTransmission(uint8_t addr) {
    assert(addr==0x68);
    len=0;
  }
  void write(uint8_t value) {
    assert(len<sizeof(tx));
    tx[len++]=value;
  }
  void write(const uint8_t* src,size_t size) {
    while (size--) write(*src++);
  }
  int endTransmission(bool =true) {
    if (!present) return 1;
    assert(len && tx[0]+len-1<=sizeof(reg));
    pointer=tx[0];
    if (len>1) {
      if (failDateWrite && !pointer) return 2;
      ++writes;
      memcpy(reg+pointer,tx+1,len-1);
    }
    return 0;
  }
  uint8_t requestFrom(uint8_t addr,uint8_t count) {
    assert(addr==0x68 && pointer+count<=sizeof(reg));
    return present ? count : 0;
  }
  uint8_t read() { return reg[pointer++]; }
};
extern ClockBus Wire;
