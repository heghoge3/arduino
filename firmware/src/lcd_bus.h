#pragma once
#include <Arduino.h>
#include <Wire.h>
#include <soc/gpio_reg.h>
#include <soc/gpio_sig_map.h>
#include <soc/gpio_struct.h>

#include "gm12864.h"
#include "pins.h"

namespace lcdbus {
struct WireBus {
  void pauseMs(unsigned ms) { delay(ms); }
  bool write(uint8_t control, const uint8_t* bytes, uint8_t size) {
    Wire.beginTransmission(gm12864::Address);
    const bool queued = Wire.write(control) == 1 && Wire.write(bytes, size) == size;
    return Wire.endTransmission() == 0 && queued;
  }
};

// ESP32-S3, Wire on I2C0. All Wire clients run synchronously on the main loop.
// Borrow only the output routes. Preserve the installed driver, input matrix,
// pull-ups and open-drain configuration, including on early returns.
class ScopedPins {
  static_assert(PIN_SDA < 32 && PIN_SCL < 32, "Use GPIO bank 0");
  static constexpr uint32_t mask = (1u << PIN_SDA) | (1u << PIN_SCL);
  uint32_t dataRoute_, clockRoute_, latch_;
  bool active_ = false;

 public:
  ScopedPins() {
    if (GPIO.func_out_sel_cfg[PIN_SDA].func_sel != I2CEXT0_SDA_OUT_IDX ||
        GPIO.func_out_sel_cfg[PIN_SCL].func_sel != I2CEXT0_SCL_OUT_IDX ||
        !GPIO.pin[PIN_SDA].pad_driver || !GPIO.pin[PIN_SCL].pad_driver ||
        (GPIO.enable & mask) != mask || !scl() || !sda()) return;
    dataRoute_ = GPIO.func_out_sel_cfg[PIN_SDA].val;
    clockRoute_ = GPIO.func_out_sel_cfg[PIN_SCL].val;
    latch_ = GPIO.out & mask;
    GPIO.out_w1ts = mask; // preload both open drains released
    GPIO.func_out_sel_cfg[PIN_SDA].val = SIG_GPIO_OUT_IDX | GPIO_FUNC0_OEN_SEL;
    GPIO.func_out_sel_cfg[PIN_SCL].val = SIG_GPIO_OUT_IDX | GPIO_FUNC0_OEN_SEL;
    active_ = true;
  }
  ScopedPins(const ScopedPins&) = delete;
  ScopedPins& operator=(const ScopedPins&) = delete;
  ~ScopedPins() {
    if (!active_) return;
    GPIO.out_w1ts = mask;
    GPIO.func_out_sel_cfg[PIN_SCL].val = clockRoute_;
    GPIO.func_out_sel_cfg[PIN_SDA].val = dataRoute_;
    GPIO.out_w1tc = mask & ~latch_;
  }
  bool active() const { return active_; }
  uint32_t nowUs() const { return micros(); }
  void pauseMs(unsigned ms) { delay(ms); }
  void waitUs(unsigned us) { delayMicroseconds(us); }
  bool sda() const { return GPIO.in & (1u << PIN_SDA); }
  bool scl() const { return GPIO.in & (1u << PIN_SCL); }
  void sdaLow(bool low) { set(1u << PIN_SDA, low); }
  void sclLow(bool low) { set(1u << PIN_SCL, low); }

 private:
  void set(uint32_t bit, bool low) {
    if (low) GPIO.out_w1tc = bit;
    else GPIO.out_w1ts = bit;
  }
};
}
