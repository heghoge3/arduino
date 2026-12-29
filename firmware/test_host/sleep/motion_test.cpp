#include "machine.h"

namespace {
void start(Motion::Fault fault,bool wrap) {
  reset();
  if(wrap) board.ms=UINT32_MAX-37;
  motion.fault=fault;
  motion.setupMs=205;
  P.nextLogAt=board.utc+60;
  P.nextBeaconAt=board.utc+60;
}

void retry(Motion::Fault fault,bool recovered,bool wrap) {
  start(fault,wrap);
  const uint32_t grace=fault==Motion::Movement?30000:1000;
  goToSleep();
  assert(!board.timer && !board.ext1 && !board.ext0);
  assert(!board.shutdowns && !board.sleeps && !motion.suspended && motion.stops==1);
  // No new HOLD, bus or timer transaction in the fastest ordinary loop.
  const auto after=board.ms;
  for(unsigned ms=0;ms<grace;ms+=2) {
    board.ms=after+ms;
    if(sleepAction(millis())==campsleep::Action::Deep) goToSleep();
  }
  assert(motion.attempts==1 && board.attempts==1 && !board.sleeps);
  board.ms=after+grace;
  board.utc+=grace/1000;
  if(recovered) motion.fault=Motion::None;
  goToSleep();
  assert(motion.attempts==2 && motion.suspended==1 && board.sleeps==1);
  assert(board.timer && board.ext1 && board.ext0==recovered);
  assert(board.timerUs==(60000-grace)*1000 && P.altitudeQuietSleep==recovered);
}

void noDelay(Motion::Fault fault,int mode) {
  start(fault,false);
  if(mode==0) board.low=true;
  if(mode==1) H.phase=hike::IDLE;
  if(mode==2) P.recording=false;
  goToSleep(mode==3?12:0);
  assert(motion.attempts==1 && motion.suspended==1 && board.sleeps==1);
  assert(board.timer && board.ext1 && !board.ext0 && !P.altitudeQuietSleep);
  assert(board.timerUs==(mode==3 ? 12000000u:60000000u));
}

void batteryDrop(Motion::Fault fault) {
  start(fault,false);
  goToSleep();
  assert(!board.sleeps);
  board.low=true;
  goToSleep();
  assert(board.sleeps==1 && !board.ext0 && board.timer && board.ext1);
}

void retryInterrupted(Motion::Fault first,bool wrap) {
  const uint32_t wait=first==Motion::Movement?30000:1000;
  for(unsigned change=0;change<6;++change) {
    start(first,wrap);
    S.beaconS=0;
    goToSleep();
    assert(g_motionRetried && motion.attempts==1 && !board.sleeps);
    board.ms+=wait-1;
    if(change==0) {
      // OFF goes low during the grace period. No extra HOLD or bus access.
      board.on=false;
      assert(sleepAction(millis())==campsleep::Action::Awake);
      assert(motion.attempts==1 && board.attempts==1);
    } else if(change<=3) {
      // Second arm succeeds, but a user input changes during configuration.
      ++board.ms;
      motion.fault=Motion::None;
      motion.off=change==1;
      motion.press=change==2;
      motion.connect=change==3;
      goToSleep();
      assert(!board.timer && !board.ext1 && !board.ext0 && !board.sleeps);
      assert(motion.attempts==2 && !motion.suspended && !board.shutdowns);
      assert(sleepAction(millis())==campsleep::Action::Awake);
    } else {
      // Either a manual pause or END cancels the recording deadline and retry.
      P.recording=false;
      board.paused=change==4;
      if(!board.paused) H.phase=hike::ENDED;
      assert(sleepAction(millis())==campsleep::Action::Deep);
      goToSleep();
      assert(board.sleeps==1 && !board.ext0 && board.ext1);
      assert(board.timerUs==3600000000ULL);
      assert(motion.attempts==(board.paused?1u:2u));
    }
  }
}

void lateInput(int cause) {
  start(Motion::None,false);
  motion.press=cause==0;
  motion.off=cause==1;
  motion.connect=cause==2;
  goToSleep();
  assert(!board.sleeps && !board.shutdowns && !board.timer && !board.ext0 && !board.ext1);
  assert(!motion.suspended && motion.stops==1 && !g_motionRetried);
}
}

int main() {
  for(unsigned i=Motion::Arm;i<=Motion::Ext0;++i) {
    const auto f=Motion::Fault(i);
    for(bool wrap:{false,true}) for(bool recovered:{false,true}) retry(f,recovered,wrap);
    for(int mode=0;mode<4;++mode) noDelay(f,mode);
    batteryDrop(f);
    for(unsigned seconds:{1u,2u,5u,14u,15u,16u}) {
      start(f,false);
      P.nextLogAt=board.utc+seconds;
      goToSleep();
      // A verified motion event still deserves the existing observation window.
      if (f==Motion::Movement || seconds>=15) assert(!board.sleeps && g_motionRetried);
      else assert(board.sleeps==1 && board.timerUs==seconds*1000000 && !g_motionRetried);
    }
  }
  for(int cause=0;cause<3;++cause) lateInput(cause);
  for(bool wrap:{false,true})
    for(auto first:{Motion::Arm,Motion::Stuck,Motion::Movement,Motion::Ext0})
      retryInterrupted(first,wrap);
  for(unsigned i=0;i<3;++i) {
    start(Motion::None,false);
    if(i==0) board.pollOnly=true;
    if(i==1) board.paused=true;
    if(i==2) { board.pollOnly=true; board.low=true; }
    goToSleep();
    assert(board.sleeps==1 && !board.ext0 && !motion.attempts);
  }
  puts("PASS: 120 wake cases, 48 retry interruptions, late input, connections, pause, END and 0x72");
}
