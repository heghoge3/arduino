#include <cassert>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include "pins.h"

using gpio_num_t=int;
using esp_err_t=int;
enum { ESP_OK=0, ESP_ERR_INVALID_STATE=259, ESP_ERR_TIMEOUT=263,
       GPIO_MODE_INPUT_OUTPUT_OD=7, GPIO_PULLUP_ENABLE=1, SIG_GPIO_OUT_IDX=256 };
struct gpio_config_t { uint64_t pin_bit_mask; int mode, pull_up_en; };
static bool sda=true,scl=true,stuck=false,installed=false,paused=false;
static bool failInit=false, failDeinit=false;
static unsigned timeMs, attempts, calls, probes, logs;
static int nextResult;
uint32_t millis() { return timeMs; }
void delayMicroseconds(unsigned) {}
int gpio_get_level(int pin) { return pin==PIN_SDA ? sda : scl && !stuck; }
void gpio_set_level(int pin,int level) {
  assert(!installed);
  (pin==PIN_SDA ? sda : scl)=level;
}
int gpio_config(gpio_config_t* c) {
  assert(c->mode==GPIO_MODE_INPUT_OUTPUT_OD && c->pull_up_en==GPIO_PULLUP_ENABLE);
  return ESP_OK;
}
void esp_rom_gpio_connect_out_signal(int,int,bool,bool) {}
bool i2cIsInit(int port) { assert(port==0); return installed; }
int i2cDeinit(int port) {
  assert(port==0 && installed);
  if (failDeinit) return ESP_ERR_INVALID_STATE;
  installed=false;
  return ESP_OK;
}
struct {
  bool begin(int d,int c,int hz) {
    ++attempts;
    assert(d==PIN_SDA && c==PIN_SCL && hz==100000);
    installed=!failInit;
    return installed;
  }
  void setTimeOut(unsigned t) { assert(t==50); }
} Wire;
extern "C" {
int i2cWrite(uint8_t,uint16_t,const uint8_t*,size_t,uint32_t);
int i2cRead(uint8_t,uint16_t,uint8_t*,size_t,uint32_t,size_t*);
int i2cWriteReadNonStop(uint8_t,uint16_t,const uint8_t*,size_t,uint8_t*,size_t,uint32_t,size_t*);
int __real_i2cWrite(uint8_t,uint16_t,const uint8_t*,size_t,uint32_t) {
  ++calls;
  return nextResult;
}
int __real_i2cRead(uint8_t,uint16_t,uint8_t*,size_t n,uint32_t,size_t* count) {
  ++calls;
  *count=n;
  return nextResult;
}
int __real_i2cWriteReadNonStop(uint8_t,uint16_t,const uint8_t*,size_t,uint8_t*,size_t n,
                              uint32_t,size_t* count) {
  ++calls;
  *count=n;
  return nextResult;
}
}
#include "i2c_guard.cpp"

static uint32_t g_lastSelftestMs=0,g_lastEnvMs=0;
bool measurementsPaused() { return paused; }
enum { M_SENS };
void message(int,const char*,...) { ++logs; }
#define LOGI message
#define LOGW message
namespace clockx {
bool present=false, connected=true;
bool rtcPresent() { return present; }
void busUnavailable() { present=false; }
void reprobe() { present=connected; }
}
namespace sensors {
struct Presence { bool ina,mpu,bme,bmeIdOk,compass; };
Presence p{};
bool connected=true;
void busUnavailable() { p={}; }
const Presence& presence() { return p; }
void begin(bool cold) {
  assert(!paused && !cold && installed);
  ++probes;
  p={connected,connected,connected,connected,connected};
}
}
#include "service.inc"

int main() {
  i2cguard::begin();
  nextResult=-1; // absent LCD
  assert(__wrap_i2cWrite(0,0x3f,nullptr,0,50)==-1 && !i2cguard::blocked());
  nextResult=ESP_ERR_TIMEOUT;
  size_t count=8;
  assert(__wrap_i2cWriteReadNonStop(0,0x68,nullptr,0,nullptr,8,50,&count)==ESP_ERR_TIMEOUT);
  assert(!count && calls==2 && i2cguard::blocked());
  nextResult=0;
  count=12;
  assert(__wrap_i2cRead(0,0x69,nullptr,12,50,&count)==ESP_ERR_TIMEOUT && !count);
  assert(__wrap_i2cWrite(0,0x40,nullptr,0,50)==ESP_ERR_TIMEOUT && calls==2);
  assert(__wrap_i2cRead(1,0x69,nullptr,12,50,&count)==0 && count==12 && calls==3);
  serviceSensorBus();
  assert(logs==1 && attempts==1 && !probes);
  stuck=true;
  for (timeMs=1;timeMs<=500;++timeMs) serviceSensorBus();
  assert(attempts==2 && installed && !probes && logs==1 && sda && scl);
  stuck=false;
  failDeinit=true;
  timeMs=1500;
  serviceSensorBus();
  assert(installed && attempts==2 && i2cguard::blocked());
  failDeinit=false;
  failInit=true;
  timeMs=3500;
  serviceSensorBus();
  assert(!installed && attempts==3 && !probes);
  failInit=false;
  clockx::connected=sensors::connected=false;
  timeMs=7500;
  serviceSensorBus();
  assert(installed && attempts==4 && probes==1 && i2cguard::blocked());
  assert(i2cguard::reason().cause==i2chealth::Fault::NoReply);
  clockx::connected=sensors::connected=true;
  timeMs=15500;
  serviceSensorBus();
  assert(installed && probes==2 && sensors::p.ina && clockx::present);
  assert(!i2cguard::blocked() && logs==2 && g_lastSelftestMs==timeMs);
  paused=true;
  timeMs+=40000;
  i2cguard::noReply();
  serviceSensorBus();
  timeMs+=500;
  serviceSensorBus();
  assert(!i2cguard::blocked() && probes==2 && clockx::present);
  puts("PASS: HAL, zero reads, other port, held SCL, HAL faults, empty scan, recovery, pause");
}
