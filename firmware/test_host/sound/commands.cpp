#include "ui.h"
#include "config.h"
#include "pins.h"
#include "logic.h"
#include "sound_player.h"
#include <cassert>
#include <cstdlib>
#include <cstdio>
#include <initializer_list>

struct { uint8_t sound; } S;
struct Power {
  logic::Power current=logic::CAMP;
  logic::Power state() const { return current; }
};
struct { bool recording=true; Power power; } P;
struct {
  uint32_t ms=1000,rgb=0;
  bool tone=false,held=false,mutex=false;
  unsigned failure=0,notified=0;
} board;
uint32_t millis(){return board.ms;}
// millis and ordinary static variables restart on deep wake. The slow
// counter and the RTC deadline survive, irrespective of civil time.
uint64_t rtcBaseUs=0,g_achievementUntilUs=0;
uint64_t esp_rtc_get_time_us(){ return rtcBaseUs+uint64_t(board.ms)*1000; }
constexpr int OUTPUT=1,HIGH=1,LOW=0;
void pinMode(int,int){}
void digitalWrite(int pin,int level){assert(pin==PIN_BUZZER);board.tone=level;}
uint32_t ledcSetup(int,int hz,int){return board.failure==3 ? 0u : unsigned(hz);}
void ledcAttachPin(int,int){}
uint32_t ledcWriteTone(int,int hz){
  // The Arduino HAL leaves the previous duty untouched on timer failure.
  if(hz && board.failure>=3) return 0;
  board.tone=hz!=0;
  return hz;
}
void neopixelWrite(int pin,uint8_t r,uint8_t g,uint8_t b){
  assert(pin==PIN_RGB);
  board.rgb=(r<<16)|(g<<8)|b;
}
struct {void println(const char*){}} Serial;
using SemaphoreHandle_t=void*;
using TaskHandle_t=void*;
using TickType_t=uint32_t;
constexpr int pdPASS=1,pdTRUE=1;
constexpr TickType_t portMAX_DELAY=UINT32_MAX;
TickType_t pdMS_TO_TICKS(uint32_t t){return t;}
void ulTaskNotifyTake(int,TickType_t){std::abort();}
void xTaskNotifyGive(TaskHandle_t task){assert(task && !board.held);++board.notified;}
int xTaskCreate(void(*)(void*),const char*,int,void*,int,TaskHandle_t* task){
  assert(board.mutex);
  if (board.failure==2) return 0;
  *task=&board;
  return pdPASS;
}
SemaphoreHandle_t xSemaphoreCreateMutex(){
  assert(!board.mutex);
  if (board.failure==1) return nullptr;
  board.mutex=true;
  return &board;
}
void vSemaphoreDelete(SemaphoreHandle_t lock){
  assert(lock && !board.held && board.mutex);
  board.mutex=false;
}
void xSemaphoreTake(SemaphoreHandle_t lock,TickType_t){
  assert(lock && !board.held && board.mutex);
  board.held=true;
}
void xSemaphoreGive(SemaphoreHandle_t lock){
  assert(lock && board.held);
  board.held=false;
}
#include "sound.inc"

template<unsigned Boot=0> uint8_t command(proto::CmdCode code){
  uint8_t res=proto::ACK_OK;
  switch (code) {
#include "commands.inc"
    default: std::abort();
  }
  return res;
}
void cooldown(){
  for(uint64_t startUs:{0ULL,1234567ULL,4294967296000ULL-30000000ULL,8640000000000ULL}){
    for(uint32_t delayUs:{1000000u,31000000u,59999000u,59999999u,60000000u,60000001u}){
      board.ms=0;
      rtcBaseUs=startUs;
      g_achievementUntilUs=0;
      assert(command<1>(proto::CMD_ACHIEVEMENT)==proto::ACK_OK);
      ui::stopSound();
      // Same RTC deadline, new ordinary RAM, second connection.
      rtcBaseUs+=delayUs;
      const uint8_t expected=delayUs<60000000 ? proto::ACK_BUSY : proto::ACK_OK;
      const auto got=command<2>(proto::CMD_ACHIEVEMENT);
      if(got!=expected)
        std::fprintf(stderr,"after deep wake: gap %u us, ACK=%u, expected %u\n",delayUs,got,expected);
      assert(got==expected && ui::busy()==(expected==proto::ACK_OK));
      ui::stopSound();
      if(expected==proto::ACK_BUSY){
        rtcBaseUs=startUs+60000000;
        assert(command<3>(proto::CMD_ACHIEVEMENT)==proto::ACK_OK);
        ui::stopSound();
      }
    }
  }
  g_achievementUntilUs=0;
  board.ms=UINT32_MAX-499;
  rtcBaseUs=0;
  assert(command<4>(proto::CMD_ACHIEVEMENT)==proto::ACK_OK);
  ui::stopSound();
  board.ms=0;
  rtcBaseUs=(1ULL<<32)*1000;
  assert(command<4>(proto::CMD_ACHIEVEMENT)==proto::ACK_BUSY);
  board.ms=59500;
  assert(command<4>(proto::CMD_ACHIEVEMENT)==proto::ACK_OK);
  ui::stopSound();
  // A stale or corrupted deadline must never silence the instrument forever.
  g_achievementUntilUs=UINT64_MAX;
  assert(command<5>(proto::CMD_ACHIEVEMENT)==proto::ACK_OK);
  ui::stopSound();
}
void timerFaults(){
#if !BUZZER_ACTIVE
  if(board.failure==3){
    assert(ui::soundReady()); // the LED and the task remain available
    const auto got=command(proto::CMD_FIND);
    if(got!=proto::ACK_BUSY)
      std::fprintf(stderr,"unavailable PWM timer: FIND returned ACK=%u\n",got);
    assert(got==proto::ACK_BUSY && !ui::busy() && !board.tone);
    ui::play(ui::Sound::Sd);
    assert(ui::busy() && board.rgb && !board.tone);
    assert(command(proto::CMD_FIND)==proto::ACK_BUSY);
    board.failure=0;
    ui::stopSound();
    assert(command(proto::CMD_FIND)==proto::ACK_OK && board.tone);
    ui::stopSound();
  }

  const uint8_t mode=S.sound;
  S.sound=0;
  ui::play(ui::Sound::Next);
  assert(board.tone);
  board.failure=4;
  const auto got=command(proto::CMD_FIND);
  if(got!=proto::ACK_BUSY || board.tone)
    std::fprintf(stderr,"failed tone: FIND returned ACK=%u, previous PWM still on=%u\n",got,board.tone);
  assert(got==proto::ACK_BUSY && !board.tone && !ui::busy());
  assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_BUSY);
  assert(!g_achievementUntilUs && !board.tone && !ui::busy());
  S.sound=mode;
  if(mode){
    // A deliberate LED-only award is still valid.
    assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_OK && board.rgb && !board.tone);
    ui::stopSound();
    g_achievementUntilUs=0;
  }
  ui::play(ui::Sound::Critical);
  assert(board.rgb && !board.tone && ui::busy());
  ui::stopSound();
  board.failure=0;
  assert(command(proto::CMD_FIND)==proto::ACK_OK && board.tone);
  ui::stopSound();
  assert(!board.tone && !board.rgb && !board.held);
#endif
}
int main(int argc,char** argv){
  assert(argc==3);
  board.failure=std::atoi(argv[1]);
  S.sound=std::atoi(argv[2]);
  ui::beginSound();
  if (board.failure==1 || board.failure==2) {
    assert(command(proto::CMD_FIND)==proto::ACK_BUSY);
    assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_BUSY);
    assert(!ui::busy() && !board.mutex && !board.notified && !board.rgb && !board.tone);
    board.failure=0;
    ui::beginSound();
  }
  timerFaults();
  assert(ui::play(ui::Sound::Kilometer)==(S.sound==0));
  assert(ui::busy()==(S.sound==0) && board.tone==(S.sound==0) && !board.rgb);
  ui::play(ui::Sound::Sd);
  assert(ui::player.active()==ui::Sound::Sd && board.rgb);
  assert(!ui::play(ui::Sound::Kilometer) && ui::player.active()==ui::Sound::Sd);
  ui::stopSound();
  ui::play(ui::Sound::Kilometer);
  assert(command(proto::CMD_FIND)==proto::ACK_OK && ui::player.active()==ui::Sound::Find);
  ui::stopSound();
  assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_OK);
  assert(board.rgb && board.tone==(S.sound==0));
  ui::stopSound();
  board.ms+=59999;
  assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_BUSY);
  ++board.ms;
  P.recording=false;
  assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_BUSY);
  P.recording=true;
  P.power.current=logic::CRITICAL;
  assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_BUSY);
  P.power.current=logic::CAMP;
  assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_OK);
  ui::stopSound();

  assert(command(proto::CMD_FIND)==proto::ACK_OK);
  assert(ui::busy() && board.tone && board.rgb);
  ui::stopSound();
  ui::play(ui::Sound::Sd);
  assert(command(proto::CMD_FIND)==proto::ACK_OK);
  assert(ui::player.active()==ui::Sound::Sd);
  board.ms+=1139;
  ui::player.update(millis());
  ui::output();
  assert(ui::player.active()==ui::Sound::Find && board.tone && board.rgb);
  ui::stopSound();
  assert(!ui::busy() && !board.tone && !board.rgb && !board.held);
  cooldown();
}
