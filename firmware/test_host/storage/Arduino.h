#pragma once
#include "../Arduino.h"
#include <cassert>
#include "pins.h"

constexpr int INPUT=0;
inline bool csHigh=false,csDriven=false,csShorted=false;
inline void digitalWrite(int pin,int level) {
  assert(pin==PIN_SD_CS && level==HIGH);
  csHigh=true;
}
inline void pinMode(int pin,int mode) {
  assert(pin==PIN_SD_CS && (mode==INPUT || (mode==OUTPUT && csHigh)));
  csDriven=mode==OUTPUT;
}
inline int digitalRead(int pin) {
  assert(pin==PIN_SD_CS && csDriven);
  return csHigh && !csShorted ? HIGH : LOW;
}
inline void delayMicroseconds(unsigned) {}
