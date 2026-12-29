#include "machine.h"

namespace {
enum class Phase { Camp, Log, AfterTick };

void lateFault(Phase phase,bool low,bool wrap,unsigned lag,bool seen){
  reset();
  if (wrap) board.ms=UINT32_MAX-400;
  board.low=low;
  const uint8_t prior=low ? proto::AL_LOW_BATT|proto::AL_CRIT_BATT : 0;
  P.alerts.update(board.utc,prior);
  P.alerts.ack(prior);
  // A verified binary row with a short CSV can leave an empty camp
  // queue and an SD fault only in ordinary RAM. Also cover late mounts.
  if(phase==Phase::Camp){ P.campN=1; board.sdMs=lag; }
  if(phase==Phase::Log) board.logMs=lag;
  board.cardFailsOnFlush=true;
  board.cardBad=phase==Phase::AfterTick;
  assert(sleepAction(millis())==campsleep::Action::Deep);
  goToSleep();
  assert(board.cardBad && !P.campN);
  if(board.sleeps)
    std::fprintf(stderr,"unreported SD fault lost at sleep, previous bits=%u, queue=%u\n",
                 P.alerts.active(),P.campN);
  assert(!board.sleeps && !board.timer && !board.ext1 && !board.shutdowns && !motion.attempts);
  assert(sleepAction(millis())==campsleep::Action::Awake);
  board.ms+=999;
  assert(sleepAction(millis())==campsleep::Action::Awake);
  // The next ordinary tick reports the fresh fault. Retained state
  // prevents a permanent card failure from suppressing sleep again.
  ++board.ms;
  const auto decision=P.alerts.update(++board.utc,prior|proto::AL_SD_ERROR);
  assert(decision.openWindow && decision.fresh==proto::AL_SD_ERROR);
  assert(P.alerts.unacked()==proto::AL_SD_ERROR);
  if(seen) P.alerts.ack(proto::AL_SD_ERROR);
  assert(sleepAction(millis())==campsleep::Action::Deep);
  goToSleep();
  assert(board.sleeps==1 && board.timer && board.ext1 && board.shutdowns==1);
  Persist saved{};
  std::memcpy(&saved,g_rtcBlob,sizeof(saved));
  assert(saved.alerts.active()==(prior|proto::AL_SD_ERROR));
  assert(saved.alerts.unacked()==(seen?0:proto::AL_SD_ERROR));
}
}
int main(){
  for(auto phase:{Phase::Camp,Phase::Log,Phase::AfterTick})
    for(bool low:{false,true}) for(bool wrap:{false,true}) for(bool ack:{false,true})
      for(unsigned lag:{1u,500u,1800u}) lateFault(phase,low,wrap,lag,ack);
  reset();
  board.cardBad=true;
  goToSleep(12); // explicit diagnostic duration
  assert(board.sleeps==1 && board.timerUs==12000000);
  reset();
  P.campN=1; board.cardFailsOnFlush=true; board.offOnFlush=true;
  goToSleep();
  assert(!board.sleeps && !board.on && !board.shutdowns);
  std::puts("PASS: 72 late SD faults, retained/acknowledged alarm, low charge, timer wrap, manual sleep and OFF");
}
