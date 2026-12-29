#include "walk_distance.h"
#include "proto.h"
#include "spoof.h"
#include <math.h>

namespace walking {
namespace {
// Keep in sync with Hikes.MAX_ROUTE_FIX_INTERVAL_MS and HikePace.MAX_SAMPLE_GAP_MS.
// Sparse measurements still carry steps during a critical-battery five-minute log.
constexpr uint32_t MAX_ROUTE_FIX_INTERVAL_S = 120;
constexpr uint32_t MAX_SAMPLE_GAP_S = 330;
}

void Distance::reset(uint32_t steps,double meters) {
  *this=Distance();
  steps_=steps;
  meters_=isfinite(meters)&&meters>=0?meters:0;
}

void Distance::update(uint32_t now,uint32_t steps,bool recording,bool gps,double lat,double lon,float hdop,float stride) {
  const uint32_t count=steps>=steps_ ? steps-steps_ : 0;
  if (steps<steps_ || (haveGps_ && now-time_>MAX_ROUTE_FIX_INTERVAL_S)) breakGeometry();
  steps_=steps;
  time_=now;
  if (!recording) { breakGeometry(); return; }
  if (!isfinite(stride)||stride<.3f||stride>1.5f) stride=.75f;
  bool validGps=gps&&isfinite(lat)&&isfinite(lon)&&lat>=-90&&lat<=90&&lon>=-180&&lon<=180;
  if (!validGps || gap_) meters_+=count*stride;
  if (validGps) {
    if (haveGps_&&!gap_) {
      double d=spoof::distanceM(lat_,lon_,lat,lon);
      if (d>fmaxf(5,isfinite(hdop)?hdop*3:5)) {
        meters_+=d;
        lat_=lat; lon_=lon;
      }
    } else { lat_=lat; lon_=lon; }
    haveGps_=true; gap_=false;
  } else gap_=true;
}

bool Distance::restorePoint(const proto::Point& p, float stride) {
  // A geometry break alone keeps steps. An interruption of measurements
  // (or a missing first sample) provides no baseline for a step delta.
  const bool recording=p.src!=proto::SRC_PAUSE;
  // Same bound as Android plausibleSteps: one extra second for POINT timestamps.
  // The earlier duration and reset checks bound both unsigned subtractions.
  const bool interrupted=!previousRecorded_ || p.measurementGap || p.time<time_ ||
      p.time-time_>MAX_SAMPLE_GAP_S || p.steps<steps_ ||
      p.steps-steps_>6u*(p.time-time_+1u);
  if (interrupted || p.breakBefore) breakGeometry();
  if (interrupted || p.time==time_) steps_=p.steps;

  const bool gps=p.src==1 && (p.lat7 || p.lon7) && !p.startAnchor && !p.spoof && !p.uncertain &&
      (p.policy2 || !spoof::recoveryOnly(p.spoofMask)) &&
      p.lat7>=-900000000 && p.lat7<=900000000 && p.lon7>=-1800000000 && p.lon7<=1800000000;
  const float hdop=p.hdop10==proto::HDOP_NA ? 0 : p.hdop10/10.0f;
  update(p.time,p.steps,recording,gps,p.lat7/1e7,p.lon7/1e7,hdop,stride);
  previousRecorded_=recording;
  return gps;
}
}
