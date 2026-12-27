#include "hike_navigation.h"

#include <math.h>
#include "spoof.h"

namespace navigation {

constexpr double RAD = M_PI / 180;

bool Coordinate::valid() const {
  return lat7 >= -900000000 && lat7 <= 900000000 &&
         lon7 >= -1800000000 && lon7 <= 1800000000;
}

double longitudeDelta(Coordinate from, Coordinate to) {
  return remainder((double(to.lon7) - from.lon7) / 1e7, 360);
}

Direction direction(Coordinate from, Coordinate to) {
  if (!from.valid() || !to.valid()) return {NAN, NAN};
  const double a = from.lat7 / 1e7 * RAD;
  const double b = to.lat7 / 1e7 * RAD;
  const double d = longitudeDelta(from, to) * RAD;
  const double east = sin(d) * cos(b);
  const double north = cos(a) * sin(b) - sin(a) * cos(b) * cos(d);
  // A pole has no local north. Coincident and antipodal points have no
  // unique initial bearing. Keep the distance without drawing a false arrow.
  const double degrees = fabs(cos(a)) < 1e-14 || east * east + north * north < 1e-28
      ? NAN : atan2(east, north) / RAD;
  return {spoof::distanceM(from.lat7 / 1e7, from.lon7 / 1e7, to.lat7 / 1e7, to.lon7 / 1e7),
          fmod(degrees + 360, 360)};
}

void Track::append(const proto::Point& point) {
  const Coordinate position{point.lat7, point.lon7};
  if (point.src != 1 || point.spoof || point.uncertain || !position.valid()) {
    needStart_ = true;
    return;
  }
  const bool startsSegment = needStart_ || point.breakBefore || point.measurementGap;
  if (!startsSegment && direction(points_[count_ - 1].position, position).meters < spacingMeters_) return;
  if (count_ == CAPACITY) compact();
  points_[count_++] = {position, startsSegment};
  needStart_ = false;
}

void Track::compact() {
  // Retain the endpoints and carry every skipped break to the next surviving point.
  size_t next = 1;
  for (size_t read = 2; read < count_; read += 2) {
    points_[next] = points_[read];
    points_[next++].startsSegment |= points_[read - 1].startsSegment;
  }
  points_[next++] = points_[count_ - 1];
  count_ = next;
  spacingMeters_ *= 2;
}

}  // namespace navigation
