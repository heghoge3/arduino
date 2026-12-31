#include "Arduino.h"
#include "SD.h"
#include "SPI.h"
#include "storage.h"

int main() {
  csShorted=true;
  assert(!storage::begin() && !storage::sdOk());
  assert(!csDriven && SPI.begins==0 && !SD.mutations);
  csShorted=false;
  SPI.available=false;
  assert(!storage::begin() && !storage::sdOk());
  assert(csDriven && SPI.begins==1 && !SD.mutations);
  SPI.available=true;
  assert(storage::begin() && storage::sdOk());
  assert(csDriven && SPI.begins==2 && SD.mutations);
}
