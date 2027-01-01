#include "altitude_filter.h"

#include <algorithm>

namespace altitude {

Checkpoint Filter::checkpoint() const {
  Checkpoint state;
  state.startPressureHpa = startPressureHpa_;
  state.correctionM = correctionM_;
  state.gpsDatumM = gpsDatumM_;
  return state;
}

bool Filter::restore(const Checkpoint& state) {
  if (!(state.startPressureHpa >= 300.0f && state.startPressureHpa <= 1100.0f) ||
      !std::isfinite(state.correctionM) || std::isinf(state.gpsDatumM)) return false;
  startPressureHpa_ = state.startPressureHpa;
  correctionM_ = state.correctionM;
  gpsDatumM_ = state.gpsDatumM;
  resetTiming();
  return true;
}

void Filter::resetTiming() {
  haveTime_ = false;
  pendingS_ = 0;
  lastBarometricM_ = NAN;
  quietCandidate_ = false;
  gpsCount_ = 0;
}

Estimate Filter::update(const Sample& sample) {
  Estimate estimate;
  if (haveTime_ && sample.timeS <= lastTimeS_) return estimate;
  const uint32_t elapsedS = haveTime_ ? sample.timeS - lastTimeS_ : 0;
  const uint32_t pending = pendingS_;
  pendingS_ = 0;
  const bool continuous = elapsedS > 0 && elapsedS <= config_.maxGapS &&
      pending <= config_.maxGapS - elapsedS && std::isfinite(lastBarometricM_);
  estimate.observed = true;
  haveTime_ = true;
  lastTimeS_ = sample.timeS;

  if (!(sample.pressureHpa >= 300.0 && sample.pressureHpa <= 1100.0)) {
    lastBarometricM_ = NAN;
    quietCandidate_ = false;
    gpsCount_ = 0;
    return estimate;
  }

  if (!std::isfinite(startPressureHpa_)) startPressureHpa_ = sample.pressureHpa;
  estimate.barometricM = 44330.0 * (1.0 - std::pow(sample.pressureHpa / startPressureHpa_, 1.0 / 5.255));
  // A brief pressure spike could look slow over a five-second gap and
  // fast on the one-second return. Never commit just one side of it to
  // the weather correction. Keep reporting the actual pressure and height,
  // then compare the next fresh reading to the last confirmed reference.
  if (sample.quietCamp && sample.mpuQuiet && !sample.moving && continuous && !pending &&
      elapsedS <= 5 && !std::isfinite(sample.trustedGpsMslM) && quietCandidate_ &&
      sample.timeS - elapsedS - quietSinceS_ >= config_.stillForS &&
      std::abs(estimate.barometricM - lastBarometricM_) > config_.maxStillVerticalMps) {
    pendingS_ = uint8_t(elapsedS);
    gpsCount_ = 0;
    estimate.correctionM = correctionM_;
    estimate.relativeM = estimate.barometricM + correctionM_;
    return estimate;
  }
  estimate.stationary = updateStationary(sample, estimate.barometricM,
                                         continuous ? elapsedS + pending : elapsedS, continuous);
  if (estimate.stationary) correctionM_ = lastRelativeM_ - estimate.barometricM;

  if (!continuous) gpsCount_ = 0;
  estimate.gpsCorrection =
      correctWithGps(sample.trustedGpsMslM, estimate.barometricM, elapsedS, !estimate.stationary);
  estimate.correctionM = correctionM_;
  estimate.relativeM = estimate.barometricM + correctionM_;
  if (estimate.stationary) estimate.relativeM = lastRelativeM_;
  lastRelativeM_ = estimate.relativeM;
  lastBarometricM_ = estimate.barometricM;
  return estimate;
}

bool Filter::updateStationary(const Sample& sample, double barometricM, uint32_t elapsedS, bool continuous) {
  const bool fastHeightChange =
      continuous && std::abs(barometricM - lastBarometricM_) > config_.maxStillVerticalMps * elapsedS;
  if (!sample.mpuQuiet || sample.moving || fastHeightChange) {
    quietCandidate_ = false;
    return false;
  }
  if (!continuous || !quietCandidate_) {
    quietCandidate_ = true;
    quietSinceS_ = sample.timeS;
    return false;
  }
  return sample.timeS - quietSinceS_ >= config_.stillForS;
}

bool Filter::correctWithGps(double gpsMslM, double barometricM, uint32_t elapsedS, bool movingOrUnconfirmed) {
  if (!representableGpsHeight(gpsMslM)) {
    gpsCount_ = 0;
    return false;
  }

  const double residual = gpsMslM - barometricM;
  for (unsigned i = 0; i < gpsCount_; ++i) {
    if (std::abs(residual - gpsResiduals_[i]) > config_.maxGpsResidualSpreadM) {
      gpsCount_ = 0;
      break;
    }
  }
  if (gpsCount_ == 0) gpsStableSinceS_ = lastTimeS_;
  if (gpsCount_ < 3) {
    gpsResiduals_[gpsCount_++] = residual;
  } else {
    gpsResiduals_[0] = gpsResiduals_[1];
    gpsResiduals_[1] = gpsResiduals_[2];
    gpsResiduals_[2] = residual;
  }
  if (gpsCount_ < 3 || lastTimeS_ - gpsStableSinceS_ < config_.gpsStableForS) return false;

  double sorted[] = {gpsResiduals_[0], gpsResiduals_[1], gpsResiduals_[2]};
  std::sort(sorted, sorted + 3);
  if (!std::isfinite(gpsDatumM_)) {
    gpsDatumM_ = sorted[1] - correctionM_;
    return false;
  }
  if (!movingOrUnconfirmed) return false;
  const double fraction = -std::expm1(-static_cast<double>(elapsedS) / config_.correctionTimeS);
  const double limit = config_.maxGpsCorrectionMps * elapsedS;
  const double error = sorted[1] - gpsDatumM_ - correctionM_;
  const double correction = std::max(-limit, std::min(limit, error * fraction));
  correctionM_ += correction;
  return correction != 0.0;
}

}  // namespace altitude
