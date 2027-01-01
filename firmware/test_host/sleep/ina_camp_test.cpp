#include "machine.h"
#include "ina_restore.h"

// The production loop's sleep dispatch and INA219 mode switch. The sensor
// bus is separate from the independent hardware sleep veto.
namespace sensors {
struct { bool ina=true; } g_pres;
bool averaging=false,acceptCamp=true,acceptNormal=true;
unsigned normalWrites=0,campWrites=0;
struct {
  void setCalibration_16V_400mA() { ++normalWrites; }
  bool success() const { return acceptNormal; }
} ina;
constexpr int InaCamp=1;
bool writeInaConfig(int config) {
  assert(config==InaCamp);
  ++campWrites;
  return acceptCamp;
}
#include "ina.inc"
}
unsigned naps=0;
bool shortNap(bool walking) {
  assert(!walking);
  assert(sensors::averaging && !g_lightFailed && !board.started);
  ++naps;
  return true;
}
void delay(int ms) { assert(ms==2); }
void idle() {
#include "idle.inc"

void poll(uint32_t now) {
  board.ms=now;
  g_campMotion.sample(now,0,0,1,false);
  idle();
}
void prepare(uint32_t t) {
  reset();
  board.pollOnly=true;
  sensors::acceptNormal=sensors::acceptCamp=true;
  sensors::averaging=false;
  sensors::normalWrites=sensors::campWrites=naps=0;
  // Expire any previous completed cooldown. Start with fresh quiet samples.
  board.visible=true;
  for(unsigned ms=4000;ms>0;ms-=40) poll(t-ms);
  board.visible=false;
}
void enter(uint32_t t) {
  prepare(t);
  sensors::acceptCamp=false;
  poll(t);
  assert(!naps && sensors::campWrites==1 && g_cadence.period==40);
  sensors::acceptCamp=true;
  for(unsigned ms=2;ms<30000;ms+=2) poll(t+ms);
  assert(!naps && sensors::campWrites==1 && !board.sleeps);
  poll(t+30000);
  printf("first transient NACK: averaging writes=%u naps=%u\n",sensors::campWrites,naps);
  fflush(stdout);
  assert(sensors::campWrites==2 && naps==1 && g_campStats.failures==1);
  board.visible=true;
  poll(t+30002);
  board.visible=false;
  sensors::acceptCamp=false;
  poll(t+30004);
  assert(board.errors==2); // a separate failure after a successful conversion
  sensors::acceptCamp=true;
  // A real controller/wake configuration failure must still veto light sleep.
  g_lightFailed=true;
  for(unsigned ms=30040;ms<90000;ms+=40) poll(t+ms);
  assert(naps==1 && !board.sleeps);
}
void leave(uint32_t t) {
  prepare(t);
  poll(t);
  assert(naps==1 && sensors::averaging);
  // The screen wakes up. The normal mode I2C write fails once and
  // goes through the production 250 ms limiter on its second attempt.
  board.visible=true;
  sensors::acceptNormal=false;
  poll(t+10);
  board.visible=false;
  sensors::acceptNormal=true;
  for(unsigned ms=12;ms<260;ms+=2) poll(t+ms);
  assert(sensors::normalWrites==1 && sensors::averaging && naps==1);
  poll(t+260);
  assert(sensors::normalWrites==2 && !sensors::averaging && naps==1);
  board.started=true;
  for(unsigned ms=262;ms<30260;ms+=2) poll(t+ms);
  assert(!board.sleeps && naps==1);
  board.started=false;
  poll(t+30260);
  assert(naps==2 && sensors::averaging && g_campStats.failures==1);
}
void persistent(uint32_t t,bool entering) {
  prepare(t);
  sensors::acceptCamp=!entering;
  poll(t);
  if(!entering) {
    board.visible=true;
    sensors::acceptNormal=false;
    poll(t);
    board.visible=false;
  }
  for(unsigned ms=2;ms<120000;ms+=2) poll(t+ms);
  if(entering) {
    assert(!naps && sensors::campWrites==4 && !sensors::normalWrites);
    assert(board.errors==1);
  } else {
    assert(naps==1 && sensors::campWrites==1 && sensors::normalWrites==480);
    assert(board.errors==1);
  }
  assert(!board.sleeps);
  // Never wait for the cooldown or a successful shunt reconfiguration
  // before the low battery timer sleep.
  board.low=true;
  poll(t+120000);
  assert(board.sleeps==1 && board.timer);
  sensors::acceptNormal=true;
  poll(t+120250);
}
int main() {
  for(uint32_t t : {10000u, UINT32_MAX-11999}) {
    enter(t);
    leave(t+110000);
    persistent(t+200000,true);
    persistent(t+400000,false);
  }
  puts("PASS: transient and permanent INA faults, radio park, critical battery and rollover");
}
