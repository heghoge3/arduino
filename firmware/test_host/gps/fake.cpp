// Exercise the real simulated UART feed, including both GGA and RMC.
#include <Arduino.h>
#include "gps.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>

static uint32_t elapsed;
uint32_t millis() { return elapsed; }
namespace clockx { uint32_t now() { return 1798761600U + elapsed / 1000; } }
void pinMode(int, int) {}
void digitalWrite(int, int) {}
long random(long, long) { return elapsed <= 4000 ? 0 : -100; }

static double distance(double lat, double lon, double toLat, double toLon) {
  constexpr double rad = M_PI / 180;
  const double a = sin((toLat - lat) * rad / 2);
  const double b = sin((toLon - lon) * rad / 2);
  const double h = a*a + cos(lat*rad) * cos(toLat*rad) * b*b;
  return 12742000 * asin(sqrt(h));
}

int main(int argc, char **argv) {
  assert(argc == 3);
  double lat = atof(argv[1]), lon = atof(argv[2]);
  gps::begin();
  assert(!gps::fakeAnchor(NAN, 1));
  assert(!gps::fakeAnchor(90.001, 1));
  assert(!gps::fakeAnchor(1, -180.001));
  assert(gps::fakeAnchor(lat, lon));
  assert(!gps::fakeAnchor(30, 30));
  gps::power(true);
  unsigned bad = 0, courses = 0;
  bool prevWalk = true;
  const bool nearEquator = fabs(lat) < 10;
  for (unsigned i = 1; i <= 1200; ++i) {
    elapsed = i * 1000;
    gps::poll();
    if (i < 4) {
      assert(!gps::takeNewFix());
      continue;
    }
    const auto &p = gps::parser().fix();
    const bool walk = (i % 600) < 480;
    const bool fresh = gps::takeNewFix();
    if (!fresh || !p.valid || !p.timeValid || p.utc != clockx::now() ||
        !gps::parser().qualityFresh(elapsed) || p.satsUsed != 6 ||
        !(fabs(p.lat) <= 90 && fabs(p.lon) <= 180)) ++bad;
    if (walk && prevWalk) {
      const auto step = distance(lat, lon, p.lat, p.lon);
      if (!(step > 0.91 && step < 1.49)) ++bad; // NMEA coordinate rounding at both ends.
    }
    if (!walk && !(distance(p.lat, p.lon, 60.0346, 30.5693) < 0.15)) ++bad;
    // At low latitudes the known deterministic turn is 8 degrees left each tick.
    if (nearEquator && i <= 100) {
      double expected = fmod(40 - 8.0*(i-4) + 1080, 360);
      if (fabs(remainder(p.courseDeg - expected, 360)) > 0.11) ++courses;
    }
    lat = p.lat;
    lon = p.lon;
    prevWalk = walk;
  }
  gps::power(false);
  printf("anchor=%s,%s fixes=1197 position_errors=%u course_errors=%u\n", argv[1], argv[2], bad, courses);
  return bad || courses;
}
