#pragma once

#include <stddef.h>
#include "proto.h"

namespace navigation {

struct Coordinate {
  constexpr Coordinate(int32_t lat = 0, int32_t lon = 0) : lat7(lat), lon7(lon) {}
  int32_t lat7;
  int32_t lon7;
  bool valid() const;
};

struct Direction {
  double meters;
  double degrees;
};

Direction direction(Coordinate from, Coordinate to);
double longitudeDelta(Coordinate from, Coordinate to);

class Track {
 public:
  struct Point {
    Coordinate position;
    bool startsSegment;
  };

  void append(const proto::Point& point);
  const Point* begin() const { return points_; }
  const Point* end() const { return points_ + count_; }
  size_t size() const { return count_; }

 private:
  static constexpr size_t CAPACITY = 128;
  void compact();

  Point points_[CAPACITY];
  size_t count_ = 0;
  double spacingMeters_ = 2;
  bool needStart_ = true;
};

}  // namespace navigation
