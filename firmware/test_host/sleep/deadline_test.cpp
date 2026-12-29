#include "machine.h"

void scheduled(unsigned lag,unsigned due,bool wrap,bool beacon) {
  reset();
  if (wrap) board.ms=UINT32_MAX-37;
  P.campN=2;
  board.sdMs=lag/2;
  board.logMs=lag-board.sdMs;
  if (beacon) {
    P.nextLogAt=board.utc+600;
    P.nextBeaconAt=board.utc+due;
  } else {
    P.nextLogAt=board.utc+due;
    S.beaconS=0;
  }
  goToSleep();
  if (lag+1000>due*1000) {
    assert(!board.timer && !board.ext1 && !board.shutdowns && !board.sleeps);
  } else {
    const uint32_t expected=due*1000-lag;
    assert(board.sleeps==1 && board.timerUs==uint64_t(expected)*1000);
    assert(g_deepCycle.plannedMs==expected && g_deepCycle.armed);
  }
}
int main() {
  for (bool wrap : {false,true})
    for (bool beacon : {false,true})
      for (unsigned lag : {4700u,0u,1u,14000u,14001u,14999u,15000u,16000u})
        scheduled(lag,15,wrap,beacon);
  reset();
  P.campN=1; board.sdMs=4700;
  goToSleep(12); // A literal bench or diagnostic duration is never shortened.
  assert(board.timerUs==12000000 && g_deepCycle.plannedMs==12000);
  reset();
  board.motion=true;
  goToSleep();
  assert(board.ext0 && board.ext1 && board.timer && board.sleeps==1);
  reset();
  H.phase=hike::IDLE;
  S.beaconS=0;
  goToSleep();
  assert(board.timerUs==3600000000ULL);
  for(unsigned i=0;i<2;++i) {
    reset();
    P.campN=1; board.sdMs=800;
    board.pressOnFlush=i==0;
    board.offOnFlush=i==1;
    goToSleep();
    assert(!board.timer && !board.ext1 && !board.shutdowns && !board.sleeps);
  }
  puts("PASS: 37 deadlines, rollover, user input during SD and motion cases");
}
