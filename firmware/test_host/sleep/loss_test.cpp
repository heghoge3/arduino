#include "machine.h"

void loss(bool low,bool card,unsigned points,unsigned marks,bool aborted) {
  reset();
  g_storageReady=card;
  H.id=123;
  board.low=low;
  board.cardBad=points || marks;
  if (board.cardBad) P.alerts.update(board.utc,proto::AL_SD_ERROR); // already signalled
  board.lostPoints=points;
  board.lostMarks=marks;
  if (aborted) board.fault=Fault::Timer;
  assert(sleepAction(board.ms)==campsleep::Action::Deep);
  goToSleep();
  if (aborted) {
    assert(!board.sleeps && !P.measurementGapPending && !P.gpsBreakPending && !P.distance.broken);
  } else {
    assert(board.sleeps==1 && board.timerUs==15000000);
    Persist saved{};
    memcpy(&saved,g_rtcBlob,sizeof(saved));
    assert(saved.measurementGapPending==(card && points));
    assert(saved.gpsBreakPending==(card && points));
    assert(saved.distance.broken==(card && points));
    assert(board.errors==unsigned(card && (points || marks)));
  }
}

int main() {
  for(bool low : {false,true}) for (bool card : {false,true})
    for(unsigned points : {0u,1u,8001u}) for(unsigned marks : {0u,1u,201u})
      for(bool aborted : {false,true}) loss(low,card,points,marks,aborted);
  puts("PASS: 72 deep sleep tail combinations, unchanged deadlines, canceled sleep and battery priority");
}
