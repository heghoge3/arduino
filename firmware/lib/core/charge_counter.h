#pragma once
#include <cfloat>
#include <cmath>

namespace battery {

// Keep only the sub-ULP rounding error in RTC. The public total and its
// on-flash checkpoint stay in mAh with their original float representation.
struct ChargeCounter {
  float carry;

  void add(float& total, float delta) {
    if (!(delta>0) || !std::isfinite(delta)) return;
    if (!std::isfinite(carry) || std::fabs(carry)>total*FLT_EPSILON) carry=0;
    const float corrected=delta+carry;
    // A previous addition may have rounded upwards. Never lower the
    // displayed total just because the next short interval was tiny.
    if (corrected<=0) { carry=corrected; return; }
    const float next=total+corrected;
    carry=corrected-(next-total);
    total=next;
  }
};

}  // namespace battery
