#pragma once

#include <math.h>
#include <stdlib.h>
#include <stdint.h>
#include "hike_navigation.h"

namespace navigation {

// Positive = turn right. Always take the short way through north.
inline float relativeAngle(float target, float heading) {
  return remainderf(target-heading,360.0f);
}
inline float trueHeading(float magnetic, float declination) {
  return fmodf(magnetic+declination+720.0f,360.0f);
}

// Only local navigation uses this filter. Never extrapolate or use GPS
// course as a replacement for a missing magnetometer reading.
class BearingFilter {
 public:
  void reset() { average_=shown_=NAN; }
  void add(float angle,uint32_t now) {
    if (!isfinite(angle)) { reset(); return; }
    const uint32_t elapsed=now-last_;
    last_=now;
    if (!isfinite(average_) || elapsed>=300) {
      average_=shown_=angle;
      return;
    }
    const float delta=relativeAngle(angle,average_);
    const float weight=elapsed/(elapsed+120.0f);
    average_=trueHeading(average_,delta*weight);
    if (fabsf(relativeAngle(average_,shown_))>=1.5f) shown_=average_;
  }
  float read(uint32_t now) const { return now-last_<300 ? shown_ : NAN; }
 private:
  uint32_t last_=0;
  float average_=NAN,shown_=NAN;
};

struct TrueBearing {
  unsigned degrees;
  unsigned octant;  // 0 north, 1 northeast, ... 7 northwest
};

inline bool trueBearing(Direction direct, TrueBearing& out) {
  if (!isfinite(direct.meters) || direct.meters <= 10 || !isfinite(direct.degrees) ||
      direct.degrees < 0 || direct.degrees >= 360) return false;
  out.degrees = unsigned(lround(direct.degrees)) % 360;
  out.octant = ((out.degrees + 22) / 45) % 8;
  return true;
}

enum class Turn : uint8_t { Unknown, Near, Straight, Right, Left, Around };
struct Guidance {
  Turn turn=Turn::Unknown;
  int degrees=0;
};
inline Guidance guidance(Direction direct,float heading) {
  Guidance result;
  if (!(isfinite(direct.meters) && direct.meters>=0)) return result;
  if (direct.meters<=10) { result.turn=Turn::Near; return result; }
  if (!isfinite(heading) || !isfinite(direct.degrees)) return result;
  result.degrees=int(lroundf(relativeAngle(float(direct.degrees),heading)));
  result.turn=abs(result.degrees)<6 ? Turn::Straight :
              abs(result.degrees)>=175 ? Turn::Around :
              result.degrees>0 ? Turn::Right : Turn::Left;
  return result;
}

// North-up, same metres/pixel on both axes. The first 20 columns are for
// the north indicator and the scale. A distant goal must not flatten a hike.
struct Pixel { int x,y; };
class Overview {
 public:
  Overview(const Track& track,Coordinate origin,const Coordinate* goal,bool banner,uint8_t zoom=1);
  Pixel pixel(Coordinate p) const;
  // Clip before converting signed coordinates to the LCD library's uint8_t.
  bool clip(Pixel& a,Pixel& b) const;
  bool visible(Pixel p,int margin=0) const {
    return p.x>=22+margin && p.x<=127-margin && p.y>=top_+margin && p.y<=49-margin;
  }
  double metresPerPixel() const { return scale_; }
  bool goalVisible() const { return includeGoal_; }
 private:
  Coordinate origin_;
  double east(Coordinate p) const;
  double north(Coordinate p) const;
  double longitudeScale_,midX_,midY_,scale_;
  int centerY_,top_;
  bool includeGoal_=false;
};
} // namespace navigation
