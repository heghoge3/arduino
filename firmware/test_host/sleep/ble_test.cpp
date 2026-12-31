#include "machine.h"

static void linkDuringSleep(unsigned phase,unsigned mode,bool wrap) {
  reset();
  if (wrap) board.ms=UINT32_MAX-40;
  board.started=true;
  board.paused=mode==1;
  board.low=mode==2;
  if (mode==3) P.recording=false;
  board.sdMs=30;
  board.logMs=12;
  P.campN=1;
  using campsleep::Action;
  assert(sleepAction(board.ms)==Action::Deep);
  if (phase==0) board.linkPending=true;
  if (phase==1) board.linkOnFlush=true;
  if (phase==2) motion.pending=true;
  if (sleepAction(board.ms)==Action::Deep) goToSleep();
  assert(board.linkPending && radio::state()==radio::State::OFF);
  assert(!board.sleeps && !board.shutdowns && !motion.suspended);
  assert(!board.timer && !board.ext1 && !board.ext0);
  assert(!g_campStats.failures && !g_motionRetried);
  if (phase==2) assert(motion.attempts==1 && motion.stops==1);
  if (phase==0) assert(P.campN==1);
  for(unsigned i=0;i<50;++i) {
    board.ms+=2;
    assert(sleepAction(board.ms)==Action::Awake);
  }
  board.connected=true;
  board.linkPending=board.linkOnFlush=motion.pending=false;
  assert(sleepAction(board.ms)==Action::Awake);
  board.connected=false;
  assert(sleepAction(board.ms)==Action::Deep);
  goToSleep();
  assert(board.sleeps==1 && board.shutdowns==1);
}

int main() {
  for(bool wrap : {true,false})
    for(unsigned mode=0;mode<4;++mode)
      for(unsigned phase=0;phase<3;++phase)
        if(mode!=1 || phase!=2) linkDuringSleep(phase,mode,wrap);
  puts("PASS: 22 late BLE connection and sleep recovery cases");
}
