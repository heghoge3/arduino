#include "geomagnetic.h"
#include <math.h>

namespace geomagnetic {
namespace {
constexpr double rad = M_PI/180;
constexpr int order = 12;
// NOAA/NCEI and BGS, WMM-2025 (2024-11-13), public model coefficients.
// https://www.ncei.noaa.gov/sites/default/files/2024-12/WMM2025COF.zip
// WMM.COF, g/h in nT and secular variation in nT/year. Row n begins
// at index n*(n+1)/2, with m increasing from zero to n.
struct Term { float g, h, dg, dh; };
constexpr Term terms[] = {
  {0, 0, 0, 0},
  // n = 1
  {-29351.8f, 0.0f, 12.0f, 0.0f},
  {-1410.8f, 4545.4f, 9.7f, -21.5f},
  // n = 2
  {-2556.6f, 0.0f, -11.6f, 0.0f},
  {2951.1f, -3133.6f, -5.2f, -27.7f},
  {1649.3f, -815.1f, -8.0f, -12.1f},
  // n = 3
  {1361.0f, 0.0f, -1.3f, 0.0f},
  {-2404.1f, -56.6f, -4.2f, 4.0f},
  {1243.8f, 237.5f, 0.4f, -0.3f},
  {453.6f, -549.5f, -15.6f, -4.1f},
  // n = 4
  {895.0f, 0.0f, -1.6f, 0.0f},
  {799.5f, 278.6f, -2.4f, -1.1f},
  {55.7f, -133.9f, -6.0f, 4.1f},
  {-281.1f, 212.0f, 5.6f, 1.6f},
  {12.1f, -375.6f, -7.0f, -4.4f},
  // n = 5
  {-233.2f, 0.0f, 0.6f, 0.0f},
  {368.9f, 45.4f, 1.4f, -0.5f},
  {187.2f, 220.2f, 0.0f, 2.2f},
  {-138.7f, -122.9f, 0.6f, 0.4f},
  {-142.0f, 43.0f, 2.2f, 1.7f},
  {20.9f, 106.1f, 0.9f, 1.9f},
  // n = 6
  {64.4f, 0.0f, -0.2f, 0.0f},
  {63.8f, -18.4f, -0.4f, 0.3f},
  {76.9f, 16.8f, 0.9f, -1.6f},
  {-115.7f, 48.8f, 1.2f, -0.4f},
  {-40.9f, -59.8f, -0.9f, 0.9f},
  {14.9f, 10.9f, 0.3f, 0.7f},
  {-60.7f, 72.7f, 0.9f, 0.9f},
  // n = 7
  {79.5f, 0.0f, -0.0f, 0.0f},
  {-77.0f, -48.9f, -0.1f, 0.6f},
  {-8.8f, -14.4f, -0.1f, 0.5f},
  {59.3f, -1.0f, 0.5f, -0.8f},
  {15.8f, 23.4f, -0.1f, 0.0f},
  {2.5f, -7.4f, -0.8f, -1.0f},
  {-11.1f, -25.1f, -0.8f, 0.6f},
  {14.2f, -2.3f, 0.8f, -0.2f},
  // n = 8
  {23.2f, 0.0f, -0.1f, 0.0f},
  {10.8f, 7.1f, 0.2f, -0.2f},
  {-17.5f, -12.6f, 0.0f, 0.5f},
  {2.0f, 11.4f, 0.5f, -0.4f},
  {-21.7f, -9.7f, -0.1f, 0.4f},
  {16.9f, 12.7f, 0.3f, -0.5f},
  {15.0f, 0.7f, 0.2f, -0.6f},
  {-16.8f, -5.2f, -0.0f, 0.3f},
  {0.9f, 3.9f, 0.2f, 0.2f},
  // n = 9
  {4.6f, 0.0f, -0.0f, 0.0f},
  {7.8f, -24.8f, -0.1f, -0.3f},
  {3.0f, 12.2f, 0.1f, 0.3f},
  {-0.2f, 8.3f, 0.3f, -0.3f},
  {-2.5f, -3.3f, -0.3f, 0.3f},
  {-13.1f, -5.2f, 0.0f, 0.2f},
  {2.4f, 7.2f, 0.3f, -0.1f},
  {8.6f, -0.6f, -0.1f, -0.2f},
  {-8.7f, 0.8f, 0.1f, 0.4f},
  {-12.9f, 10.0f, -0.1f, 0.1f},
  // n = 10
  {-1.3f, 0.0f, 0.1f, 0.0f},
  {-6.4f, 3.3f, 0.0f, 0.0f},
  {0.2f, 0.0f, 0.1f, -0.0f},
  {2.0f, 2.4f, 0.1f, -0.2f},
  {-1.0f, 5.3f, -0.0f, 0.1f},
  {-0.6f, -9.1f, -0.3f, -0.1f},
  {-0.9f, 0.4f, 0.0f, 0.1f},
  {1.5f, -4.2f, -0.1f, 0.0f},
  {0.9f, -3.8f, -0.1f, -0.1f},
  {-2.7f, 0.9f, -0.0f, 0.2f},
  {-3.9f, -9.1f, -0.0f, -0.0f},
  // n = 11
  {2.9f, 0.0f, 0.0f, 0.0f},
  {-1.5f, 0.0f, -0.0f, -0.0f},
  {-2.5f, 2.9f, 0.0f, 0.1f},
  {2.4f, -0.6f, 0.0f, -0.0f},
  {-0.6f, 0.2f, 0.0f, 0.1f},
  {-0.1f, 0.5f, -0.1f, -0.0f},
  {-0.6f, -0.3f, 0.0f, -0.0f},
  {-0.1f, -1.2f, -0.0f, 0.1f},
  {1.1f, -1.7f, -0.1f, -0.0f},
  {-1.0f, -2.9f, -0.1f, 0.0f},
  {-0.2f, -1.8f, -0.1f, 0.0f},
  {2.6f, -2.3f, -0.1f, 0.0f},
  // n = 12
  {-2.0f, 0.0f, 0.0f, 0.0f},
  {-0.2f, -1.3f, 0.0f, -0.0f},
  {0.3f, 0.7f, -0.0f, 0.0f},
  {1.2f, 1.0f, -0.0f, -0.1f},
  {-1.3f, -1.4f, -0.0f, 0.1f},
  {0.6f, -0.0f, -0.0f, -0.0f},
  {0.6f, 0.6f, 0.1f, -0.0f},
  {0.5f, -0.1f, -0.0f, -0.0f},
  {-0.1f, 0.8f, 0.0f, 0.0f},
  {-0.4f, 0.1f, 0.0f, -0.0f},
  {-0.2f, -1.0f, -0.1f, -0.0f},
  {-1.3f, 0.1f, -0.0f, 0.0f},
  {-0.7f, 0.2f, -0.1f, -0.1f},
};
static_assert(sizeof(terms)/sizeof(Term)==(order+1)*(order+2)/2,"Incomplete WMM table");
} // namespace

Field evaluate(double year, double lat, double lon, double heightKm) {
  if (!(year>=2025 && year<2030 && fabs(lat)<90 && fabs(lon)<=180 &&
        heightKm>=-1 && heightKm<=850)) return {NAN,NAN};

  // Convert geodetic latitude to geocentric latitude and radius (km).
  constexpr double a=6378.137, e2=0.0066943799901413165;
  const double phi=lat*rad, longitude=lon*rad;
  const double normal=a/sqrt(1-e2*sin(phi)*sin(phi));
  const double x=(normal+heightKm)*cos(phi), z=(normal*(1-e2)+heightKm)*sin(phi);
  const double r=hypot(x,z), s=z/r, c=x/r, delta=phi-atan2(z,x);
  const double q=6371.2/r, dt=year-2025;
  double north=0, east=0, radial=0;

  // Accumulate the gradient of the spherical harmonic potential. Sweep
  // degrees at constant m to keep only two Legendre terms and their latitude
  // derivatives on the ESP32 stack. No Condon-Shortley phase.
  double diagonal=1, derivative=0, factorial=1, base=q*q;
  for (int m=0; m<=order; ++m) {
    if (m) {
      derivative=(2*m-1)*(c*derivative-s*diagonal);
      diagonal*=(2*m-1)*c;
      factorial*=(2*m)*(2*m-1);
      base*=q;
    }
    const double co=cos(m*longitude), si=sin(m*longitude);
    double factorSq=(m==0 ? 1.0 : 2.0)/factorial, ratio=base;
    double p=diagonal, dp=derivative, prev=0, dprev=0;
    for (int n=m; n<=order; ++n) {
      if (n>m) {
        const double next=((2*n-1)*s*p-(n+m-1)*prev)/(n-m);
        const double dnext=((2*n-1)*(c*p+s*dp)-(n+m-1)*dprev)/(n-m);
        prev=p; dprev=dp; p=next; dp=dnext;
        factorSq*=double(n-m)/(n+m);
        ratio*=q;
      }
      const Term& k=terms[n*(n+1)/2+m];
      const double g=k.g+dt*k.dg, h=k.h+dt*k.dh;
      const double weight=ratio*sqrt(factorSq); // Schmidt semi-normalization
      const double harmonic=weight*(g*co+h*si);
      north-=harmonic*dp;
      east+=weight*m*(g*si-h*co)*p/c;
      radial+=(n+1)*harmonic*p;
    }
  }
  return {north*cos(delta)-radial*sin(delta),east};
}

float declination(uint32_t utc, double lat, double lon) {
  if (utc<firstUtc || utc>=endUtc) return NAN;
  uint32_t elapsed=utc-firstUtc;
  int year=2025;
  while (true) {
    const uint32_t span=(year==2028 ? 366u : 365u)*86400u;
    if (elapsed<span) {
      const Field field=evaluate(year+double(elapsed)/span,lat,lon,0);
      // Exclude WMM blackout and caution zones for this handheld compass.
      if (!(hypot(field.north,field.east)>=6000)) return NAN;
      return float(atan2(field.east,field.north)/rad);
    }
    elapsed-=span;
    ++year;
  }
}
} // namespace geomagnetic
