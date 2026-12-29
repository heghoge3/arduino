#include "machine.h"

void failAndRetry(Fault fault,bool wrap) {
  reset();
  if (wrap) board.ms=UINT32_MAX-11999;
  board.fault=fault;
  // Simulate the shortest regular loop with a persistent platform fault.
  for (unsigned i=0;i<30000;++i) {
    if (sleepAction(board.ms)==campsleep::Action::Deep) goToSleep();
    board.ms+=2;
    assert(!board.timer && !board.ext1 && !board.sleeps && !board.shutdowns);
  }
  printf("fault=%u wrap=%u attempts per minute=%u warnings=%u\n",
         unsigned(fault),wrap,board.attempts,board.errors);
  fflush(stdout);
  assert(board.attempts==12 && board.errors==12 && g_campStats.failures==12);
  board.fault=Fault::None;
  assert(sleepAction(board.ms)==campsleep::Action::Deep);
  goToSleep();
  assert(board.sleeps==1 && board.timerUs==15000000 && board.triggers==1);
}

int main() {
  for (unsigned f=1;f<=unsigned(Fault::DownOff);f++)
    for(bool wrap : {false,true}) failAndRetry(Fault(f),wrap);
  puts("PASS: 20 hardware retry and cleanup cases");
}
