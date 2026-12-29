#include "ui.h"
#include "config.h"
#include "pins.h"
#include "logic.h"
#include "sound_player.h"
#include <cassert>
#include <cstdlib>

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
constexpr int OUTPUT=1,HIGH=1,LOW=0;
void pinMode(int,int){}
void digitalWrite(int pin,int level){assert(pin==PIN_BUZZER);board.tone=level;}
void ledcSetup(int,int,int){}
void ledcAttachPin(int,int){}
void ledcWriteTone(int,int hz){board.tone=hz!=0;}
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

uint8_t command(proto::CmdCode code){
  uint8_t res=proto::ACK_OK;
  switch (code) {
#include "commands.inc"
    default: std::abort();
  }
  return res;
}
int main(int argc,char** argv){
  assert(argc==3);
  board.failure=std::atoi(argv[1]);
  S.sound=std::atoi(argv[2]);
  ui::beginSound();
  if (board.failure) {
    assert(command(proto::CMD_FIND)==proto::ACK_BUSY);
    assert(command(proto::CMD_ACHIEVEMENT)==proto::ACK_BUSY);
    assert(!ui::busy() && !board.mutex && !board.notified && !board.rgb && !board.tone);
    board.failure=0;
    ui::beginSound();
  }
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
}
