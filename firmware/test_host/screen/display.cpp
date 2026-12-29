#include "ui.h"
#include "device_lcd.h"
#include "compass_lcd.h"
#include "compass_usb.h"
#include "options_lcd.h"
#include "motion_lcd.h"
#include "screen_return.h"
#include "lcd_power.h"
#include "power.h"
#include "sound_events.h"
#include <cassert>
#include <cstdio>
#include <cstring>
#include <array>
#include <vector>

Persist P;
Settings S{};
Snapshot N{};
hike::State H{};
using Frame=std::array<uint8_t,1024>;
using Key=screeninput::Button;
using hike::Page;

struct Board {
  uint32_t ms=1000;
  bool a=false,b=false,on=false,soft=false,fail=false,connected=false,calibrating=false;
  unsigned sent=0,opens=0,closes=0,powers=0;
  uint32_t onAt=0;
  Frame shown{};
  std::vector<ui::Sound> sounds;
} board;

constexpr int PIN_BTN_A=1,PIN_BTN_B=2,INPUT_PULLUP=2,LOW=0;
#define RTC_DATA_ATTR
uint32_t millis(){return board.ms;}
uint64_t esp_rtc_get_time_us(){return 1000000000ULL+uint64_t(board.ms)*1000;}
uint64_t esp_timer_get_time(){return uint64_t(board.ms)*1000;}
void pinMode(int,int){}
int digitalRead(int key){return !(key==PIN_BTN_A?board.a:board.b);}
#define strlcpy(dst,src,cap) std::snprintf(dst,cap,"%s",src)

namespace clockx { bool trusted(){return true;} }
namespace gps { bool fixFresh(){return N.fix;} }
namespace powergate {
bool switchOn(){return true;}
bool available(){return true;}
bool sliderProfile(){return true;}
}
namespace sensors {
void displayTransfer(bool,bool){}
const motionprobe::Trial& trial(){static motionprobe::Trial t{};return t;}
motionprobe::History& motionHistory(){static motionprobe::History h{};return h;}
}
namespace compassusb {
void openPage(bool){++board.opens;}
void closePage(){++board.closes;board.calibrating=false;}
bool pageCalibrating(){return board.calibrating;}
Result pageAction(compasspage::Action,bool){return Result::Done;}
compasspage::View pageView(bool){return {};}
float navigationHeading(){return NAN;}
}
namespace radio {
bool connected(){return board.connected;}
bool secured(){return false;}
bool pairingOpen(){return false;}
bool windowOpen(){return false;}
bool live(){return false;}
}
namespace storage {
marks::Recent recentMarks(uint32_t){return {};}
}
namespace backlight {
bool on(){return board.on;}
bool sleep(){return !board.on;}
}
uint8_t buildChecks(proto::Check*){return 0;}
bool saveDeviceOption(options::Item,uint16_t){return false;}
const navigation::Track& navigationTrack(){static navigation::Track t;return t;}
const navigation::Coordinate* navigationTarget(){return nullptr;}
const navigation::Coordinate* navigationTargetPreview(){return nullptr;}
bool navigationTargetPrepared(){return false;}

namespace ui {
void beginSound(){}
void stopSound(){}
void play(Sound id){if(id!=Sound::None)board.sounds.push_back(id);}
namespace {
U8G2 oled;
struct LcdBackend {
  bool powered(){return board.on;}
  bool powerOn(){board.on=true;board.onAt=millis();++board.powers;return true;}
  void powerOff(){board.on=false;}
  bool settled(){return board.on && millis()-board.onAt>=LCD_POWER_SETTLE_MS;}
  uint32_t now(){return millis();}
  unsigned frames=0,softAcks=0;
  bool gm=true;
  uint8_t probe(){assert(settled());return board.soft?0:0x3f;}
  bool nacksOnly(){return board.soft;}
  bool initialize(uint8_t){return true;}
  bool initializeSoft(){return true;}
  bool gmTransfer(bool,bool){
    assert(settled());
    if(board.fail)return false;
    ++board.sent;
    memcpy(board.shown.data(),oled.getBufferPtr(),board.shown.size());
    return true;
  }
} lcdBackend;
#include "ui.inc"

namespace {
Key poll(uint32_t delta,bool a=false,bool b=false,bool blocked=false){
  board.ms+=delta;
  board.a=a;board.b=b;
  const auto event=ui::poll(blocked);
  return blocked?event:ui::menuButton(event);
}

void start(hike::Phase phase=hike::ACTIVE,bool soft=false,uint32_t base=1000) {
  ui::sleep();
  board={};board.soft=soft;board.ms=base;P=Persist();S=Settings{};N={};H={};
  H.id=100;
  H.phase=phase;
  P.recording=phase==hike::ACTIVE;
  N.now=1798459200;
  N.env={true,16.5f,16.5f,55,1009,75,0};
  N.pwr={true,3.90f,65,70,false};
  S.screenS=15;
  ui::begin(true);
  assert(board.on && !board.sent);
  assert(poll(499)==Key::NONE && !board.sent);
  assert(poll(1)==Key::NONE && board.sent==1);
}
}
namespace {
void stableScreens() {
  for (bool soft : {false,true}) for (unsigned seconds : {10,15,30,60}) {
    start(hike::ACTIVE,soft,UINT32_MAX-4000);
    ui::g_controls.setTimeout(seconds*1000);
    const auto home=board.shown;
    for (unsigned t=1;t<seconds;++t) {
      assert(poll(1000)==Key::NONE);
      ui::draw(true);
      assert(home==board.shown && board.on);
    }
    assert(board.sent==(soft?seconds/5:1));
    assert(poll(1000)==Key::NONE && !board.on && !ui::screenActive());
    const unsigned before=board.sent;
    assert(poll(100,true)==Key::NONE);
    assert(poll(30,true)==Key::NONE && board.on && board.sent==before);
    assert(poll(500,true)==Key::NONE && board.sent==before+1 && board.shown==home);
    assert(board.sounds.empty());
  }
}
void changedPixels() {
  for (bool soft : {false,true}) {
    start(hike::ACTIVE,soft);
    auto check=[&]() {
      const auto before=board.shown;
      const auto sent=board.sent;
      poll(1000);
      ui::draw(true);
      assert(board.shown!=before && board.sent==sent+1);
    };
    ++N.pwr.pct; check();
    N.now+=60; check();
    P.alerts.update(N.now,proto::AL_SD_ERROR); check();
    P.alerts.update(N.now+1,0); check();
    N.spoof=true; check();
    N.spoof=false; check();
    N.env.tempCorr+=1; check();
    ui::g_menu.page=Page::Phone;
    ui::draw();
    board.connected=true; check();
    const unsigned sent=board.sent;
    board.fail=true;
    board.connected=false;
    ui::draw(true);
    assert(!board.on && board.sent==sent && !ui::g_displayOk);
    board.fail=false;
    ui::draw(true);
    assert(!board.on && board.sent==sent);
  }
}
}

int main(){
  u8g2_Setup_st7567_jlx12864_f(ui::oled.getU8g2(),U8G2_R0,u8x8_dummy_cb,u8x8_dummy_cb);
  ui::oled.clearBuffer();
  stableScreens();
  changedPixels();
  puts("PASS: screen timeout, wake, unchanged and live pixels, transmission failure");
}
