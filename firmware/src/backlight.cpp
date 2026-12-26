#include "backlight.h"
#include "lcd_backlight.h"
#include "pins.h"
#include "config.h"
#include <Arduino.h>
#include <driver/rtc_io.h>

namespace backlight {
namespace {
constexpr gpio_num_t pin = static_cast<gpio_num_t>(PIN_LCD_BACKLIGHT);
struct Output {
  uint32_t now() { return millis(); }
  bool prepareOff() {
    // Preload gate HIGH before output enable / release of retained OFF.
    return rtc_gpio_is_valid_gpio(pin) && rtc_gpio_init(pin) == ESP_OK &&
           rtc_gpio_set_level(pin, lcdbacklight::levelFor(false)) == ESP_OK &&
           rtc_gpio_set_direction(pin, RTC_GPIO_MODE_OUTPUT_ONLY) == ESP_OK;
  }
  bool releaseHold() { return rtc_gpio_hold_dis(pin) == ESP_OK; }
  bool write(bool on) { return rtc_gpio_set_level(pin, lcdbacklight::levelFor(on)) == ESP_OK; }
  bool holdOff() { return rtc_gpio_hold_en(pin) == ESP_OK; }
} output;
lcdbacklight::Driver<Output> driver(output);
}
bool begin() { return driver.begin(); }
bool on() { return driver.on(); }
bool set(bool on) { return driver.set(on); }
uint32_t settleRemainingMs() { return driver.settleRemainingMs(LCD_POWER_SETTLE_MS); }
bool sleep() { return driver.sleep(); }
}
