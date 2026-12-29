#include "fixture.h"
#include "altitude_filter.h"
#include "walk_distance.h"
#include "kilometer_bell.h"
#include "steps.h"
#include "spoof.h"
namespace {
// Real replay and automatic-resume decision. Only hardware, NVS and the
// gap writer are replaced. Verify staged state and a later manual retry.
hike::State H;
struct TestState {
  bool recording=false, haveGood=false, startAnchor=false, altitudeEnabled=false;
  unsigned campN=0;
  uint32_t hikeStart=hikeId, lastPointTime=0, goodTime=0;
  double distM=0, goodLat=0, goodLon=0, startLat=0, startLon=0;
  walking::Distance distance;
  steps::Detector stepDet;
  spoof::Detector spoof;
  altitude::Filter altitudeFilter;
  altitude::Estimate altitudeEstimate;
} P;
struct { float strideM=0.75f; } S;
struct { uint32_t now; walking::KilometerBell kilometerBell; } N;
bool g_sdError, g_incompleteRestore, paused;
unsigned gaps;
namespace powergate {
bool sliderProfile() { return true; }
bool switchOn() { return true; }
}
namespace clockx {
bool trusted() { return true; }
uint32_t now() { return hikeId+20; }
}
bool coldStartPaused() { return paused; }
void logPoint(bool gap) {
  assert(gap);
  ++gaps;
}
bool saveLifecycle(const hike::State& value) { H=value; return true; }
void ensureStorage() {}
void flushCamp() {}
void resumeRecording(bool enabled) { P.recording=enabled; }
void delay(int) { assert(false); }
#define LOGI(...) ((void)0)
#include "restore.inc"
#include "recover.inc"

void complete() {
  assert(P.stepDet.count()==9 && P.lastPointTime==hikeId+9);
  assert(P.distance.steps()==9 && P.distance.meters()==6 && P.distM==6);
  assert(P.haveGood && !P.startAnchor && P.goodTime==hikeId+5);
  assert(P.goodLat==60 && P.goodLon==30);
  if (P.altitudeEnabled) {
    assert(P.altitudeFilter.checkpoint().startPressureHpa==1000);
    assert(P.altitudeEstimate.relativeM==18 && P.altitudeEstimate.correctionM==4.5);
  }
  assert(!g_incompleteRestore);
}

void check(bool altitude,int fault,unsigned index=0,bool bootPaused=false) {
  setup(altitude);
  for(unsigned i=1;i<=9;++i) {
    auto p=point(i);
    p.pressPa=100000;
    p.relativeAltM=i*2;
    p.altCorrection10=i*5;
    if (i==1) p.startAnchor=true;
    if (i==5) { p.src=1; p.lat7=600000000; p.lon7=300000000; }
    assert(storage::appendPoint(p,{}));
  }
  const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
  if (fault==3) SD.data[track].at(index*width)^=1; // Undecodable record.
  if (fault==4) SD.data[track].resize(8*width+index); // Torn last record.
  const auto original=SD.data;
  storage::openHike(hikeId);
  H=hike::State{};
  H.phase=hike::ACTIVE;
  H.id=hikeId;
  hike::seal(H);
  P=TestState();
  P.altitudeEnabled=altitude;
  gaps=0;
  paused=bootPaused;
  g_incompleteRestore=g_sdError=false;
  SD.reads=0;
  if(fault==1 || fault==2) SD.shortRead=index+1;
  if(fault==2) SD.failSeek=1;
  g_incompleteRestore=!restoreSavedTrack(false);
  const unsigned restoreReads=SD.reads;
  recoverColdBoot();
  assert(SD.data==original);
  if (fault<=1) {
    complete();
    assert(restoreReads==9+(fault==1?1u:0u));
    assert(H.phase==hike::ACTIVE && P.recording && gaps==1 && !g_sdError);
  } else {
    assert(H.phase==(paused?hike::ACTIVE:hike::RECOVERY));
    assert(!P.recording && !gaps && g_incompleteRestore);
    assert(!P.haveGood && !P.startAnchor && !P.lastPointTime);
    assert(!P.stepDet.count() && !P.distM && !P.distance.steps());
    assert(!std::isfinite(P.altitudeFilter.checkpoint().startPressureHpa));
    assert(!std::isfinite(P.altitudeEstimate.relativeM));
    auto previous=H;
    if (fault==2) {
      // A retry is legal only with an initialized matching open track.
      P.hikeStart++;
      assert(!restoreSavedTrack(true));
      P.hikeStart--;
      P.altitudeEnabled=!altitude;
      assert(!restoreSavedTrack(true));
      P.altitudeEnabled=altitude;
      P.campN=1;
      assert(!restoreSavedTrack(true));
      P.campN=0;
      assert(restoreSavedTrack(true));
      complete();
      assert(restoreSavedTrack(true));
      complete();
    } else {
      assert(!restoreSavedTrack(true));
      assert(g_incompleteRestore && !P.distM && !P.lastPointTime);
    }
    assert(SD.data==original && !memcmp(&H,&previous,sizeof(H)));
  }
}
}

void recoveredNearBoundary(bool altitude) {
  setup(altitude);
  for(unsigned i=0;i<=1300;i+=100)
    assert(storage::appendPoint(point(i),{}));
  storage::openHike(hikeId);
  H.id=hikeId;
  N={};
  P=TestState();
  P.altitudeEnabled=altitude;
  assert(restoreSavedTrack(false) && P.distM==975);
  for(unsigned count=1301;count<2700;++count) {
    const double from=P.distance.meters();
    P.distance.update(hikeId+count,count,true,false,0,0,0,.75f);
    bool bell=N.kilometerBell.observe(H.id,count*1000,count,from,P.distance.meters());
    assert(bell==(count==2667)); // skip 1 km from sparse cold replay, keep 2 km
  }
}

int main() {
  for(bool altitude : {false,true}) {
    recoveredNearBoundary(altitude);
    check(altitude,0);
    for(unsigned i=0;i<9;++i) {
      check(altitude,1,i);
      check(altitude,2,i);
      check(altitude,2,i,true);
      check(altitude,3,i);
      check(altitude,3,i,true);
    }
    const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
    for(size_t i=1;i<width;++i) check(altitude,4,i);
  }
  puts("PASS: cold recovery, 201 cases including every torn POINT length");
}
