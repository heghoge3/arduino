#pragma once
struct FakeSPI {
  unsigned begins=0;
  bool available=true;
  void begin(int,int,int,int) { ++begins; }
  FakeSPI* bus() { return available ? this : nullptr; }
  operator int() const { return 1; }
};
inline FakeSPI SPI;
