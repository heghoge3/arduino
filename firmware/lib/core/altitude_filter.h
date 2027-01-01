#pragma once

#include <cmath>
#include <cstdint>

namespace altitude {

// Keep the signed whole-metre extent of the raw POINT altitude field.
// A malformed but finite GGA must not establish a permanent GPS datum.
inline bool representableGpsHeight(double metres) {
  return metres >= -32767.0 && metres <= 32767.0;
}

struct Config {
  uint32_t maxGapS = 120;
  uint32_t stillForS = 60;
  uint32_t gpsStableForS = 20;
  double maxStillVerticalMps = 0.15;
  double maxGpsResidualSpreadM = 12.0;
  double correctionTimeS = 120.0;
  double maxGpsCorrectionMps = 0.2;
};

struct Sample {
  uint32_t timeS = 0;
  double pressureHpa = NAN;
  double trustedGpsMslM = NAN;
  bool mpuQuiet = false;
  bool moving = false;
  bool quietCamp = false;
};

struct Estimate {
  double barometricM = NAN;
  double relativeM = NAN;
  double correctionM = NAN;
  bool stationary = false;
  bool gpsCorrection = false;
  bool observed = false;
};

struct Checkpoint {
  float startPressureHpa = NAN;
  float correctionM = 0;
  float gpsDatumM = NAN;
};

class Filter {
 public:
  explicit Filter(const Config& config = Config()) : config_(config) {}
  Estimate update(const Sample& sample);
  Checkpoint checkpoint() const;
  bool restore(const Checkpoint& checkpoint);
  void resetTiming();
  bool needsPressureCheck() const { return pendingS_ != 0; }

 private:
  bool updateStationary(const Sample& sample, double barometricM, uint32_t elapsedS, bool continuous);
  bool correctWithGps(double gpsMslM, double barometricM, uint32_t elapsedS, bool movingOrUnconfirmed);

  Config config_;
  bool haveTime_ = false;
  uint8_t pendingS_ = 0;
  uint32_t lastTimeS_ = 0;
  double startPressureHpa_ = NAN;
  double lastBarometricM_ = NAN;
  double lastRelativeM_ = NAN;
  double correctionM_ = 0.0;
  bool quietCandidate_ = false;
  uint32_t quietSinceS_ = 0;
  double gpsDatumM_ = NAN;
  double gpsResiduals_[3] = {};
  unsigned gpsCount_ = 0;
  uint32_t gpsStableSinceS_ = 0;
};

}  // namespace altitude
