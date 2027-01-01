// Feed synthetic NMEA via the real UART driver, parser, policy, scheduler and track writer.
#include "Arduino.h"
#include "fixture.h"
#include "app.h"
#include "sd_health.h"
#include "setting_store.h"
#include "config.h"
#include "camp_sleep.h"
#include "loop_timing.h"
#include "clock.h"
#include "gps.h"
#include "gps_override.h"
#include "gps_diagnostic.h"
#include "pins.h"
#include "charge_counter.h"
#include <math.h>

Persist P;
battery::ChargeCounter g_charge{};
Settings S;
Snapshot N;
hike::State H;
uint32_t t,baseMs;
bool powerPin;
bool g_incompleteRestore=false;
const char* gpsHeight="12";
const char* testLatitude=nullptr;
namespace compassusb { float heading() { return NAN; } }
uint32_t millis() { return baseMs+t*1000; }
void pinMode(int,int) {}
void digitalWrite(int pin,int value) {
  if (pin==PIN_SD_CS) { assert(value==HIGH); return; }
  assert(pin==PIN_GPS_EN);
  powerPin=value==LOW;
}
int digitalRead(int pin){ assert(pin==PIN_SD_CS); return HIGH; }
void delayMicroseconds(unsigned) {}
storage::SdHealth g_sdHealth;
namespace clockx {
uint32_t now() { return hikeId+t; }
uint32_t uptimeS() { return t; }
bool trusted() { return true; }
Source source() { return SRC_RTC; }
int32_t offerGps(uint32_t,bool) { return 0; }
int32_t resync() { return 0; }
int32_t rejectedResync() { return 0; }
}
namespace sensors {
unsigned envReads=0,powerReads=0;
bool overridePower=false;
Power input;
Env readEnv() { ++envReads; return N.env; }
Power readPower(battery::Level&) { ++powerReads; return overridePower ? input : N.pwr; }
void begin(bool) {}
void pauseMeasurements() {}
const Presence& presence() { static Presence ok{true,true,true,true,true,true,0,0,0}; return ok; }
void rescan() {}
}
namespace ui {
enum class Sound { Gps, Kilometer };
bool playing=false;
unsigned bells=0;
bool busy(){return playing;}
void play(Sound s){if(s==Sound::Kilometer) ++bells;}
void draw(bool) {}
bool screen=false;
bool screenActive() { return screen; }
bool navigating=false;
bool navigationVisible() { return navigating; }
}
namespace radio {
enum class State { OFF, WINDOW };
State current=State::OFF;
State state() { return current; }
bool live() { return false; }
bool altitudePackets() { return false; }
}
namespace dlog {
void flush() {}
bool urgent() { return false; }
struct Counts { unsigned sdFail=0,powerFail=0,envFail=0; };
Counts& counters() { static Counts c; return c; }
}
namespace ota { bool exclusive() { return false; } }

namespace {
void ignoreLog(const char*,...) {}
#define LOGI(module,...) ignoreLog(__VA_ARGS__)
#define LOGW(...) ((void)0)
#define LOGD(...) ((void)0)
#define LOGE(...) ((void)0)
struct {
  uint8_t rec=1;
  uint8_t getUChar(const char*,uint8_t) { return rec; }
  size_t putUChar(const char*,uint8_t value) { rec=value; return 1; }
  uint32_t getULong(const char*,uint32_t) { return 1; }
} g_prefs;
unsigned sentAnchors,navAnchors;
struct { void append(const proto::Point& p) { if (p.startAnchor) ++navAnchors; } } g_navigationTrack;
uint32_t g_navigationHike,g_lastEnvMs,g_lastResyncS,g_lastSelftestMs,g_altitudeGpsTime,g_tick,g_timerSampleMs;
bool g_gpsDiagnostic,g_fixAnnounced,g_sampleWithRadio,g_sampleWithGps,g_firstPowerTick;
storage::WriteFault g_sdError;
GpsOverride g_consoleGps;
campsleep::Motion g_campMotion;
campsleep::Cadence g_cadence;
campsleep::Stats g_campStats{};
void saveGpsDiagnostic(const spoof::Detector&,const spoof::Input&,const spoof::Diagnostic::Meta&,spoof::Result) {}
void ensureStorage() {}
// An already restored active hike. Storage retry faults have their own suite.
[[maybe_unused]] bool restoreSavedTrack(bool) { return true; }
void saveRecordCheckpoint() {}
void sendPacketEvent(const uint8_t* bytes,size_t length) {
  proto::Point p{};
  if (proto::decodePoint(bytes,length,p) && p.startAnchor) ++sentAnchors;
}
void onClockJump(int32_t) { assert(false); }
bool quietAltitude=false;
bool altitudeMpuQuiet(uint32_t) { return quietAltitude; }
bool saveAltitudeCheckpoint() { return true; }
uint32_t simulatedStallMs=0;
void updateAlerts(uint8_t) { baseMs+=simulatedStallMs; }
void updatePressureTrend() {}
void saveLoadProfile() {}
bool sdFault() { return g_sdError; }
void flushLog() {}
void watchState() {}
void publishReadings() {}
#include "tick.inc"

enum Signal { Sky, Silence, Void, Poor, Jump, Repeat, Mismatch, NearJump, Walking };
void fix(Signal signal) {
  if (!gps::isOn()) return;
  if (signal==Silence) {
    // The main loop still visits the empty port during a signal outage.
    // A blocked main loop (with queued data) is exercised by queue.cpp.
    assert(!Serial1.available());
    gps::poll();
    return;
  }
  const uint32_t time=(signal==Repeat?0:clockx::now())%86400;
  char epoch[12],body[120],line[140];
  snprintf(epoch,sizeof(epoch),"%02u%02u%02u",time/3600,(time/60)%60,time%60);
  const char* lat=signal==Jump?"5100.0000":(signal==NearJump?"5001.8450":"5000.0000");
  if (testLatitude) lat=testLatitude;
  Serial1.input.clear();
  Serial1.cursor=0;
  char walkingLatitude[18];
  if (signal==Walking) {
    snprintf(walkingLatitude,sizeof(walkingLatitude),"50%09.6f",60*(t+1)*.75/111194.92664);
    lat=walkingLatitude;
  }
  snprintf(body,sizeof(body),"GNRMC,%s.000,%c,%s,N,02000.0000,E,2.4,90,210926,,,A",
           epoch,signal==Void?'V':'A',lat);
  assert(nmea::buildCommand(body,line,sizeof(line)));
  Serial1.input+=line;
  snprintf(body,sizeof(body),"GNGGA,%s.000,%s,N,02000.0000,E,%d,08,%.1f,%s,M,0,M,,",
           epoch,signal==Mismatch?"5100.0000":lat,signal==Void?0:1,signal==Poor?6.0:1.0,gpsHeight);
  assert(nmea::buildCommand(body,line,sizeof(line)));
  Serial1.input+=line;
  assert(nmea::buildCommand("GPGSA,A,3,03,06,09,12,15,18,,,,,,,1.6,0.8,1.3,1",line,sizeof(line)));
  Serial1.input+=line;
  gps::poll();
}

unsigned powered;
void start(uint16_t period=60,uint16_t interval=10,uint8_t pct=80,bool altitude=false) {
  gps::power(false);
  gps::begin();
  Serial1=Uart{};
  baseMs+=t*1000+100000;
  powered=t=0;
  (void)point; // The shared storage fixture also offers sample POINTs.
  setup(altitude);
  sensors::envReads=sensors::powerReads=0;
  sensors::overridePower=false;
  g_sampleWithGps=g_sampleWithRadio=false;
  g_lastEnvMs=0;
  P=Persist();
  H={};
  H.id=hikeId;
  H.phase=hike::ACTIVE;
  N={};
  N.pwr={true,3.8f,60,pct,false};
  S=Settings();
  S.strideM=.75f;
  S.gpsMode=period?logic::GPS_PULSE:logic::GPS_ALWAYS;
  S.gpsPulseS=period;
  P.pulse.configure(period);
  P.hikeStart=hikeId;
  P.power.config().logMovingS=interval;
  P.power.update(hikeId-1,pct,0);
  P.recording=true;
  P.altitudeEnabled=altitude;
  g_altitudeGpsTime=0;
  P.stepDet.setCount(10);
  P.nextLogAt=hikeId;
  P.lastFlushAt=hikeId;
  ui::navigating=ui::screen=false;
  radio::current=radio::State::OFF;
  g_consoleGps.clear();
}

void tick(Signal signal=Sky,bool walk=true) {
  fix(signal);
  if(walk && P.recording) P.stepDet.setCount(P.stepDet.count()+1);
  secondTick(1000);
  assert(N.gpsOn==gps::isOn() && powerPin==gps::isOn() && Serial1.running==gps::isOn());
  assert(!g_sdError);
  powered+=N.gpsOn;
  ++t;
}

unsigned records(unsigned maxInterval=0,bool verbose=false) {
  flushCamp();
  assert(storage::verifyClosedCheckpoint());
  uint32_t previous=0;
  unsigned accepted=0;
  for(unsigned i=0;i<storage::pointCount();++i) {
    proto::Point p{};
    assert(storage::readPoint(i,p));
    if(i>0) assert(p.time>previous && (!maxInterval || p.time-previous<=maxInterval));
    previous=p.time;
    if (p.src==1) {
      assert(!p.uncertain && !p.spoof && p.lat7==500000000 && p.lon7==200000000);
      if (verbose) printf(" gps@%u",p.time-hikeId);
      ++accepted;
    }
  }
  if(verbose) printf(" | %u starts, %us powered, %u GPS, %u records\n",
                     Serial1.starts,powered,accepted,storage::pointCount());
  return accepted;
}
}

namespace {
proto::Point readAt(unsigned i) {
  proto::Point p{};
  assert(storage::readPoint(i,p));
  return p;
}

// Repeatable receiver duty-time model, not an electrical current measurement.
// Run with GPS_HOURS=1 bash test_host/gps/check.sh from firmware/.
void hourProfiles() {
  for(unsigned period:{0,15,30,60,120,300,600}) {
    for(unsigned charge:{80,12,4}) {
      if(charge!=80 && period!=60) continue;
      for(Signal signal:{Sky,Silence,Poor}) {
        start(period,10,charge);
        while(t<3600) tick(signal);
        const auto accepted=records();
        const unsigned expected=charge==4 ? 12 : (charge==12 ? 60 : (period ? 3600/period : 359));
        assert(accepted==(signal==Sky ? expected : 0));
        assert(powered<=3600);
        printf("GPS=%3u charge=%2u %-7s %4us ON, %3u starts, %3u GPS saved in %3u samples\n",
               period,charge,signal==Sky?"sky":signal==Silence?"silent":"poor",powered,Serial1.starts,accepted,storage::pointCount());
      }
    }
  }
}

void profile() {
  for(unsigned period:{15,30,60,120,300,600}) {
    start(period);
    while(t<period*3) tick();
    printf("period %3u:",period);
    records(10,true);
  }
  for(unsigned pct:{12,4}) {
    const unsigned period=pct==12?60:300;
    for(Signal signal:{Sky,Silence}) {
      start(60,10,pct);
      while(t<3*period) tick(signal);
      printf("charge %u%% %s:",pct,signal==Sky?"sky":"tunnel");
      records(0,true);
    }
  }
}

void absoluteAltitudeRange() {
  struct Case { const char* gps; float baro; int16_t legacyGps,legacyBaro,raw; };
  const Case cases[] = {
    {"4200.4",4181.1f,proto::NA16,proto::NA16,4200},
    {"8848.9",3276.7f,proto::NA16,32767,8849},
    {"3276.7",3276.71f,32767,proto::NA16,3277},
    {"3276.71",-3276.7f,proto::NA16,-32767,3277},
    {"-3276.7",-3276.71f,-32767,proto::NA16,-3277},
    {"-3276.8",INFINITY,proto::NA16,proto::NA16,-3277},
    {"-430.4",12.3f,-4304,123,-430},
    {"",NAN,proto::NA16,proto::NA16,proto::NA16},
  };
  for (bool extended : {false,true}) for (const auto& test : cases) {
    gpsHeight=test.gps;
    start(0,60,80,extended);
    while (t<8) tick();
    assert(N.src==1 && N.fix);
    N.env.altBaro=test.baro;
    P.altitudeEstimate.relativeM=3400;
    const auto status=makeStatus();
    assert(status.altGps10==test.legacyGps && status.altBaro10==test.legacyBaro);
    assert(status.relativeAltM==(extended ? 3400 : proto::NA16));
    logPoint();
    flushCamp();
    const auto p=readAt(storage::pointCount()-1);
    assert(p.src==1 && p.altGps10==test.legacyGps && p.altBaro10==test.legacyBaro);
    assert(p.relativeAltM==(extended ? 3400 : proto::NA16));
    assert(p.rawGpsAltM==(extended ? test.raw : proto::NA16));
    assert(SD.data[track].size()==storage::pointCount()*(extended ? proto::POINT_ALT_SIZE : proto::POINT_SIZE));
  }
  gpsHeight="12";
}

void invalidGpsSeries() {
  struct Case { const char* gps; int16_t raw; };
  const Case cases[] = {
    {"99999",proto::NA16}, {"-99999",proto::NA16}, {"1099511627776",proto::NA16},
    {"32767.5",proto::NA16}, {"-32767.5",proto::NA16},
    {"32767",32767}, {"-32767",-32767}, {"8848.9",8849}, {"-430",-430}
  };
  for (const auto& test:cases) {
    start(0,10,80,true);
    N.env={true,16,16,80,1000,90,35};
    gpsHeight=test.gps;
    while(t<60) tick();
    flushCamp();
    const auto p=readAt(storage::pointCount()-1);
    const bool usable=test.raw!=proto::NA16;
    assert(N.src==1 && N.fix && !N.spoof && N.altValid==usable);
    assert(p.src==1 && p.rawGpsAltM==test.raw);
    assert(!!(p.altitudeFlags&proto::ALT_GPS_USED)==usable);
    assert(isfinite(P.altitudeFilter.checkpoint().gpsDatumM)==usable);
    if (!usable) {
      // After a minute of invalid heights, normal fixes must establish
      // their own datum, not drive a fictitious descent for the next hour.
      gpsHeight="90";
      while(t<3660) tick();
      assert(P.altitudeFilter.checkpoint().gpsDatumM==90);
      assert(P.altitudeEstimate.relativeM==0 && P.altitudeEstimate.correctionM==0);
    }
  }
  gpsHeight="12";
}

void periods() {
  invalidGpsSeries();
  absoluteAltitudeRange();
  for (bool altitude:{false,true}) {
    for(unsigned period:{15,30,60,120,300,600}) {
      for(unsigned interval:{5,10,15,30,60}) {
        start(period,interval,80,altitude);
        while(t<period*3) {
          P.pulse.configure(period); // A reconnect may reapply the same settings.
          tick();
        }
        assert(Serial1.starts==3 && Serial1.stops==3);
        assert(records(interval)==3);
        const unsigned normal=(t+interval-1)/interval;
        assert(storage::pointCount()>=normal && storage::pointCount()<=normal+3);
        bool hasGps[3]={};
        for(unsigned i=0;i<storage::pointCount();++i) {
          const auto p=readAt(i);
          if(p.src==1) {
            assert(p.breakBefore);
            const unsigned pulse=(p.time-hikeId)/period;
            assert(pulse<3 && !hasGps[pulse]);
            hasGps[pulse]=true;
          }
        }
      }
    }
  }
}

void timeout() {
  for (Signal missing:{Void,Silence,Poor,Repeat,Mismatch}) {
    start();
    while(t<=20) tick(missing);
    assert(!N.gpsOn && powered==20 && records(10)==0);
    while(t<60) tick(Silence);
    assert(Serial1.starts==1);
    tick();
    assert(Serial1.starts==2);
  }
  for(unsigned first:{14,15,16}) {
    start();
    baseMs=UINT32_MAX-16000;
    while(t<=20) tick(t<first?Silence:Sky);
    assert(!N.gpsOn && powered==20);
    assert(records(10)==(first<=15?1u:0u));
    if(first==15) assert(readAt(2).src==1 && readAt(2).time==hikeId+20);
  }
}

void altitudeAcrossRestart() {
  for (bool automatic : {false,true}) {
    start(60,10,80,true);
    N.now=clockx::now();
    N.env={true,16,16,80,1000,90,35};
    P.altitudeEstimate.relativeM=20;
    P.altitudeEstimate.correctionM=4.5;
    P.altitudeFlags=proto::ALT_GPS_USED;
    logPoint();
    flushCamp();
    // The filter was restored from SD. The ambient sample at power-up
    // is current, while the relative estimate is still from the old leg.
    t+=300;
    N.now=clockx::now();
    N.env={true,15,15,75,995,132,34};
    P.recording=automatic;
    H.phase=automatic ? hike::ACTIVE : hike::RECOVERY;
    logPoint(true);
    flushCamp();
    H.phase=hike::ACTIVE;
    resumeRecording(true);
    t+=1;
    N.now=clockx::now();
    P.altitudeEstimate.relativeM=62;
    P.altitudeFlags=0;
    logPoint();
    // Manual measurement pause has a genuine first reading, keep it.
    P.measurementGapPending=true;
    N.now+=60;
    P.altitudeEstimate.relativeM=71;
    logPoint();
    records();
    assert(storage::pointCount()==4);
    assert(readAt(0).relativeAltM==20 && readAt(0).altCorrection10==45);
    const auto gap=readAt(1);
    assert(gap.src==proto::SRC_PAUSE && gap.breakBefore && gap.pressPa==99500);
    assert(gap.altBaro10==1320 && gap.tempRaw100==1500 && gap.hum100==7500);
    assert(gap.relativeAltM==proto::NA16 && gap.altCorrection10==proto::NA16 && !gap.altitudeFlags);
    assert(readAt(2).relativeAltM==62 && readAt(2).altCorrection10==45);
    assert(readAt(3).measurementGap && readAt(3).relativeAltM==71);
  }
}

void sameSecondAnchor() {
  start();
  while(t<6) tick();
  N.now=clockx::now();
  proto::Command c{};
  c.time=hikeId;
  c.lat7=500000000;
  c.lon7=200000000;
  assert(commitStart(c)==proto::ACK_OK);
  while(t<12) tick();
  assert(records(10)==1);
  assert(readAt(1).startAnchor && readAt(1).time==hikeId+6);
  assert(readAt(2).src==1 && readAt(2).time==hikeId+7);
}

void pauseAndFrequencyChange() {
  // A diagnostic ON at rest, or OFF while moving, must not override
  // automatic power after even a short manual pause.
  for(bool on:{false,true}) {
    start(0);
    if(on) P.stepDet.setCount(0);
    g_consoleGps.set(on,millis());
    gps::power(on);
    tick(Silence,false);
    assert(P.power.moving()!=on && powerPin==on && Serial1.running==on);
    assert(commitMeasurementRecording(false)==proto::ACK_OK);
    assert(!gps::isOn() && !powerPin && !Serial1.running);
    tick(Silence,false);
    assert(commitMeasurementRecording(true)==proto::ACK_OK);
    tick(Silence,false);
    assert(P.power.moving()!=on && powerPin!=on && Serial1.running!=on);
  }
  start(600);
  while(t<10) tick();
  assert(records(10)==1);
  assert(commitMeasurementRecording(false)==proto::ACK_OK);
  const unsigned before=storage::pointCount();
  while(t<46) tick();
  assert(!N.gpsOn && storage::pointCount()==before);
  assert(commitMeasurementRecording(true)==proto::ACK_OK);
  tick();
  assert(N.gpsOn);
  while(t<56) tick();
  assert(records()==2);
  assert(readAt(before).measurementGap);
  assert(readAt(storage::pointCount()-1).breakBefore);
  P.pulse.configure(30);
  tick();
  assert(N.gpsOn);
  while(t<86) tick();
  assert(records()==3);
}

void pulseDistance() {
  // A 0.75 m step and a consistent GPS position each second.
  // begin() resets the UART and the scheduler, not the tested algorithms.
  for (unsigned period:{15,30,60,120,300,600}) {
    start(period);
    P.stepDet.setCount(0);
    while(t<3600) {
      tick(Walking);
      if (N.src==0) assert(P.distM==.75*t);
      assert(P.distM<=.75*t && makeStatus().distM==uint32_t(P.distM));
    }
    assert(P.distM==2700 && makeStatus().steps==3600);
  }
  start(15);
  P.stepDet.setCount(0);
  while (t<17) tick(Walking);
  assert(P.distM==12); // second accepted fix, not enough for a GPS span
  assert(commitMeasurementRecording(false)==proto::ACK_OK);
  while (t<500) tick(Silence,false);
  assert(commitMeasurementRecording(true)==proto::ACK_OK);
  tick(Silence);
  assert(P.distM==12.75); // no carry across a manual pause
  puts("PASS: six hour-long pulse profiles, live STATUS, pause and GPS loss");
}

void campAndWake() {
  start(600);
  while(t<10) tick();
  while(t<330) tick(Sky,false);
  assert(P.power.state()==logic::CAMP && !N.gpsOn && Serial1.starts==1);
  assert(storage::verifyClosedCheckpoint());
  const unsigned stored=storage::pointCount();
  const auto saved=SD.data[track];
  // Retain only the recording state, reset the UART and the millisecond clock.
  const Persist snapshot=P;
  gps::begin();
  N={};
  P=snapshot;
  P.stepDet.resume();
  N.pwr={true,3.8f,60,80,false};
  baseMs=0u-t*1000;
  assert(storage::begin());
  storage::openHike(hikeId);
  assert(storage::pointCount()==stored && SD.data[track]==saved);
  assert(readAt(1).src==1);
  while(t<339) tick();
  assert(!N.gpsOn);
  tick();
  assert(N.gpsOn && P.power.state()==logic::MOVING);
  while(t<350) tick();
  assert(records()==2);
  assert(readAt(storage::pointCount()-1).breakBefore);
}

void tunnelAndJump() {
  start(0);
  while(t<12) tick();
  assert(N.src==1);
  tick(Void);
  assert(!N.fix && N.src==0);
  while(t<60) tick(Silence);
  while(t<65) { tick(); assert(N.src==0); }
  tick();
  assert(N.src==1 && P.gpsBreakPending);
  while(t<72) tick();
  assert(readAt(7).src==1 && readAt(7).breakBefore);
  while(t<390) { tick(Jump); assert(N.src==0 && N.recovering); }
  while(t<400) { tick(); assert(N.src==0 && N.recovering); }
  tick();
  assert(N.src==1 && !N.recovering);
  assert(readAt(8).uncertain && readAt(40).breakBefore);
  records(10);

  start();
  while(t<60) tick();
  while(t<120) tick(Jump);
  assert(records(10)==1 && readAt(7).uncertain && readAt(8).uncertain);
  while(t<136) { tick(); assert(N.src==0); }
  tick();
  assert(N.src==1 && records(10)==2);
}
}

namespace {
void economy() {
  for (uint8_t pct:{12,4}) {
    unsigned interval=pct==12?60:300;
    for (unsigned first:{1,15,16}) {
      start(60,10,pct);
      while(t<3*interval) tick(t%interval<first?Silence:Sky);
      assert(Serial1.starts==3 && Serial1.stops==3);
      assert(records(interval)==(first<=15?3u:0u));
      assert(storage::pointCount()==3);
      assert(powered==(first==1?18u:60u));
    }
    start(60,10,pct);
    ui::screen=true;
    while(t<7) tick();
    assert(N.gpsOn && N.src==1 && records()==1);
    tick();
    assert(!N.gpsOn);
    start(60,10,pct);
    radio::current=radio::State::WINDOW;
    while(t<7) tick();
    assert(N.gpsOn && N.src==1 && records()==1);
    start(60,10,pct);
    g_consoleGps.set(true,millis());
    while(t<9) tick();
    assert(N.gpsOn==(pct==12));
  }
}

void longSleepForecasts() {
  for (uint32_t seconds : {60,120}) {
    start();
    N.pwr={true,4.15f,75,100,false};
    auto& avg=P.dischargeAverage;
    for (int i=0;i<120;++i) avg.observe(75,1000,false,true,4.15f,100);
    // Synthetic low sleep current, not a measured autonomy claim.
    // Keep a full 24 h at this load after the initial radio session
    // has completely aged out of the first hourly bucket.
    for (unsigned i=0;i<26*3600/seconds;++i) {
      avg.observeDeep(.5f,seconds*1000);
      avg.observe(75,250,false,false,4.15f,100);
    }
    const float h=avg.hoursLeft(100,5000);
    const auto status=makeStatus();
    assert(!(status.flags&proto::F_CHARGING));
    assert(status.avgMa10>0 && status.battPct==100);
    if (seconds==60) {
      assert(h>6000 && h<6553.5f && status.hoursLeft10==lroundf(h*10));
      assert(status.forecast==uint8_t(battery::Forecast::Ready));
    } else {
      assert(h>7500 && status.hoursLeft10==0);
      assert(status.forecast==uint8_t(battery::Forecast::Missing));
    }
  }
}

void pauseDuringJump() {
  for(unsigned duration:{1,10,360}) {
    start(0);
    while(t<15) tick();
    while(t<21) { tick(Jump); assert(N.recovering); }
    assert(commitMeasurementRecording(false)==proto::ACK_OK);
    const unsigned resumed=t+duration;
    while(t<resumed) tick(Silence,false);
    assert(commitMeasurementRecording(true)==proto::ACK_OK);
    // A pause must not turn a known 111 km jump into a trusted point.
    while(t<resumed+30) { tick(Jump); assert(N.src!=1); }
    assert(N.recovering);
    while(t<resumed+40) { tick(); assert(N.src!=1); }
    tick();
    assert(N.src==1 && !N.recovering);
    records();
  }
}
}

namespace {
void preservePulseRecovery() {
  // A poor RMC still advances warm-up. The first usable position can
  // arrive at the exact 20-second deadline.
  start();
  while(t<20) tick(Poor);
  tick(Sky);
  assert(!N.gpsOn && records(10)==1);
  assert(readAt(2).time==hikeId+20 && readAt(2).src==1);

  // The last good anchor is the last checked fix, not the first stored
  // fix. At 66 s, a 3.42 km leap exceeds 200 + 55 * (66 - 8) meters.
  start();
  while(t<60) tick();
  while(t<=66) tick(NearJump);
  assert(N.src==0 && N.recovering && (N.spoofMask & spoof::R_JUMP));

  // The hiker opens navigation as the automatic search would end.
  // Power cycling just beforehand loses already acquired RMCs or forces
  // a receiver restart. The two lags are synthetic test conditions.
  for (uint32_t lag:{1u,19u}) {
    start();
    while(t<60) tick();
    const uint32_t first=lag==1 ? 83 : 84;
    while(t<=first) {
      ui::screen=ui::navigating=t>=80;
      const bool ready=t>=78 && gps::onSeconds()>=lag;
      tick(ready?Sky:Void);
      if(t<=first) assert(N.src==0);
    }
    assert(N.gpsOn && N.src==1 && !N.recovering);
  }
}
}

namespace {
// Synthetic loads make the amount attributable to each GPS/BLE second exact.
// The GPS driver, scheduler, SD writes and accounting run unmodified.
void quietCampSchedule() {
  for (const unsigned logS : {1u, 37u, 60u, 600u}) {
    start(0,10,80,true);
    P.stepDet.setCount(0);
    P.power.config().logCampS=logS;
    baseMs=UINT32_MAX-9613; // elapsed milliseconds roll over inside the first minute
    N.env={true,16,16,45,1000,120,20};
    quietAltitude=true;
    g_campMotion.reset();
    g_cadence.sampled();
    S.beaconS=30;
    P.nextBeaconAt=hikeId+17;
    const unsigned duration=logS==1 ? 120 : 3600;
    g_campStats.envSkipped=UINT32_MAX-10;
    for (;t<duration;) {
      for (unsigned i=0;i<25;++i)
        g_campMotion.sample(millis()-960+i*40,0,0,1,false);
      bool beacon=clockx::now()==P.nextBeaconAt;
      const bool log=clockx::now()==P.nextLogAt;
      const unsigned before=sensors::envReads;
      tick(Silence,false);
      if (log || beacon) assert(sensors::envReads==before+1);
      if (beacon) P.nextBeaconAt+=60;
      assert(N.now+1==clockx::now() && !N.gpsOn && P.power.state()==logic::CAMP);
      assert(millis()-g_lastEnvMs<=5000 && sensors::powerReads==t);
    }
    assert(records(logS)==0 && storage::pointCount()==(duration+logS-1)/logS);
    assert(g_campStats.envSkipped-(UINT32_MAX-10)==duration-sensors::envReads);
    for(unsigned i=0;i<storage::pointCount();++i)
      assert(readAt(i).time==hikeId+i*logS);
    printf("CAMP log=%us, %us: BME=%u INA=%u points=%u\n",
           logS,t,sensors::envReads,sensors::powerReads,storage::pointCount());
    if(logS!=1) assert(sensors::envReads<duration/4);
    else assert(sensors::envReads==t);
  }
  // Every veto must force a fresh conversion even one second after the last.
  auto poll=[&](bool expect, bool motion=false) {
    for(unsigned i=0;i<25;++i)
      g_campMotion.sample(millis()-960+i*40,0,0,1,motion);
    unsigned before=sensors::envReads;
    tick(Silence,false);
    assert(sensors::envReads==before+unsigned(expect));
  };
  poll(true); // scheduled log at t=3600
  poll(false);
  ui::screen=true; poll(true); ui::screen=false;
  radio::current=radio::State::WINDOW; poll(true);
  radio::current=radio::State::OFF; poll(true);
  quietAltitude=false; poll(true); quietAltitude=true;
  N.env.ok=false; poll(true); N.env.ok=true;
  poll(true,true);
  poll(true);
  // A spike across a long interval must not be absorbed as weather and
  // then leave its inverse in the altitude when the next interval is short.
  S.beaconS=0;
  for(unsigned i=0;i<100;++i) {
    for(unsigned j=0;j<25;++j)
      g_campMotion.sample(millis()-960+j*40,0,0,1,false);
    tick(Silence,false);
  }
  assert(P.altitudeEstimate.stationary);
  P.nextLogAt=clockx::now()+60;
  while (millis()-g_lastEnvMs<5000) poll(false);
  const auto held=P.altitudeEstimate.relativeM;
  N.env.pressHpa=1000.08f;
  poll(true);
  assert(P.altitudeFilter.needsPressureCheck());
  N.env.pressHpa=1000;
  poll(true);
  assert(!P.altitudeFilter.needsPressureCheck() && P.altitudeEstimate.stationary);
  assert(fabs(P.altitudeEstimate.relativeM-held)<.001);
  poll(false);
  quietAltitude=false;
  g_campMotion.reset();
}

void powerSchedule() {
  for (unsigned period : {0,15,30,60,600}) for (bool window : {false,true}) {
    start(period);
    sensors::overridePower=true;
    double expected=0;
    unsigned previous=0;
    while (t<3600) {
      const bool ble=window && t%30<2;
      radio::current=ble ? radio::State::WINDOW : radio::State::OFF;
      const float ma=45+(gps::isOn()?36:0)+(ble?32:0);
      sensors::input={true,3.90f,ma,70,false};
      expected+=ma/3600.0;
      tick();
      if (sensors::powerReads!=previous) {
        assert(sensors::powerReads==previous+1);
        ++previous;
      }
      assert(N.pwr.currentMa==ma && g_sampleWithRadio==ble);
      const auto status=makeStatus();
      assert(!(status.flags&proto::F_CHARGING));
      if (t>=60) assert(status.forecast==uint8_t(battery::Forecast::Ready));
    }
    assert(std::abs(P.usedMah-expected)<.01);
    if (!window) {
      assert(sensors::envReads==720);
      assert(sensors::powerReads>=720 && sensors::powerReads<=1200);
    }
    records();
  }
}

void powerChanges() {
  start(30);
  sensors::overridePower=true;
  sensors::input={true,3.90f,45,70,false};
  tick();
  assert(gps::isOn());
  const float before=P.usedMah;
  sensors::input={false,NAN,NAN,100,false};
  for (unsigned i=0;i<4;++i) {
    tick();
    assert(P.usedMah==before && !N.pwr.batteryKnown());
    assert(makeStatus().forecast==uint8_t(battery::Forecast::Missing));
  }
  assert(sensors::powerReads==2 && sensors::envReads==1);
  sensors::input={true,3.90f,81,70,false};
  tick();
  assert(P.usedMah>before && N.pwr.currentMa==81);
  assert(commitMeasurementRecording(false)==proto::ACK_OK);
  const auto samples=sensors::powerReads;
  const auto used=P.usedMah;
  while (t<75) tick(Silence,false);
  assert(!gps::isOn() && sensors::powerReads==samples && P.usedMah==used);
  assert(commitMeasurementRecording(true)==proto::ACK_OK);
  sensors::input={true,3.90f,45,70,false};
  tick();
  assert(sensors::powerReads==samples+1 && N.pwr.currentMa==45 && gps::isOn());
  sensors::input={true,3.90f,81,70,false};
  tick();
  assert(sensors::powerReads==samples+2 && N.pwr.currentMa==81);
  records();
}
}

namespace {
std::string consoleCommand(const char* line) {
  struct {
    std::string answer;
    void println(const char* s) { answer=s; }
  } Serial;
  if (false) {
#include "diagnostic.inc"
  }
  assert(!Serial.answer.empty());
  return Serial.answer;
}

void diagnosticGps() {
  start();
  assert(commitMeasurementRecording(false)==proto::ACK_OK);
  const auto samples=sensors::powerReads;
  const auto answer=consoleCommand("gps on");
  // No UART processing or battery monitoring is performed on manual pause.
  for(t=0;t<=3600;++t) secondTick(1000);
  printf("manual pause, gps on after 1 h: pin=%u UART=%u reads=%u\n",
         powerPin,Serial1.running,sensors::powerReads-samples);
  fflush(stdout);
  assert(!powerPin && !Serial1.running && !gps::isOn() && !N.gpsOn);
  assert(!Serial1.starts && !sensors::envReads && sensors::powerReads==samples);
  assert(answer.find("Пауза")!=std::string::npos && !storage::pointCount());

  start();
  H.phase=hike::IDLE;
  P.recording=false;
  baseMs=UINT32_MAX-400000;
  consoleCommand("gps on");
  for(unsigned i=0;i<600;++i) {
    tick(Silence,false);
    assert(gps::isOn());
  }
  tick(Silence,false);
  assert(!gps::isOn() && powered==600);
  consoleCommand("gps on");
  tick(Silence,false);
  consoleCommand("gps auto");
  tick(Silence,false);
  assert(!gps::isOn());
  consoleCommand("gps on");
  tick(Silence,false);
  consoleCommand("gps off");
  assert(!gps::isOn() && !Serial1.running);

  // The console override lives in ordinary RAM. Only Persist is carried
  // across a reset. A critical transition cancels a forced ON for good.
  GpsOverride request;
  for(uint32_t time : {0u, UINT32_MAX-1}) {
    request.set(true,time);
    assert(request.wanted(false,false,time+599999));
    assert(!request.wanted(false,false,time+600000));
    request.set(true,time);
    assert(!request.wanted(false,false,time+0x90000000u));
    request.set(true,time);
    assert(!request.wanted(false,true,time+1));
    assert(request.wanted(true,true,time+2));
    assert(!request.wanted(false,false,time+3));
    request.set(false,time);
    assert(!request.wanted(true,false,time+599999));
    assert(request.wanted(true,false,time+600000));
    request.set(true,time);
    request=GpsOverride{};
    assert(!request.wanted(false,false,1));
  }
  puts("PASS: GPS diagnostic pause, timeout, auto, OFF, critical, restart and wrap");
}
}

#include "start_anchor.inc"

namespace {
void kilometerBell() {
  for (unsigned period:{0,15,30,60,120,300,600}) for (bool sky:{false,true}) {
    start(period);
    P.stepDet.setCount(0);
    S.kilometerBell=1;
    ui::bells=0;
    char path[18];
    while(t<3600) {
      snprintf(path,sizeof(path),"50%09.6f",60*(t+1)*1.25/111194.92664);
      testLatitude=path;
      const uint32_t before=makeStatus().distM;
      tick(sky ? Sky : Silence);
      const uint32_t after=makeStatus().distM;
      assert(after>=before && after==uint32_t(P.distM));
      assert(ui::bells==after/1000);
    }
    assert(ui::bells>=2 && (sky || makeStatus().distM==2700));
    testLatitude=nullptr;
  }
  for(unsigned scenario=0;scenario<10;++scenario) {
    start(60,10,scenario==7 ? 12 : 80);
    P.stepDet.setCount(0);
    S.kilometerBell=scenario!=0;
    S.sound=scenario==1 ? 1 : scenario==2 ? 2 : 0;
    ui::bells=0;
    while(t<1333) tick(Silence);   // 999.75 m
    assert(makeStatus().distM==999 && !ui::bells);
    if (scenario==3) ui::playing=true;
    if (scenario==4) {
      assert(commitMeasurementRecording(false)==proto::ACK_OK);
      for (unsigned i=0;i<60;++i) tick(Silence,false);
      assert(commitMeasurementRecording(true)==proto::ACK_OK);
    }
    if (scenario==5) N.kilometerBell={}; // volatile state lost on deep wake
    if (scenario==6) N.kilometerBell.restored(H.id,P.distM);
    if (scenario==9) simulatedStallMs=1000;
    if (scenario==8) {
      g_sdError=true;
      P.stepDet.setCount(P.stepDet.count()+1);
      secondTick(1000);
      ++t;
      g_sdError=false;
    } else tick(Silence);
    simulatedStallMs=0;
    assert(makeStatus().distM==1000 && !ui::bells);
    ui::playing=false;
    S.sound=0;
    S.kilometerBell=1;
    while(t<1550) tick(Silence);
    assert(!ui::bells);
    while(t<2800) tick(Silence);
    assert(ui::bells==(scenario==7 ? 0u : 1u));
  }
  puts("PASS: optional kilometer, STATUS with/without GPS, pause, alarm, mute, wake and recovery");
}
}

// A transient failed pause used to leave ACK_BUSY latched even after
// the only queued point was confirmed on a later RECORD(false).
void pauseRetry() {
  for (bool alt : {false,true}) for (unsigned failure=0;failure<5;++failure) {
    g_sdError=false;
    storage::restoreCampHead(nullptr);
    start(0,10,81,alt);
    P.stepDet.setCount(0);
    P.power.config().logCampS=60;
    for (int i=0;i<5;i++) tick(Silence,false);
    assert(P.recording && P.campN==1);
    const auto width=alt?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
    if (failure==0) SD.shortWrite=1;
    if (failure==1) SD.partial=width-1;
    if (failure==2) SD.underreport=true;
    if (failure==3) SD.dirs.insert(track); // FakeSD refuses append on this path
    if (failure==4) SD.refuseFurtherWrites=true;
    assert(commitMeasurementRecording(false)==proto::ACK_BUSY);
    assert(g_sdError && P.recording && P.campN==1);
    if (failure==3) SD.dirs.erase(track);
    if (failure==4) {
      for (int n=0;n<3;n++) assert(commitMeasurementRecording(false)==proto::ACK_BUSY);
      assert(g_sdError && P.recording && P.campN==1 && SD.data[track].empty());
      SD.refuseFurtherWrites=false;
    }
    assert(commitMeasurementRecording(false)==proto::ACK_OK);
    assert(!g_sdError && !P.recording && !P.campN && storage::verifyClosedCheckpoint());
    assert(storage::pointCount()==1 && SD.data[track].size()==width);
    const auto snapshot=SD.data;
    assert(commitMeasurementRecording(false)==proto::ACK_OK && SD.data==snapshot);
    assert(commitMeasurementRecording(true)==proto::ACK_OK && P.recording);
    assert(SD.data==snapshot);
  }
  puts("PASS: RECORD pause retry after failed open, short, torn, unacknowledged and repeated writes, both formats");
}

int main() {
  if(std::getenv("GPS_RETRY_ONLY")) { pauseRetry(); return 0; }
  if (std::getenv("GPS_ANCHOR_ONLY")) {
    fakePsram=!std::getenv("GPS_NO_PSRAM");
    manualStartSuite();
    return 0;
  }
  if(std::getenv("GPS_HOURS")) { hourProfiles(); return 0; }
  if(std::getenv("GPS_LOW_ONLY")) { economy(); return 0; }
  if(std::getenv("GPS_PAUSE_ONLY")) { pauseDuringJump(); return 0; }
  start();
  simulatedStallMs=2050;
  g_loopTiming.begin(millis(),true);
  secondTick(1000);
  const auto slow=g_loopTiming.begin(millis(),false);
  assert(slow.total==2050 && slow.longest==2050 && !strcmp(slow.stage,"TICK"));
  g_loopTiming.suspend();
  simulatedStallMs=0;
  pauseRetry();
  kilometerBell();
  diagnosticGps();
  profile();
  fflush(stdout);
  if(std::getenv("GPS_PROFILE_ONLY")) return 0;
  periods();
  altitudeAcrossRestart();
  timeout();
  longSleepForecasts();
  sameSecondAnchor();
  pauseAndFrequencyChange();
  pulseDistance();
  campAndWake();
  tunnelAndJump();
  economy();
  pauseDuringJump();
  preservePulseRecovery();
  quietCampSchedule();
  powerSchedule();
  powerChanges();
  manualStartSuite();
  puts("PASS: pulses, timeout, lost signals, pause, frequency, camp, wake, tunnel, jumps");
  return 0;
}
