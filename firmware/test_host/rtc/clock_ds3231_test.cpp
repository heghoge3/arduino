#include "clock.h"
#include "nmea.h"
#include "Preferences.h"
#include "Wire.h"
#include <stdio.h>
#include <sys/time.h>
#include <time.h>

ClockBus Wire;
bool Preferences::trusted=false, Preferences::writable=true;
unsigned Preferences::writes=0;
static time_t simulated;
static unsigned baseWrites;
extern "C" int __wrap_settimeofday(const timeval* tv,const struct timezone*) {
  ++baseWrites;
  simulated=tv->tv_sec;
  return 0;
}
extern "C" time_t __wrap_time(time_t* out) {
  if (out) *out=simulated;
  return simulated;
}

int main() {
  const uint32_t t=nmea::toUnix(2028,2,29,12,34,56);
  assert(clockx::begin(true) && !clockx::trusted());
  clockx::setFromPhone(t);
  assert(clockx::now()==t && Preferences::trusted && clockx::source()==clockx::SRC_PHONE);
  assert(Wire.reg[4]==0x29 && Wire.reg[5]==2 && Wire.reg[6]==0x28);
  assert(clockx::begin(true) && clockx::trusted() && clockx::source()==clockx::SRC_RTC);
  assert(clockx::now()==t);
  // Emulate periodic reconnects to an RTC keeping pace with the phone.
  // Vary the calendar in software, without counting writes in the fake bus.
  const unsigned nv=Preferences::writes, bus=Wire.writes;
  for (int i=0; i<100; ++i) {
    const unsigned minute=(34+i)%60;
    const unsigned hour=12+(34+i)/60;
    Wire.reg[1]=(minute/10)*16+minute%10;
    Wire.reg[2]=(hour/10)*16+hour%10;
    simulated=t+60*i;
    clockx::setFromPhone(uint32_t(simulated));
  }
  printf("100 matching synchronizations: NVS writes %u, I2C data writes %u\n",
         Preferences::writes-nv,Wire.writes-bus);
  fflush(stdout);
  assert(Preferences::writes==nv && Wire.writes==bus);
  // A changed time, stopped oscillator or disabled battery oscillator requires repair.
  assert(clockx::begin(true));
  simulated+=10;
  clockx::setFromPhone(t+1);
  assert(clockx::uptimeS()==10 && Wire.reg[0]==0x57);
  Wire.reg[0x0f]=0x83;
  clockx::setFromPhone(t+1);
  assert(Wire.reg[0x0f]==3);
  Wire.reg[0x0e]=0x84;
  clockx::setFromPhone(t+1);
  assert(Wire.reg[0x0e]==4 && Preferences::trusted);
  simulated+=31;
  assert(clockx::resync()==0 && clockx::rejectedResync()==-31);
  --simulated;
  assert(clockx::resync()==-30 && clockx::now()==t+1);
  Wire.present=false;
  simulated+=20;
  assert(!clockx::begin(false) && clockx::trusted() && clockx::now()==t+21);
  Wire.present=true;
  assert(clockx::begin(true));
  Wire.failDateWrite=true;
  clockx::setFromPhone(t+50);
  assert(!Preferences::trusted && clockx::now()==t+50);
  assert(clockx::begin(true) && !clockx::trusted());
  Wire.failDateWrite=false;
  assert(clockx::offerGps(t+60,true)==0 && !clockx::trusted());
  clockx::offerGps(t+60,false);
  assert(Preferences::trusted && clockx::source()==clockx::SRC_GPS);
  // An RTC that missed a phone correction cannot become authoritative
  // again on the next boot. Internal time must continue through warm wakes.
  const unsigned beforeAbsent=Preferences::writes;
  Wire.present=false;
  assert(!clockx::begin(false) && clockx::trusted());
  for(unsigned i=0;i<100;++i) clockx::setFromPhone(t+80);
  const unsigned absentWrites=Preferences::writes-beforeAbsent;
  Wire.present=true;
  assert(clockx::begin(false) && clockx::trusted() && clockx::now()==t+80);
  assert(clockx::resync()==0 && clockx::now()==t+80);
  assert(clockx::begin(true) && !clockx::trusted());
  assert(absentWrites==1 && !Preferences::trusted);
  clockx::setFromPhone(t+80);
  assert(Preferences::trusted && clockx::begin(true) && clockx::trusted());
  // A bus recovery only rechecks identity. Do not copy stale RTC time
  // or mutate a previously trusted running clock on a missing response.
  const unsigned oldWrites=Wire.writes, oldBase=baseWrites, oldPrefs=Preferences::writes;
  const auto oldTime=clockx::now();
  const auto oldSource=clockx::source();
  clockx::busUnavailable();
  assert(!clockx::rtcPresent());
  Wire.present=false;
  assert(!clockx::reprobe() && clockx::trusted());
  Wire.present=true;
  Wire.reg[0x75]=0x68;
  assert(!clockx::reprobe());
  Wire.reg[0x75]=0;
  assert(clockx::reprobe() && clockx::trusted() && clockx::source()==oldSource);
  assert(clockx::now()==oldTime && Wire.writes==oldWrites &&
         baseWrites==oldBase && Preferences::writes==oldPrefs);
  const unsigned beforeChecks=baseWrites;
  for(unsigned i=0;i<144;++i) assert(!clockx::resync());
  printf("100 absent clock corrections: %u trust writes, 144 equal RTC checks: %u time rewrites\n",
         absentWrites,baseWrites-beforeChecks);
  assert(baseWrites==beforeChecks);
  // A passing I2C outage with no correction is not a loss of durable trust.
  Wire.present=false;
  assert(!clockx::begin(false));
  Wire.present=true;
  assert(clockx::begin(true) && clockx::trusted());
  // If the only storage write fails, don't use the stale RTC while the
  // running system still knows it has a newer time.
  Preferences::writable=false;
  Wire.present=false;
  assert(!clockx::begin(false));
  clockx::setFromPhone(t+90);
  Wire.present=true;
  assert(clockx::begin(false));
  assert(clockx::resync()==0 && clockx::now()==t+90);
  Preferences::writable=true;
  clockx::setFromPhone(t+90);
  assert(clockx::begin(true) && clockx::trusted() && clockx::now()==t+90);
  Preferences::writable=false;
  const unsigned before=Wire.writes;
  clockx::setFromPhone(t+80);
  assert(Wire.writes==before);
  Wire.reg[0x75]=0x68;
  assert(!clockx::begin(true)); // wrong device at this address
  puts("PASS: DS3231 time, retained uptime, re-sync, wake and failure paths");
}
