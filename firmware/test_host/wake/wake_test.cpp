#include <cassert>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <initializer_list>
namespace {
constexpr int ESP_SLEEP_WAKEUP_TIMER=1, ESP_SLEEP_WAKEUP_EXT0=2, ESP_SLEEP_WAKEUP_EXT1=3;
constexpr int PIN_BTN_A=1,PIN_BTN_B=2;
bool on,diagnostic,lit;
uint64_t raw;
unsigned reads;
int pin;
const char* logged;
#define LOGD(module,fmt,value) (logged=(value))
#define LOGW(...) ((void)0)
uint64_t esp_sleep_get_ext1_wakeup_status() { ++reads; return raw; }
uint64_t esp_rtc_get_time_us() { return 100; }
namespace dlog {
struct Counters { unsigned wakeTimer,wakeButton,wakeMotion; } data;
Counters& counters() { return data; }
}
namespace sensors {
struct Trial { bool sleeping() const { return diagnostic; } };
Trial trial() { return {}; }
}
namespace powergate {
bool switchOn() { return on; }
[[maybe_unused]] uint64_t sliderWakeMask() { return 8; }
}
struct Chip { const char* getChipModel() const { return "ESP32-S3"; } } ESP;
namespace ui { void begin(bool cold,int key,bool,const char* text) {
  pin=key;
  assert(cold ? text && !strcmp(text,"ESP32-S3") : !text);
} }
namespace gps { void begin() {} }
namespace backlight { void set(bool value) { lit=value; } }

void run(int wake,bool cold) {
  const bool rtcOk=true;
  reads=0;
  lit=false;
  pin=-2;
  logged="";
  dlog::data={};
  #include "display.inc"
  (void)wakeUs;
  if (!cold) {
    #include "count.inc"
  }
  #include "button.inc"
  const bool ext=wake==ESP_SLEEP_WAKEUP_EXT1;
  const bool key=ext && (raw&6);
  assert(lit==(on && (cold || diagnostic || key)));
  assert(pin==(key ? (raw&2?1:2) : -1));
  assert(dlog::data.wakeTimer==unsigned(!cold && wake==ESP_SLEEP_WAKEUP_TIMER));
  assert(dlog::data.wakeMotion==unsigned(!cold && wake==ESP_SLEEP_WAKEUP_EXT0));
  assert(dlog::data.wakeButton==unsigned(!cold && key));
  assert(reads==unsigned(ext));
  if (!cold && ext && (raw&8) && !key) assert(!strcmp(logged,"ползунок"));
}
}
int main() {
  for(int wake=0;wake<4;++wake)
    for(raw=0;raw<32;raw+=2)
      for(bool power : {false,true})
        for(bool trial : {false,true})
          for(bool cold : {false,true}) {
            on=power; diagnostic=trial;
            run(wake,cold);
          }
  puts("PASS: 512 wake combinations including slider, both buttons, timer, motion and unknown masks");
}
