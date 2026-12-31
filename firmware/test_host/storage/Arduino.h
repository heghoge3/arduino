#pragma once
#include "../Arduino.h"
#include <cassert>
#include "pins.h"

constexpr int INPUT=0;
inline bool csHigh=false,csDriven=false,csShorted=false;
inline bool csPulled=false,csDropsWhenDriven=false;
inline unsigned csOutputCount=0,csWeakReads=0,csWaitUs=0;
inline void digitalWrite(int pin,int level) {
  assert(pin==PIN_SD_CS && level==HIGH);
  csHigh=true;
}
inline void pinMode(int pin,int mode) {
  assert(pin==PIN_SD_CS && (mode==INPUT || mode==INPUT_PULLUP || (mode==OUTPUT && csHigh)));
  csDriven=mode==OUTPUT;
  csPulled=mode==INPUT_PULLUP;
  if (csDriven) ++csOutputCount;
  if (csPulled) csWaitUs=0;
}
inline int digitalRead(int pin) {
  assert(pin==PIN_SD_CS && (csDriven || csPulled));
  if (csPulled) {
    assert(csWaitUs>=250);
    ++csWeakReads;
    return csShorted ? LOW : HIGH;
  }
  return csHigh && !csShorted && !csDropsWhenDriven ? HIGH : LOW;
}
inline void delayMicroseconds(unsigned us) { if (csPulled) csWaitUs+=us; }
