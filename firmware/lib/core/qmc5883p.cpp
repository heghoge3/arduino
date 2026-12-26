#include "qmc5883p.h"

namespace qmc {
void Session::begin(Mode mode, uint32_t now) {
  mode_ = mode;
  started_ = last_ = now;
  recorder_.reset();
  axes_ = 0;
  invalidate();
}

void Session::invalidate() {
  angle_ = NAN;
  flatCount_ = 0;
}

void Session::add(uint32_t now, const float m[3], const float* g,
                  const compass::Calibration& cal, float offset, bool inverted) {
  if (!active() || expired(now)) return;
  if (now - last_ >= 300) invalidate();
  last_ = now;
  angle_ = NAN;
  if (calibrating()) recorder_.add(m);
  if (!g) { invalidate(); return; }
  const float g2 = g[0]*g[0] + g[1]*g[1] + g[2]*g[2];
  if (!isfinite(g2) || g2 < 0.81f || g2 > 1.21f) { invalidate(); return; }
  // Require an actual turn onto each axis, not just a flat circle near metal.
  for (int i=0; i<3; ++i)
    if (g[i]*g[i] >= 0.64f*g2) axes_ |= 1u << i;
  if (g[2]*g[2] < 0.97f*g2) { invalidate(); return; }
  for (int i=0; i<3; ++i) {
    if (fabsf(gravity_[i] - g[i]) > 0.05f) flatCount_ = 0;
    gravity_[i] = g[i];
    mag_[i] = m[i];
  }
  if (flatCount_ < 10) ++flatCount_;
  if (!calibrating()) angle_ = compass::heading(cal, m, g, offset, inverted);
}

Check Session::candidate(uint32_t now, compass::Calibration& output) const {
  if (!calibrating()) return Check::NotActive;
  if (expired(now)) return Check::Timeout;
  if (elapsed(now) < 20000 || samples() < 100) return Check::More;
  if (now - last_ >= 300) return Check::Stale;
  if (axes_ != 7) return Check::Rotate;
  if (!level()) return Check::Level;
  compass::Calibration tmp{};
  if (!recorder_.finish(gravity_, tmp)) return Check::Rotate;
  // Broad plausibility bounds at 15000 counts/G. Reject severe local fields
  // and near-zero swings before replacing a working calibration.
  if (tmp.field < 2250 || tmp.field > 13500 ||
      !isfinite(compass::heading(tmp, mag_, gravity_, 0))) return Check::Field;
  output = tmp;
  return Check::Ready;
}
}
