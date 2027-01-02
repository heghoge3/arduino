#include "i2c_guard.h"
#include <Arduino.h>
#include <Wire.h>
#include <esp32-hal-i2c.h>
#include <driver/gpio.h>
#include <esp_rom_gpio.h>
#include <soc/gpio_sig_map.h>
#include "pins.h"

namespace {
constexpr gpio_num_t SDA_PIN = gpio_num_t(PIN_SDA);
constexpr gpio_num_t SCL_PIN = gpio_num_t(PIN_SCL);
i2chealth::Guard guard;
struct Hardware {
  uint32_t now() const { return millis(); }
  bool sda() const { return gpio_get_level(SDA_PIN); }
  bool scl() const { return gpio_get_level(SCL_PIN); }
  uint8_t linesLow() const { return (sda() ? 0 : 1) | (scl() ? 0 : 2); }
  void sdaLow(bool low) { gpio_set_level(SDA_PIN,!low); }
  void sclLow(bool low) { gpio_set_level(SCL_PIN,!low); }
  void waitUs(unsigned us) { delayMicroseconds(us); }
  void settle() { waitUs(10); }
  int timeout() const { return ESP_ERR_TIMEOUT; }
  bool driverError(int r) const { return r == ESP_ERR_INVALID_STATE; }
} hw;

template<class Run>
esp_err_t checked(uint8_t port, uint16_t addr, size_t* count, Run run) {
  if (port != 0) return run();
  const int rc = i2chealth::transfer(guard,hw,addr,run);
  if (rc != ESP_OK && count) *count = 0;
  return rc;
}
}

// Arduino-ESP32 2.x Wire keeps ownership of its own mutex, buffers and
// repeated START state. Do not recover, log or reenter Wire under its lock.
extern "C" {
decltype(i2cWrite) __real_i2cWrite;
decltype(i2cRead) __real_i2cRead;
decltype(i2cWriteReadNonStop) __real_i2cWriteReadNonStop;
esp_err_t __wrap_i2cWrite(uint8_t port,uint16_t addr,const uint8_t* buf,size_t n,uint32_t ms) {
  return checked(port,addr,nullptr,[&]{return __real_i2cWrite(port,addr,buf,n,ms);});
}
esp_err_t __wrap_i2cRead(uint8_t port,uint16_t addr,uint8_t* buf,size_t n,uint32_t ms,size_t* count) {
  return checked(port,addr,count,[&]{return __real_i2cRead(port,addr,buf,n,ms,count);});
}
esp_err_t __wrap_i2cWriteReadNonStop(uint8_t port,uint16_t addr,const uint8_t* tx,size_t nt,
                                    uint8_t* rx,size_t nr,uint32_t ms,size_t* count) {
  return checked(port,addr,count,[&]{return __real_i2cWriteReadNonStop(port,addr,tx,nt,rx,nr,ms,count);});
}
}

namespace i2cguard {
void begin() {
  if (!Wire.begin(PIN_SDA,PIN_SCL,100000))
    guard.fail(millis(),{i2chealth::Fault::Driver,0,hw.linesLow(),0});
  Wire.setTimeOut(50);
}
bool blocked() { return guard.blocked(); }
bool due() { return guard.due(millis()); }
i2chealth::Failure reason() { return guard.reason(); }
uint32_t retryMs() { return guard.retryMs(); }
void noReply() {
  guard.fail(millis(),{i2chealth::Fault::NoReply,0,hw.linesLow(),0});
}
bool recover() {
  if (!due()) return false;
  guard.startProbe(millis());
  // Detach only the I2C0 HAL driver. Keep Wire buffers and mutex intact.
  if (i2cIsInit(0) && i2cDeinit(0) != ESP_OK) {
    guard.fail(millis(),{i2chealth::Fault::Driver,0,hw.linesLow(),0});
    return false;
  }
  // Release the latches before routing the pads to GPIO. Never drive high.
  hw.sdaLow(false);
  hw.sclLow(false);
  gpio_config_t c{};
  c.pin_bit_mask = (1ULL<<PIN_SDA) | (1ULL<<PIN_SCL);
  c.mode = GPIO_MODE_INPUT_OUTPUT_OD;
  c.pull_up_en = GPIO_PULLUP_ENABLE;
  const bool configured = gpio_config(&c)==ESP_OK;
  if (configured) {
    esp_rom_gpio_connect_out_signal(PIN_SDA,SIG_GPIO_OUT_IDX,false,false);
    esp_rom_gpio_connect_out_signal(PIN_SCL,SIG_GPIO_OUT_IDX,false,false);
  }
  const bool clear = configured && i2chealth::clear(hw);
  // Restore Wire routing even after a failed clear. begin() also retries
  // allocating buffers if initial startup itself failed.
  begin();
  if (!clear) {
    guard.fail(millis(),{configured ? i2chealth::Fault::Lines : i2chealth::Fault::Driver,0,hw.linesLow(),0});
  }
  return !blocked();
}
}
