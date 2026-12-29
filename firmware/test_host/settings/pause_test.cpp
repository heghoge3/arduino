#include "fixture.h"
#include "nvs.h"
#include <sys/wait.h>
#include <unistd.h>
#define LOGW(...) ((void)0)
#include "pause.inc"
bool boot(bool cold) {
#include "decide.inc"
  return bootPaused;
}
enum Mode { Denied,Unavailable,WrongType,Invalid,Paused,Running,Legacy,Last };
void exercise(Mode mode) {
  H.phase=hike::ACTIVE;
  if (mode!=Legacy) g_prefs.putUChar("rec",mode==Running?1:mode==Invalid?254:0);
  if (mode==WrongType) g_prefs.putULong("rec",1);
  if (mode==Denied) g_prefs.denyRead="rec";
  if (mode==Unavailable) openFailed=true;
  g_prefs.writes.clear();
  const bool paused=boot(true);
  if (paused!=(mode!=Running && mode!=Legacy))
    fprintf(stderr,"mode=%u paused=%u expected=%u\n",mode,paused,mode!=Running && mode!=Legacy);
  assert(paused==(mode!=Running && mode!=Legacy));
  g_prefs.restart();
  assert(boot(true)==paused && g_prefs.writes.empty() && opens==closes);
  P.recording=true;
  assert(!boot(false));
  P.recording=false;
  assert(boot(false));
  H.phase=hike::RECOVERY;
  assert(!boot(true) && !boot(false));
}
int main() {
  for(unsigned i=0;i<Last;++i) {
    const auto child=fork();
    assert(child>=0);
    if (!child) { exercise(Mode(i)); _exit(0); }
    int status=0;
    assert(waitpid(child,&status,0)==child && WIFEXITED(status) && !WEXITSTATUS(status));
  }
  puts("PASS: cold pause survives unreadable NVS, legacy absence distinguished, RTC state after a warm wake");
}
