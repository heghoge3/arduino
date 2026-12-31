#pragma once

// ESP32 Arduino 2.x enables output immediately in pinMode(OUTPUT).
// Preload /CS before enabling its driver and before SCK or MOSI can move.
namespace sdbus {
template<class Pins, class Spi>
bool start(Pins& pins, Spi& spi, int clock, int miso, int mosi, int select) {
  pins.high(select);
  pins.output(select);
  if (!pins.isHigh(select)) {
    pins.release(select);
    return false;
  }
  spi.begin(clock,miso,mosi,select);
  // SDFS::begin calls spi.begin() again without explicit pins. Never let it
  // fall back to default board pins after a failed explicit configuration.
  return spi.bus()!=nullptr;
}
}
