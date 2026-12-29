#include "fixture.h"
#include "body_navigation.h"
#include "geomagnetic.h"
namespace clockx {
bool valid=true;
bool trusted() { return valid; }
}
struct {
  uint32_t now=1782864000u;
  double lat=60,lon=30;
} N;
bool measurementsPaused() { return false; }
namespace navlcd {
using namespace navigation;
#include "body.inc"
}
float trueCourse() {
  const char* reason=nullptr;
  return navlcd::bodyHeading(reason);
}
int main() {
  loadExample();
  boot();
  compassusb::openPage(false);
  Wire.field(0,3000,6000);
  sample();
  assert(fabsf(trueCourse()-102.1f)<.01f);
  sample(1,0,true);
  assert(!isfinite(compassusb::heading()) && !isfinite(trueCourse()));
  sample(39,0,true);
  assert(fabsf(compassusb::heading()-270)<.01f);
  assert(fabsf(trueCourse()-282.1f)<.01f);
  const auto cue=navigation::guidance({800,160},trueCourse());
  assert(cue.turn==navigation::Turn::Left && cue.degrees==-122);
  sample(40,-90,true);
  assert(fabsf(trueCourse()-192.1f)<.01f);
  sample(1,-90,true);
  assert(isfinite(trueCourse()));
  // Unchanged settings still smooth physical turns over the north seam.
  Wire.field(-3000,0,6000);
  sample(39,-180,false);
  assert(fabsf(compassusb::navigationHeading())<.01f);
  Wire.field(-3000,532,6000);
  sample(40,-180,false);
  assert(fabsf(compassusb::navigationHeading()-357.49f)<.02f);
  // No guidance without valid date, local field and fresh level sample.
  clockx::valid=false;
  assert(!isfinite(trueCourse()));
  clockx::valid=true;
  N.now=geomagnetic::endUtc;
  assert(!isfinite(trueCourse()));
  N.now=geomagnetic::firstUtc; N.lat=89; N.lon=-121;
  assert(!isfinite(trueCourse()));
  N.lat=60; N.lon=30;
  assert(isfinite(trueCourse()));
  sensors::g[0]=0.2f;
  sample(40,-180,false);
  assert(!isfinite(trueCourse()));
  sensors::g[0]=0;
  sample();
  assert(isfinite(trueCourse()));
  nowMs+=300;
  assert(!isfinite(trueCourse()));
  compassusb::closePage();
  calibrate(123);
  sample(1,60,true);
  assert(saveCalibration());
  puts("PASS compass frame: no stale turn after inversion/offset, seam, time, field, tilt, calibration");
}
