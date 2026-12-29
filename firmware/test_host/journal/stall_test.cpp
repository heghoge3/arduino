#include "schedule_jobs.h"
#include <sys/wait.h>
#include <unistd.h>
namespace {
enum Mode {
  Recent, Expired, QueuedExpired, QueuedBehindTrack, ChangedEpoch, Progress,
  PriorityArchive, FinishOnly, RefusedRemoval, RefusedMove, AlreadySent, NoMore
};

void waitFor(unsigned ms) {
  awakeUs+=int64_t(ms)*1000;
  g_lastAccelMs=g_lastSecondMs=millis();
  ioCalls=0;
  serviceLogRotation();
  assert(!ioCalls);
}
void exercise(Mode mode,bool wrap) {
  if (wrap) awakeUs=(int64_t(UINT32_MAX)-12345)*1000;
  prepareJournal();
  g_sync=page(mode==Expired?98:21000);
  g_syncWait[2]=page(mode==QueuedExpired?99:21001);
  g_syncWait[0]=g_sync;
  g_syncWait[0].what=proto::CMD_SYNC_MARKS;
  if (mode==QueuedBehindTrack) g_sync.what=proto::CMD_SYNC_TRACK;
  if (mode==RefusedRemoval) SD.removeEffect=Effect::Refuse;
  if (mode==RefusedMove) SD.renameEffect=Effect::Refuse;
  if (mode==AlreadySent) { g_sync.sent=4; g_sync.idx=3; }
  if (mode==FinishOnly) {
    g_sync.idx=g_sync.end;
    g_syncWait[2].active=false;
  }
  LOGI(M_PWR,"cross boundary");
  dlog::flush();
  assert(dlog::rotationPending());
  if (mode!=FinishOnly) {
    waitFor(0);
    if (mode==Progress) {
      for(unsigned j=0;j<6;++j) {
        ++g_sync.idx;
        ++g_sync.sent;
        waitFor(SESSION_TIMEOUT_MS-1);
      }
    }
    if (mode==PriorityArchive) {
      archive=true;
      waitFor(SESSION_TIMEOUT_MS*3);
      archive=false;
      waitFor(1);
    }
    waitFor(SESSION_TIMEOUT_MS-1);
  }
  const auto running=g_sync;
  const auto reserved=g_syncWait[2];
  const auto mark=g_syncWait[0];
  if (mode==ChangedEpoch) {
    ++radio::epoch;
    discardStaleTransfers();
  }
  for(unsigned i=0;i<4 && dlog::rotationPending();++i) step();
  if (dlog::rotationPending()) fprintf(stderr,"stalled forever in mode=%u\n",unsigned(mode));
  assert(!dlog::rotationPending() && dlog::flushForShutdown());
  if (mode==ChangedEpoch) {
    assert(!g_sync.active && !g_syncWait[2].active);
    return;
  }
  assert(g_syncWait[0].idx==mark.idx && g_syncWait[0].end==mark.end && !g_syncWait[0].failed);
  assert(g_sync.epoch==running.epoch && g_sync.sent==running.sent && radio::connected);
  const unsigned retired=mode==RefusedRemoval?0:3;
  if (mode==Expired) {
    assert(g_sync.failed && g_sync.idx==g_sync.end && g_sync.doneCount()==UINT32_MAX);
  } else if (mode==QueuedBehindTrack || mode==FinishOnly) {
    assert(g_sync.idx==running.idx && g_sync.end==running.end && !g_sync.failed);
  } else {
    assert(g_sync.idx==running.idx-retired && g_sync.end==running.end-retired);
    assert(!g_sync.failed && sequence(g_sync.idx)==98+running.idx);
  }
  if (mode==QueuedExpired) {
    assert(g_syncWait[2].failed && g_syncWait[2].doneCount()==UINT32_MAX);
  } else if (mode!=FinishOnly) {
    assert(!g_syncWait[2].failed && g_syncWait[2].idx==reserved.idx-retired);
    assert(g_syncWait[2].end==reserved.end-retired && sequence(g_syncWait[2].idx)==21002);
  }
}
}
int main() {
  for(unsigned i=0;i<NoMore;++i) for(bool wrap : {false,true}) {
    const auto child=fork();
    assert(child>=0);
    if(!child) { exercise(Mode(i),wrap); _exit(0); }
    int status=0;
    assert(waitpid(child,&status,0)==child && WIFEXITED(status) && !WEXITSTATUS(status));
  }
  puts("PASS: 22 stalled and progressing LOG sessions, retained and retired rows, queued pages, archive and rollover");
}
