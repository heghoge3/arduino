#ifdef V2_START_GUARD
#include "guard_boot.h"
#include <Arduino.h>
#include <esp_attr.h>
#include <Wire.h>
#include <nvs.h>
#include <nvs_flash.h>
#include <esp_partition.h>
#include <cstring>
#include <esp32-hal-spi.h>
#include <soc/soc.h>
#include <soc/rtc_cntl_reg.h>
#include <driver/gpio.h>
#include <esp_sleep.h>
#include <esp_rom_sys.h>
#include <esp_timer.h>
#include "backlight.h"
#include "config.h"
#include "pins.h"
#include "power.h"
#include "radio.h"
#include "power_profile.h"
#include "ui.h"

// NVS init boundary
// Arduino 2.0.17 and NimBLE 1.4.x auto-format the default partition on
// these two init errors. Preserve failure, never signal success or allow
// that fallback during diagnosis. Retain the original first error even
// if another component attempts to initialise NVS again.
namespace {
constexpr int NotStarted = -2;
int firstNvsInit = NotStarted;
}
extern "C" esp_err_t __real_nvs_flash_init();
extern "C" esp_err_t __wrap_nvs_flash_init() {
  const esp_err_t status=__real_nvs_flash_init();
  int expected=NotStarted;
  __atomic_compare_exchange_n(&firstNvsInit,&expected,int(status),false,__ATOMIC_RELAXED,__ATOMIC_RELAXED);
  if (status==ESP_ERR_NVS_NO_FREE_PAGES || status==ESP_ERR_NVS_NEW_VERSION_FOUND) return ESP_FAIL;
  return status;
}
// End of NVS init boundary

// In IDF 4.4 a failed page read may surface as NVS_NOT_FOUND, even
// on the next lookup. Remember the original I/O fault before NVS
// interprets it. Do not retry, write, log or change the returned status.
namespace {
uint32_t nvsReadFault = 0;
bool nvsReadFailed() {
  return __atomic_load_n(&nvsReadFault,__ATOMIC_RELAXED)!=0;
}
esp_err_t observeRead(const esp_partition_t* part, esp_err_t status) {
  if (status!=ESP_OK && part && part->type==ESP_PARTITION_TYPE_DATA &&
      part->subtype==ESP_PARTITION_SUBTYPE_DATA_NVS && !strcmp(part->label,"nvs"))
    __atomic_store_n(&nvsReadFault,1u,__ATOMIC_RELAXED);
  return status;
}
}
extern "C" esp_err_t __real_esp_partition_read(const esp_partition_t*,size_t,void*,size_t);
extern "C" esp_err_t __real_esp_partition_read_raw(const esp_partition_t*,size_t,void*,size_t);
extern "C" esp_err_t __wrap_esp_partition_read(const esp_partition_t* part,size_t off,void* dst,size_t len){
  return observeRead(part,__real_esp_partition_read(part,off,dst,len));
}
extern "C" esp_err_t __wrap_esp_partition_read_raw(const esp_partition_t* part,size_t off,void* dst,size_t len){
  return observeRead(part,__real_esp_partition_read_raw(part,off,dst,len));
}

static_assert(POWER_SLIDER && !POWER_SLIDER_BENCH, "guard requires the real V2 slider");
namespace guardedboot {
using startguard::Phase;
namespace {
// Dedicated key in the existing diagnostics namespace. Do not initialize,
// repair or erase the NVS partition here. A missing key means first use.
struct Store {
  uint8_t load() {
    if (nvsReadFailed()) return 0xff;
    nvs_handle_t h;
    esp_err_t err=nvs_open("diag",NVS_READONLY,&h);
    if (err!=ESP_OK && nvsReadFailed()) return 0xff;
    if (err==ESP_ERR_NVS_NOT_FOUND) return 0;
    if (err!=ESP_OK) return 0xff;
    uint8_t raw=0;
    err=nvs_get_u8(h,"startV1",&raw);
    nvs_close(h);
    if (nvsReadFailed()) return 0xff;
    if (err==ESP_ERR_NVS_NOT_FOUND) return 0;
    return err==ESP_OK ? raw : 0xff;
  }
  bool save(uint8_t value) {
    if (nvsReadFailed()) return false;
    nvs_handle_t h;
    if (nvs_open("diag",NVS_READWRITE,&h)!=ESP_OK) return false;
    bool ok=!nvsReadFailed() && nvs_set_u8(h,"startV1",value)==ESP_OK &&
            !nvsReadFailed() && nvs_commit(h)==ESP_OK;
    nvs_close(h);
    return ok && !nvsReadFailed();
  }
};
Store store;
startguard::Guard<Store> guard(store);

RTC_NOINIT_ATTR startguard::Trace trace;

bool release(Phase phase) {
  if (startguard::rtcPhase(phase)) {
    if (trace.get()!=phase) return false;
    // A surviving nested trace can refine a persistent 05. Only the exact
    // previously validated NVS value authorizes clearing that record.
    if (guard.resumeInterrupted() && !guard.release()) return false;
  } else if (!guard.release()) return false;
  trace.mark(Phase::Clear);
  return true;
}

bool released() {
  return powergate::switchOn() && digitalRead(PIN_BTN_A) && digitalRead(PIN_BTN_B);
}

// Park without a timer. No polling of the card, updates of the boot
// counters or automatic retries. The next press only wakes the notice.
bool rest() {
  constexpr gpio_num_t pins[]={gpio_num_t(PIN_BTN_A),gpio_num_t(PIN_BTN_B),
                              gpio_num_t(PIN_POWER_SWITCH)};
  if (!released()) { delay(25); return false; }
  bool ok=powergate::retainForSleep() && backlight::sleep() &&
          esp_sleep_pd_config(ESP_PD_DOMAIN_RTC_PERIPH, ESP_PD_OPTION_ON)==ESP_OK;
  for (auto pin:pins) ok=ok && gpio_wakeup_enable(pin,GPIO_INTR_LOW_LEVEL)==ESP_OK;
  const bool armed=ok && esp_sleep_enable_gpio_wakeup()==ESP_OK;
  const bool woke=armed && released() && esp_light_sleep_start()==ESP_OK;
  if (armed) esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_GPIO);
  for (auto pin:pins) gpio_wakeup_disable(pin);
  // Release the retained OFF before a subsequent LCD wake.
  backlight::begin();
  const bool press=woke || !released();
  delay(20);
  return press;
}

// P0 includes the panel supply, bus init and the first frame. Repeating
// any of them just to show the warning could cause another cold reset.
// A wake signal alone is insufficient: require a fresh, stable single key.
enum class Request { None, Code, Panel };
Request darkRequest(bool usbWindow, uint32_t since) {
  const uint32_t start=millis();
  while (millis()-start<100) {
    if (!released()) { delay(20); return Request::None; }
    delay(10);
  }
  // Light sleep can disconnect the native USB port. After a code
  // request leave time to attach the monitor and press A again.
  while (usbWindow && millis()-since<15000 && released()) delay(10);
  while (released()) rest();
  const bool a=!digitalRead(PIN_BTN_A), b=!digitalRead(PIN_BTN_B);
  if (!powergate::switchOn() || a==b) return Request::None;
  const uint32_t pressed=millis();
  do {
    delay(10);
    if (!powergate::switchOn() || (!digitalRead(PIN_BTN_A))!=a ||
        (!digitalRead(PIN_BTN_B))!=b) return Request::None;
  } while (millis()-pressed<60);
  return a ? Request::Code : Request::Panel;
}

[[noreturn]] void stop(Phase phase, bool wireReady) {
  // Sample once before the LCD loop. Never acknowledge or configure the
  // watchdog. A clear flag does not exclude a reset before this code ran.
  const bool swdFlag=(REG_READ(RTC_CNTL_SWD_CONF_REG) & RTC_CNTL_SWD_RESET_FLAG)!=0;
  const uint8_t reason=uint8_t(esp_reset_reason());
  const uint8_t raw=uint8_t(esp_rom_get_reset_reason(0));
  const int init=__atomic_load_n(&firstNvsInit,__ATOMIC_RELAXED);
  const bool readError=nvsReadFailed();
  // Fit the whole record in 64 bytes even for a failed init. A host can
  // miss the first line. Reprint only when the user requests the code.
  const auto report=[&] {
    Serial.printf("GUARD %s reset=%u ROM=%02X SWD=%u init=%X v%u.%u.%u%s\n",
      startguard::label(phase),unsigned(reason),unsigned(raw),unsigned(swdFlag),unsigned(init),
      unsigned(FW_MAJOR),unsigned(FW_MINOR),unsigned(FW_PATCH),readError ? " rd=ERR" : "");
  };
  report();
  pinMode(PIN_BTN_A,INPUT_PULLUP);
  pinMode(PIN_BTN_B,INPUT_PULLUP);
  digitalWrite(PIN_GPS_EN,HIGH);
  pinMode(PIN_GPS_EN,OUTPUT);
  digitalWrite(PIN_BUZZER,LOW);
  pinMode(PIN_BUZZER,OUTPUT);
  // A failure before the first Wire setup can hide a previous P0.
  // Requesting USB evidence must still work without powering the LCD.
  const bool protectPanel=phase==Phase::Prepare || (phase==Phase::Fault && !wireReady);
  bool dark=protectPanel, usbWindow=false;
  uint32_t lastCode=0;
  bool show=true;
  bool cleared=false;
  for (;;) {
    if (!powergate::switchOn()) {
      ui::guardOff();
      delay(40);
      if (powergate::releaseSliderHold()) {
        // USB can keep the chip alive. No automatic reboot on reassertion.
        while (!powergate::switchOn()) delay(40);
        powergate::restoreSliderHold();
      }
      dark=dark || protectPanel;
      usbWindow=false;
      show=true;
      continue;
    }
    if (dark) {
      const Request request=darkRequest(usbWindow,lastCode);
      if (request==Request::None) continue;
      if (request==Request::Code) {
        report();
        lastCode=millis();
        usbWindow=true;
        continue;
      }
      usbWindow=false;
      show=true;
    }
    if (!show) {
      show=rest();
      continue;
    }
    // A failed gate must not trap a user behind an unavailable LCD.
    // Leave the marker untouched. Only a fresh B can request another try.
    if (!backlight::set(true)) { dark=true; continue; }
    dark=protectPanel;
    const auto settle=backlight::settleRemainingMs();
    if (settle) delay(settle);
    if (!powergate::switchOn()) continue;
    if (!wireReady) {
      wireReady=Wire.begin(PIN_SDA,PIN_SCL,100000);
      if (wireReady) Wire.setTimeOut(50);
    }
    bool visible=wireReady && ui::guardNotice(phase);
    const uint32_t start=millis();
    startguard::Retry retry(start);
    startguard::InfoKey infoKey(start);
    bool showingInfo=false;
    while (powergate::switchOn() && millis()-start<15000) {
      const bool a=!digitalRead(PIN_BTN_A);
      const bool b=!digitalRead(PIN_BTN_B);
      if (infoKey.update(millis(),a,b)) {
        // The monitor can attach after the first line. Even if the LCD
        // transaction failed, A can still repeat it. Never retry blind.
        if (!visible || phase==Phase::Fault) {
          report();
        } else {
          showingInfo=!showingInfo;
          if (showingInfo) report();
          const startguard::Info info{reason,raw,uint32_t(esp_timer_get_time()/1000000),swdFlag};
          visible=ui::guardNotice(phase,showingInfo ? &info : nullptr);
        }
        retry=startguard::Retry(millis());
      } else if (visible && !showingInfo && phase!=Phase::Fault &&
                 retry.update(millis(),true,a,b) && powergate::switchOn()) {
        if (cleared || release(phase)) {
          cleared=true;
          ui::guardOff();
          // The slider may have changed during the flash commit. Let OFF
          // release HOLD instead of starting another boot. If USB keeps the
          // CPU alive, require a fresh gesture after ON without rewriting NVS.
          if (powergate::switchOn()) ESP.restart();
          break;
        }
        phase=Phase::Fault;
        if (powergate::switchOn()) ui::guardNotice(phase);
      }
      delay(10);
    }
    ui::guardOff();
    show=false;
  }
}
}
void inspect(bool cold) {
  // Runs on warm boots as well, before settings, logBoot or BLE. Fail
  // closed if a framework update silently bypasses the linker wrapper.
  const int status=__atomic_load_n(&firstNvsInit,__ATOMIC_RELAXED);
  if (status!=ESP_OK || nvsReadFailed()) {
    stop(Phase::Fault,false);
  }
  const Phase phase=guard.inspect(cold);
  // A normal timer or key wake isn't evidence of an interrupted call.
  const Phase previous=cold ? trace.get() : Phase::Clear;
  if (phase==Phase::Resume &&
      (previous==Phase::Recover || previous==Phase::Window || previous==Phase::Camp))
    stop(previous,false);
  if (phase!=Phase::Clear) stop(phase,false);
  if (previous!=Phase::Clear) stop(previous,false);
  trace.mark(Phase::Clear);
  // A hard loss of power can also erase RTC evidence. Protect the sensor
  // and display setup before either the I2C bus or logBoot() is started.
  if (cold && !guard.enter(Phase::Prepare)) stop(Phase::Fault,false);
}
Phase mark(Phase phase) {
  const Phase previous=trace.get();
  trace.mark(phase);
  return previous;
}
void enter(Phase phase) {
  if (!guard.enter(phase)) {
    if (phase==Phase::Clear) {
      // The window may already be open when the last flash write fails.
      radio::disconnect();
      radio::shutdown();
    }
    stop(Phase::Fault,true);
  }
}
}

// SPIClass::begin routes the three pads in order in Arduino-ESP32 2.0.17.
// Keep stock pin routing. Persist a boundary only while cold-starting the
// SD bus. The same calls on timer wakes or unrelated buses are transparent.
extern "C" void __real_spiAttachSCK(spi_t*,int8_t);
extern "C" void __real_spiAttachMISO(spi_t*,int8_t);
extern "C" void __real_spiAttachMOSI(spi_t*,int8_t);

extern "C" void __wrap_spiAttachSCK(spi_t* spi,int8_t pin) {
  if (pin==PIN_SD_SCK && guardedboot::guard.routing()) guardedboot::enter(startguard::Phase::Clock);
  __real_spiAttachSCK(spi,pin);
}
extern "C" void __wrap_spiAttachMISO(spi_t* spi,int8_t pin) {
  if (pin==PIN_SD_MISO && guardedboot::guard.routing()) guardedboot::enter(startguard::Phase::Input);
  __real_spiAttachMISO(spi,pin);
}
extern "C" void __wrap_spiAttachMOSI(spi_t* spi,int8_t pin) {
  if (pin==PIN_SD_MOSI && guardedboot::guard.routing()) guardedboot::enter(startguard::Phase::Output);
  __real_spiAttachMOSI(spi,pin);
}
#endif
