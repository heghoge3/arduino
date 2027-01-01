#include "ui.h"
#include "device_lcd.h"
#include "compass_lcd.h"
#include "compass_usb.h"
#include "options_lcd.h"
#include "motion_lcd.h"
#include "screen_return.h"
#include "lcd_power.h"
#include "gm12864.h"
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

enum class Tap { None, Header, Row, After, HeaderRelease, RowRelease };
struct Board {
  Tap tap=Tap::None;
  uint32_t ms=1000;
  bool a=false,b=false,on=false,soft=false,fail=false,connected=false,calibrating=false;
  unsigned sent=0,opens=0,closes=0,powers=0;
  unsigned data=0,full=0;
  uint32_t onAt=0,epoch=0;
  bool secured=false,pairing=false;
  marks::Recent recent{};
  unsigned scans=0;
  bool hasTarget=false;
  navigation::Coordinate target{};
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
compasspage::View pageView(bool){
  compasspage::View v{};
  v.state=board.calibrating?compasspage::State::Collecting:compasspage::State::Bearing;
  v.degrees=127;
  return v;
}
float navigationHeading(){return NAN;}
}
namespace radio {
bool connected(){return board.connected;}
uint32_t clientEpoch(){return board.epoch;}
bool secured(){return board.secured;}
bool pairingOpen(){return board.pairing;}
bool windowOpen(){return false;}
bool live(){return false;}
}
namespace storage {
marks::Recent recentMarks(uint32_t){++board.scans;return board.recent;}
}
namespace backlight {
bool on(){return board.on;}
bool sleep(){return !board.on;}
}
uint8_t buildChecks(proto::Check*,bool,uint32_t*,uint32_t*){return 0;}
bool saveDeviceOption(options::Item,uint16_t){return false;}
const navigation::Track& navigationTrack(){static navigation::Track t;return t;}
const navigation::Coordinate* navigationTarget(){return board.hasTarget?&board.target:nullptr;}
const navigation::Coordinate* navigationTargetPreview(){return navigationTarget();}
bool navigationTargetPrepared(){return false;}

namespace ui {
void beginSound(){}
void stopSound(){}
bool play(Sound id){if(id!=Sound::None)board.sounds.push_back(id); return id!=Sound::None;}
namespace {
U8G2 oled;
struct LcdBackend {
  bool powered(){return board.on;}
  int fault=0; // 1 ambiguous probe, 2 failed init, 3 gate
  bool powerOn(){if(fault==3)return false;board.on=true;board.onAt=millis();++board.powers;return true;}
  void powerOff(){board.on=false;}
  bool settled(){return board.on && millis()-board.onAt>=LCD_POWER_SETTLE_MS;}
  uint32_t now(){return millis();}
  unsigned frames=0,softAcks=0;
  bool gm=true;
  uint8_t probe(){assert(settled());return board.soft||fault==1?0:0x3f;}
  bool nacksOnly(){return board.soft && fault!=1;}
  bool initialize(uint8_t){return fault!=2;}
  bool initializeSoft(){return fault!=2;}
  bool gmTransfer(bool,bool,gm12864::BeforePage beforePage=nullptr,const uint8_t* previous=nullptr){
    assert(settled());
    if(board.fail)return false;
    struct Bus {
      size_t pos=0,page=0,high=0,transmitted=0;
      bool write(uint8_t kind,const uint8_t* bytes,uint8_t size) {
        if (kind!=0x40) {
          assert(!kind && size==1);
          if ((*bytes&0xf0)==0xb0) page=*bytes&15;
          else if ((*bytes&0xf0)==0x10) high=*bytes&15;
          else {
            assert(*bytes<16 && page<8 && high<8);
            pos=128*page+16*high+*bytes;
          }
          return true;
        }
        assert(pos+size<=board.shown.size());
        memcpy(board.shown.data()+pos,bytes,size);
        transmitted+=size;
        pos+=size;
        // First stripe has no pause row. Three stripes show the full row.
        if (pos==128 && (board.tap==Tap::Header || board.tap==Tap::HeaderRelease)) board.a=true;
        if (pos==384 && (board.tap==Tap::Row || board.tap==Tap::RowRelease)) board.a=true;
        return true;
      }
    } bus;
    assert(gm12864::frame(bus,oled.getBufferPtr(),beforePage,previous));
    assert(!memcmp(board.shown.data(),oled.getBufferPtr(),board.shown.size()));
    assert(bus.transmitted && bus.transmitted<=1024);
    if (!previous) assert(bus.transmitted==1024);
    board.data+=bus.transmitted;
    board.full+=(bus.transmitted==1024);
    if (board.tap!=Tap::None) board.ms+=100;
    if (board.tap==Tap::HeaderRelease || board.tap==Tap::RowRelease) board.a=false;
    board.tap=Tap::None;
    ++board.sent;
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
void firstFrameBeforeHikeRecovery() {
  for (bool soft : {false,true}) {
    ui::sleep();
    board={}; board.soft=soft; P=Persist(); S=Settings{}; N={}; H={};
    H.phase=hike::ACTIVE;
    P.recording=false;
    S.screenS=15;
    ui::begin(true,-1,false,"ESP32-S3");
    assert(poll(500)==Key::NONE && board.sent==1 && ui::g_splashVisible);
    const auto first=board.shown;
    ui::oled.clearBuffer();
    panel::splash(ui::oled,"ESP32-S3");
    assert(!memcmp(first.data(),ui::oled.getBufferPtr(),first.size()));
    P.recording=true;
    ui::draw(true);
    assert(board.sent==2 && !ui::g_splashVisible && first!=board.shown);
  }
}
void kilometerOnThePathPage() {
  for (bool soft : {false,true}) for (bool target : {false,true}) {
    start(hike::ACTIVE,soft);
    board.hasTarget=target;
    ui::g_menu.page=Page::Path;
    P.power.update(N.now,65,12340);
    P.stepDet.setCount(12350);
    P.power.update(++N.now,65,12350);
    assert(P.power.moving());
    for (unsigned km : {1u,10u,100u,999u}) for (unsigned left : {300u,1u}) {
      P.distM=1000*km-left+.9;
      ui::draw(true);
      const auto hint=board.shown;
      const auto count=board.sent;
      ui::draw(true);
      assert(board.sent==count);
      P.recording=false;
      ui::draw(true);
      const auto paused=board.shown;
      P.recording=true;
      H.phase=hike::ENDED;
      ui::draw(true);
      assert(board.shown==paused && paused!=hint);
      H.phase=hike::ACTIVE;
      // The large digits never reach the right caption, even at 998.999.
      char label[32];
      ui::oled.clearBuffer();
      lcd::small(ui::oled);
      snprintf(label,sizeof(label),"До %u км",km);
      lcd::right(ui::oled,21,label);
      lcd::normal(ui::oled);
      snprintf(label,sizeof(label),"%u м",left);
      lcd::right(ui::oled,32,label);
      for (unsigned y=14;y<=34;++y) for (unsigned x=y<=22?80:92;x<128;++x) {
        const unsigned slot=128*(y/8)+x;
        assert(!((hint[slot]^ui::oled.getBufferPtr()[slot]) & (1u<<(y%8))));
      }
    }
    assert(board.sounds.empty());
    assert(poll(15100)==Key::NONE && !board.on);
    const auto sent=board.sent;
    P.distM=5901.;
    ui::draw(true);
    assert(board.sent==sent && !board.on);
  }
}
void durationOnThePathPage() {
  for (bool soft : {false,true}) for (bool target : {false,true}) {
    start(hike::ACTIVE,soft);
    board.hasTarget=target;
    ui::g_menu.page=Page::Path;
    P.distM=1234567.89;
    const uint32_t stopped=N.now+15;
    P.power.update(stopped-1,65,12340);
    P.stepDet.setCount(12350);
    auto tick=[&](uint32_t seconds) {
      N.now=stopped+seconds;
      P.power.update(N.now,65,P.stepDet.count());
      N.rest.observe(P.power,N.now,false);
      ui::draw(true);
    };
    tick(0);
    tick(299);
    assert(!ui::navigationVisible());
    const auto mountain=board.shown;
    auto transfers=board.sent;
    tick(300); // No change of wall-clock minute at this boundary.
    const auto rest=board.shown;
    assert(mountain!=rest && board.sent==transfers+1);
    for (unsigned y=0;y<64;++y) for (unsigned x=0;x<128;++x) {
      if (x>=86 && y>=13 && y<36) continue;
      const unsigned index=128*(y/8)+x;
      assert(!((mountain[index]^rest[index]) & (1u<<(y%8))));
    }
    for (unsigned s=301;s<=308;++s) tick(s);
    assert(board.sent==transfers+1 && board.shown==rest);
    P.recording=false;
    ui::draw(true);
    assert(board.shown==mountain);
    P.recording=true;
    tick(309);
    assert(board.shown==rest);
    H.phase=hike::ENDED;
    ui::draw(true);
    assert(board.shown==mountain && board.sounds.empty());
    H.phase=hike::ACTIVE;
    assert(poll(15100)==Key::NONE && !board.on);
    transfers=board.sent;
    tick(600);
    assert(!board.on && board.sent==transfers);
  }
}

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
void enterReturn() {
  ui::g_menu.page=Page::Track;
  ui::draw();
  ui::menuButton(Key::B_SHORT);
  if (ui::g_menu.page==Page::Target) ui::menuButton(Key::B_SHORT);
  assert(ui::g_menu.page==Page::Return);
}

void recentMarksDuringRedraw() {
  unsigned scans=0,bad=0,total=0;
  for (bool soft : {false,true}) for (bool startEmpty : {false,true})
    for (bool thenEmpty : {false,true}) for (bool target : {false,true}) {
      start(hike::ACTIVE,soft);
      if (!startEmpty) board.recent.entries[0]={41,{600000000,300000000},marks::Landmark::Water};
      enterReturn();
      assert(board.scans==1);
      const auto original=board.shown;
      poll(10,false,true); poll(30,false,true);
      if (thenEmpty) board.recent={}; // no card or a read failure
      else board.recent.entries[0]={42,{610000000,310000000},marks::Landmark::Camp};
      board.hasTarget=target;
      board.target={590000000,290000000};
      for (int i=0;i<12;++i) {
        ++board.target.lat7;
        if (ui::navigationVisible()) ui::draw(); // successful phone target command
      }
      scans+=board.scans;
      ++total;
      bool unexpected=original!=board.shown || board.scans!=1;
      assert(poll(20)==Key::NONE && poll(30)==Key::NONE);
      unexpected|=startEmpty ? ui::g_menu.page!=Page::Path :
          ui::g_menu.page!=Page::MarkRoute || ui::g_menu.recent.current().id!=41;
      bad+=unexpected;
      // A new visit must see the latest verified record, even on a
      // return from the optional active-target page.
      const unsigned before=board.scans;
      enterReturn();
      assert(board.scans==before+1);
      assert(ui::g_menu.recent.current().id==(thenEmpty?0:42));
      // The short wake bookmark keeps the page, never the SD snapshot.
      assert(poll(15100)==Key::NONE && !board.on);
      board.recent.entries[0]={43,{620000000,320000000},marks::Landmark::View};
      poll(10,true); poll(30,true); poll(500,true);
      assert(board.on && ui::g_menu.page==Page::Return && board.scans==before+2);
      assert(ui::g_menu.recent.current().id==43);
    }
  fprintf(stderr,"recent marks: %u unexpected updates in %u cases, %u scans\n",bad,total,scans);
  assert(!bad);
}

void periodicTransfers() {
  for (bool soft : {false,true}) {
    start(hike::ACTIVE,soft,UINT32_MAX-2000);
    assert(board.data==1024 && board.full==1);
    const unsigned startBytes=board.data;
    for (unsigned i=1;i<=12;++i) {
      poll(1000);
      ++N.now;
      N.env.tempCorr+=1;
      ui::draw(true);
      assert(board.full==1+(soft ? i/5 : 0));
    }
    assert(board.sent==13 && board.data-startBytes<12*1024/2);
    printf("LCD soft=%u: 12 changing frames %u / 12288 data bytes, %u full refreshes\n",
           unsigned(soft),board.data-startBytes,board.full-1);
    const auto full=board.full;
    ui::draw(); // explicit action still redraws every byte
    assert(board.full==full+1);
  }
}

void changedPixels() {
  recentMarksDuringRedraw();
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

namespace {
void confirmLocks() {
  struct Scenario {Page page; hike::Phase phase; Key action;};
  for (const auto& action : {Scenario{Page::Finish,hike::ACTIVE,Key::HIKE_FINISH},
                             Scenario{Page::Start,hike::IDLE,Key::HIKE_START},
                             Scenario{Page::Resume,hike::RECOVERY,Key::HIKE_RESUME},
                             Scenario{Page::PowerKeep,hike::ACTIVE,Key::POWER_OPEN},
                             Scenario{Page::PowerEnd,hike::ACTIVE,Key::POWER_FINISH},
                             Scenario{Page::Pair,hike::IDLE,Key::PAIR},
                             Scenario{Page::Mark,hike::ACTIVE,Key::HIKE_MARK}}) {
    for (bool blocked : {true,false}) {
      start(action.phase,true);
      ui::g_menu.page=action.page;
      ui::g_menu.powerAvailable=true;
      ui::draw();
      poll(40,false,false,blocked);
      poll(80);
      poll(10,false,true);
      poll(30,false,true);
      const auto got=poll(1500,false,true);
      assert(got==(blocked?Key::NONE:action.action));
      assert(!ui::g_menu.confirming());
    }
  }
}

Key tapOnTransition(bool soft,bool paused,unsigned origin,Tap tap) {
  start(hike::ACTIVE,soft);
  if (paused) {P.recording=false;poll(10);}
  ui::menuButton(Key::A_SHORT); // main list
  if (origin) {
    ui::menuButton(Key::A_SHORT);
    ui::menuButton(Key::B_SHORT);
    ui::menuButton(origin==1?Key::A_SHORT:Key::B_SHORT);
    assert(ui::g_menu.page==(origin==1?Page::Finish:Page::Hike));
  }
  const bool upper=origin!=2;
  poll(10,upper,!upper); poll(30,upper,!upper);
  poll(40);
  board.tap=tap;
  assert(poll(30)==Key::NONE);
  assert(ui::g_menu.page==Page::Hike && ui::g_menu.selected==0);
  const bool stillDown=board.a || tap==Tap::After;
  assert(poll(5,stillDown)==Key::NONE);
  assert(poll(30,stillDown)==Key::NONE);
  poll(40);
  return poll(30);
}

void noHiddenPause() {
  unsigned total=0,bad=0;
  for (bool soft : {false,true}) for (bool paused : {false,true})
    for (unsigned origin : {0u,1u,2u})
      for (Tap tap : {Tap::Header,Tap::Row,Tap::After,Tap::HeaderRelease,Tap::RowRelease}) {
        const auto got=tapOnTransition(soft,paused,origin,tap);
        // The first row is already on screen when moving the cursor in the
        // same menu. A tap after the row is visible needs no extra delay.
        const bool action=tap==Tap::After || tap==Tap::Row || (origin==2 && tap==Tap::Header);
        ++total;
        bad+=got!=(action?Key::HIKE_PAUSE:Key::NONE);
        assert(!ui::anyHeld());
        if (!action && got==Key::NONE) {
          poll(10,true); poll(30,true); poll(35);
          assert(poll(30)==Key::HIKE_PAUSE);
        }
      }
  fprintf(stderr,"in-frame taps: %u unexpected commands in %u cases\n",bad,total);
  assert(!bad);
}

void cancelProgress() {
  noHiddenPause();
  for (bool chord : {false,true}) {
    start(hike::ACTIVE,true,UINT32_MAX-1400);
    ui::g_menu.page=Page::Finish;
    ui::draw();
    const auto empty=board.shown;
    poll(10,false,true);
    poll(30,false,true);
    assert(poll(1000,false,true)==Key::NONE && empty!=board.shown);
    if (chord) assert(poll(50,true,true)==Key::NONE);
    assert(poll(520)==Key::NONE);
    assert(poll(30)==Key::NONE);
    assert(ui::g_menu.page==Page::Finish && empty==board.shown);
    const auto sent=board.sent;
    for (int i=0;i<20;++i) {
      poll(50); ui::draw(true);
      assert(sent==board.sent);
    }
    poll(10,false,true);
    poll(30,false,true);
    assert(poll(1500,false,true)==Key::HIKE_FINISH);
  }
}
}

namespace {
void briefChord() {
  struct Scenario {Page page; hike::Phase phase;};
  unsigned total=0,bad=0,frames=0;
  for (const auto& test : {Scenario{Page::Finish,hike::ACTIVE}, Scenario{Page::Mark,hike::ACTIVE},
                           Scenario{Page::Start,hike::IDLE}, Scenario{Page::Resume,hike::RECOVERY},
                           Scenario{Page::PowerKeep,hike::ACTIVE},Scenario{Page::PowerEnd,hike::ACTIVE},
                           Scenario{Page::Pair,hike::IDLE}}) {
    for (bool soft : {false,true}) for (unsigned contact : {1u,15u,29u,30u,31u,100u}) {
      start(test.phase,soft,UINT32_MAX-1400);
      ui::g_menu.page=test.page;
      ui::g_menu.powerAvailable=true;
      ui::draw();
      const auto empty=board.shown;
      poll(10,false,true); poll(30,false,true);
      assert(poll(1200,false,true)==Key::NONE && empty!=board.shown);
      const auto before=board.sent;
      // Even one raw sample of A while holding B cancels the command.
      // No debounced edge is needed, so don't wait for one to clear the bar.
      assert(poll(5,true,true)==Key::NONE);
      if (contact>=30) assert(poll(30,true,true)==Key::NONE);
      assert(poll(contact>=30?contact-30:contact,false,true)==Key::NONE);
      assert(poll(1800,false,true)==Key::NONE);
      ++total;
      if (empty!=board.shown || board.sent!=before+1) ++bad;
      assert(poll(10)==Key::NONE && poll(30)==Key::NONE);
      assert(empty==board.shown && board.sent==before+1);
      const auto clean=board.sent;
      poll(50,false,true); poll(30,false,true);
      assert(poll(500,false,true)==Key::NONE);
      assert(poll(60)==Key::NONE && poll(30)==Key::NONE);
      assert(empty==board.shown && board.sent==clean+2);
      frames+=board.sent-clean;
    }
  }
  fprintf(stderr,"cancelled progress: %u stale frames in %u cases, %u frames for normal taps\n",bad,total,frames);
  assert(!bad);
}

void confirmInterrupted() {
  briefChord();
  for (int cause=0;cause<5;++cause) {
    start();
    ui::g_menu.page=Page::Finish;
    ui::draw();
    poll(10,false,true);
    poll(30,false,true);
    assert(poll(1100,false,true)==Key::NONE);
    if (cause==0) P.recording=false; // BLE pause, same hike revision
    if (cause==1) H.phase=hike::ENDED;
    if (cause==2) { ++H.id; ++H.revision; }
    if (cause==3) H.phase=hike::RECOVERY;
    assert(poll(450,false,true,cause==4)==Key::NONE);
    assert(!ui::buttonPressed() && !ui::g_menu.confirming());
    assert(poll(1600,false,true)==Key::NONE);
    assert(poll(10)==Key::NONE && poll(30)==Key::NONE);
    assert(!ui::anyHeld() && board.sounds.empty());
  }
}
void failedWake() {
  unsigned total=0,bad=0;
  for (bool soft : {false,true}) for (bool blocked : {false,true})
    for (bool hold : {false,true}) for (int failure=0;failure<4;++failure) {
      start(hike::ACTIVE,soft,UINT32_MAX-900);
      const auto home=board.shown;
      if (failure==0) {
        ui::g_menu.page=Page::Finish;
        ui::draw();
        if (hold) { poll(10,false,true); poll(30,false,true); }
        board.fail=true;
        if (hold) assert(poll(300,false,true)==Key::NONE);
        else ui::draw();
        board.fail=false;
        assert(!board.on && !ui::g_displayOk);
      } else {
        assert(poll(16000)==Key::NONE && !board.on);
        ui::lcdBackend.fault=failure;
        poll(10,false,true,blocked); poll(30,false,true,blocked);
        if (!hold) {poll(10,false,false,blocked); poll(30,false,false,blocked);}
        poll(500,false,hold,blocked);
        if (failure==1) {
          assert(board.on && ui::lcdAttempts()==1);
          poll(2999,false,hold,blocked);
          assert(board.on && ui::lcdAttempts()==1);
          poll(1,false,hold,blocked);
          assert(ui::lcdAttempts()==2);
        }
        ui::lcdBackend.fault=0;
      }
      const auto powers=board.powers, sent=board.sent;
      for (int i=0;i<20;++i) {
        assert(poll(100,false,hold,blocked)==Key::NONE);
        ui::draw(true);
        assert(!ui::buttonPressed());
      }
      ++total;
      const bool stuck=ui::screenActive() || board.on || board.powers!=powers ||
          board.sent!=sent || ui::g_menu.confirming();
      assert(poll(10)==Key::NONE && poll(30)==Key::NONE);
      assert(!ui::anyHeld());
      // A new wake is allowed only after a stable release.
      assert(poll(10,true)==Key::NONE && poll(30,true)==Key::NONE);
      assert(poll(500,true)==Key::NONE && poll(1600,true)==Key::NONE);
      if (stuck || board.powers!=powers+1 || !board.on || board.shown!=home ||
          ui::g_menu.page!=Page::Home || !board.sounds.empty()) ++bad;
    }
  fprintf(stderr,"LCD failure: %u delayed or incorrect wakes in %u cases\n",bad,total);
  assert(!bad);
}

void compassLock() {
  for (bool calibration : {false,true}) {
    start();
    ui::g_menu.page=Page::Compass;
    board.calibrating=calibration;
    ui::draw();
    const auto frame=board.shown;
    const auto closes=board.closes;
    poll(40,false,false,true);
    if (calibration) {
      // A diagnostic key test can sample both keys during local calibration.
      assert(ui::g_menu.page==Page::Compass && board.closes==closes);
      poll(40,true,true,true);
      poll(40,true,true,true);
      assert(ui::buttonMask()==3 && !ui::buttonPressed());
      board.calibrating=false; // OTA also stops the magnetometer
      poll(40,false,false,true);
    }
    assert(ui::g_menu.page==Page::Home && board.closes==closes+1 && board.shown!=frame);
    poll(40,false,false,true);
    assert(board.closes==closes+1);
  }
}
}

namespace {
void targetRefresh() {
  for (bool soft : {false,true}) for (Page page : {Page::Home,Page::Path,Page::Track,Page::Target,
          Page::Return,Page::MarkRoute,Page::Finish}) {
    start(hike::ACTIVE,soft);
    ui::g_menu.page=page;
    ui::draw();
    const auto sent=board.sent;
    ui::targetChanged();
    const bool usesTarget=page==Page::Track || page==Page::Target;
    assert(board.sent==sent+unsigned(usesTarget));
    assert(poll(16000)==Key::NONE && !board.on);
    const auto powers=board.powers;
    ui::targetChanged();
    assert(board.powers==powers && !board.on);
  }
}

void pairingChanges() {
  for (int reason=0;reason<3;++reason) {
    start();
    ui::g_menu.page=Page::Phone;
    ui::draw();
    auto shortB=[](){
      poll(10,false,true); poll(30,false,true); poll(50); poll(30);
      assert(ui::g_menu.page==Page::Pair);
    };
    shortB();
    poll(10,false,true); poll(30,false,true); poll(1000,false,true);
    const auto stale=board.shown;
    if (reason==0) { board.connected=true; ++board.epoch; }
    if (reason==1) board.epoch+=2; // came and went during a long frame
    if (reason==2) board.pairing=true;
    assert(poll(20,false,true)==Key::NONE);
    if (board.connected) { board.connected=false; ++board.epoch; }
    board.pairing=false;
    assert(poll(500,false,true)==Key::NONE); // never reopen on the stale hold
    assert(ui::g_menu.page==Page::Phone && board.shown!=stale);
    poll(10); poll(30);
    assert(!ui::anyHeld());
    shortB();
    poll(10,false,true); poll(30,false,true);
    assert(poll(1500,false,true)==Key::PAIR);
  }
  start();
  ui::g_menu.page=Page::Phone;
  board.connected=true;
  ui::draw();
  const auto pending=board.shown;
  board.secured=true;
  ui::draw(true);
  bool changed=false;
  for (int x=0;x<128;++x) changed|=pending[128*5+x]!=board.shown[128*5+x];
  assert(changed); // checking a phone is not a confirmed connection
}
}

namespace {
void recordFromPhone(bool on,bool accepted=true) {
  proto::Command c{};
  c.code=proto::CMD_RECORD;
  c.flag=on;
  uint8_t res=proto::ACK_BUSY;
  auto setMeasurementRecording=[&](bool next) {
    if (accepted) P.recording=next;
    return accepted?proto::ACK_OK:proto::ACK_BUSY;
  };
  switch (c.code) {
#include "record.inc"
    default:assert(false);
  }
  assert(res==(accepted?proto::ACK_OK:proto::ACK_BUSY));
}

void recordDuringHold() {
  unsigned total=0,bad=0;
  struct Scenario {Page page; Key action;};
  for (const auto& test : {Scenario{Page::Finish, Key::HIKE_FINISH},
                           Scenario{Page::Mark, Key::HIKE_MARK},
                           Scenario{Page::Hike, Key::HIKE_PAUSE}}) {
    for (bool soft : {false,true}) for (bool active : {false,true}) {
      if (!active && test.page==Page::Mark) continue;
      for (unsigned mode=0;mode<5;++mode) {
        start(hike::ACTIVE,soft,UINT32_MAX-1600);
        if (!active) { P.recording=false; poll(20); }
        const bool pause=test.page==Page::Hike;
        ui::g_menu.page=test.page;
        ui::draw();
        poll(10,pause,!pause);
        poll(30,pause,!pause);
        assert(poll(pause?100:1100,pause,!pause)==Key::NONE);
        if (mode==0) {
          recordFromPhone(!active);
          recordFromPhone(active); // same final recording, no poll in between
        } else if (mode==1) recordFromPhone(!active);
        else if (mode==2) recordFromPhone(active); // idempotent retry
        else if (mode==3) recordFromPhone(!active,false); // rejected by storage
        // Mode 4 is a run without a phone.
        if (pause) assert(poll(10)==Key::NONE);
        const auto got=poll(pause?30:410,false,!pause);
        ++total;
        if (got!=(mode<2?Key::NONE:test.action)) {
          ++bad;
          fprintf(stderr,"mismatch: page %u soft %d active %d mode %u command %u\n",
                  unsigned(test.page),soft,active,mode,unsigned(got));
        }
        assert(poll(1700,false,!pause)==Key::NONE);
        assert(poll(10)==Key::NONE && poll(30)==Key::NONE);
        assert(!ui::anyHeld());
        if (mode<2 && got==Key::NONE) assert(ui::g_menu.page==Page::Home);
      }
    }
  }
  fprintf(stderr,"recording transitions: %u unexpected commands in %u cases\n",bad,total);
  assert(!bad);
}
}

int main(){
  u8g2_Setup_st7567_jlx12864_f(ui::oled.getU8g2(),U8G2_R0,u8x8_dummy_cb,u8x8_dummy_cb);
  ui::oled.clearBuffer();
  firstFrameBeforeHikeRecovery();
  recordDuringHold();
  confirmInterrupted();
  compassLock();
  confirmLocks();
  cancelProgress();
  targetRefresh();
  stableScreens();
  durationOnThePathPage();
  kilometerOnThePathPage();
  changedPixels();
  periodicTransfers();
  pairingChanges();
  failedWake();
  puts("PASS: timeout, wake, live pixels, transfer failure, locks, interrupted confirmations, compass");
}
