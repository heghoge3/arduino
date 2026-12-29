#include "schedule_jobs.h"
#include <sys/wait.h>
#include <unistd.h>
namespace {
void exercise(unsigned latency) {
  prepareJournal();
  (void)page;
  discardStaleTransfers();
  LOGI(M_PWR,"cross boundary");
  ioUs=latency;
  ioCalls=0;
  dlog::flush();
  assert(ioCalls==5 && !SD.removes && !SD.renames);
  unsigned active=step();
  pressOnIo=3;
  const unsigned interrupted=step();
  if (SD.removes) fprintf(stderr,"OFF arrived during validation, old.bin was retired\n");
  assert(interrupted && !SD.removes && !SD.renames && dlog::rotationPending());
  pressOnIo=0;
  assert(step()==active); // Recheck, never reuse the pre-OFF snapshot.
  const unsigned retire=step();
  assert(SD.removes==1 && !SD.renames && dlog::rotationPending());
  const unsigned move=step();
  assert(SD.renames==1 && !dlog::rotationPending());
  const unsigned worst=std::max({active,retire,move});
  assert(worst<=9);
  assert(sequence(0)==101 && sequence(dlog::syncEnd()-1)==101+rows);
  assert(dlog::flushForShutdown());
  printf("model %u us/call: check=%u retire=%u move=%u, peak=%u us\n",
         latency,active,retire,move,worst*latency);
  fflush(stdout);
}
}
int main() {
  for(unsigned cost : {0u,500u,2000u,4000u,8000u,16000u}) {
    const auto child=fork();
    assert(child>=0);
    if(!child) { exercise(cost); _exit(0); }
    int status=0;
    assert(waitpid(child,&status,0)==child && WIFEXITED(status) && !WEXITSTATUS(status));
  }
}
