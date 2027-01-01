#include "machine.h"

static void hour(uint32_t origin) {
  reset();
  board.walking=true;
  g_lastSecondMs=g_lastAccelMs=origin;
  unsigned polls=0,steps=0,ticks=0;
  for(uint32_t off=0;off<3600000;) {
    board.ms=origin+off;
    if (board.ms-g_lastAccelMs>=40) {
      assert(board.ms-g_lastAccelMs==40);
      ++steps;
      g_lastAccelMs=board.ms;
    }
    if (board.ms-g_lastSecondMs>=1000) {
      assert(board.ms-g_lastSecondMs==1000);
      ++ticks;
      g_lastSecondMs=board.ms;
    }
    off+=backgroundWaitMs();
    ++polls;
  }
  assert(polls==450000 && steps==89999 && ticks==3599);
  printf("PASS walking, half-open hour, first samples at 40/1000 ms: %u polls, %u accel, %u ticks\n",
         polls,steps,ticks);
}

int main() {
  hour(0);
  hour(UINT32_MAX-502);
  for(unsigned a=0;a<=45;++a) for(unsigned s=0;s<=1005;++s) {
    board.ms=1;
    g_lastAccelMs=board.ms-a;
    g_lastSecondMs=board.ms-s;
    const auto wait=backgroundWaitMs();
    assert(wait>=1 && wait<=8);
    if (a>=40 || s>=1000) assert(wait==1);
    else assert(a+wait<=40 && s+wait<=1000);
  }
  g_lastAccelMs=g_lastSecondMs=board.ms;
  for(bool* veto : {&board.usb,&board.visible,&board.connected,&board.tone,
                     &board.compass,&board.ota,&board.button,&board.held,&keyTest,
                     &g_sync.active,&g_syncWait[0].active,&g_syncWait[1].active}) {
    *veto=true;
    assert(backgroundWaitMs()==2);
    *veto=false;
    assert(backgroundWaitMs()==8);
  }
  board.on=false;
  assert(backgroundWaitMs()==2);
  board.on=true;
  for(auto phase : {hike::ENDED,hike::IDLE,hike::RECOVERY,hike::ERROR}) {
    H.phase=phase;
    assert(backgroundWaitMs()==2 && accelIntervalMs()==500);
    for(bool* needsFast : {&board.usb,&board.visible,&board.compass,&keyTest}) {
      *needsFast=true;
      assert(accelIntervalMs()==40);
      *needsFast=false;
    }
  }
  H.phase=hike::ACTIVE;
  assert(accelIntervalMs()==40);
  g_cadence.period=250;
  assert(accelIntervalMs()==250);
  puts("PASS deadlines, OFF, keys, screen, radio, USB, alarms, OTA, sync and hike transitions");
}
