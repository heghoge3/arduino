#pragma once
#include <stdint.h>
namespace proto { struct Point; }
namespace walking {
// Steps since the last confirmed GPS span. Keep outside Distance:
// the latter is persisted in RTC and shared with previous versions.
struct GpsTail {
  void hold(uint32_t elapsed, uint32_t count, float stride, float threshold);
  double onLoss(uint32_t elapsed, uint32_t count) const;
 private:
  double meters_=0;
  uint32_t seconds_=0, steps_=0;
  float limit_=0;
};

// GPS — геометрия; между принятыми позициями — шаги, без повторного прибавления хорды.
class Distance {
 public:
  void reset(uint32_t steps=0, double meters=0);
  void update(uint32_t now, uint32_t steps, bool recording, bool gps, double lat, double lon, float hdop, float stride,
              GpsTail* tail=nullptr);
  // Replay one SD sample. Return whether it carries a usable GPS coordinate.
  bool restorePoint(const proto::Point& p, float stride, GpsTail* tail=nullptr);
  // Start a new GPS segment without losing uncounted steps.
  void breakGeometry() { haveGps_=false; gap_=true; }
  // Keep interval checks independent of a UTC correction during recording.
  void shiftTime(int32_t delta) { if (haveGps_) time_ += uint32_t(delta); }
  double meters() const { return meters_; }
  uint32_t steps() const { return steps_; }
 private:
  double meters_=0, lat_=0, lon_=0;
  uint32_t steps_=0, time_=0;
  bool haveGps_=false, gap_=true, previousRecorded_=false;
};
}
