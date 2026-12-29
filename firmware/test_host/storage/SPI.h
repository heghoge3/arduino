#pragma once
struct FakeSPI {
  void begin(int,int,int,int) {}
  operator int() const { return 1; }
};
inline FakeSPI SPI;
