#pragma once
#include <stdint.h>

namespace geomagnetic {

constexpr uint32_t firstUtc=1735689600u; // 2025-01-01, inclusive
constexpr uint32_t endUtc=1893456000u;   // 2030-01-01, exclusive

// WMM2025. Geodetic WGS84 coordinates, height above the ellipsoid in km.
// Horizontal components (nT) in the local true-north frame.
struct Field { double north, east; };
Field evaluate(double year, double lat, double lon, double heightKm);

// East positive. No directional guidance outside the model or in a weak
// horizontal field. Sea-level approximation for a walking navigator.
float declination(uint32_t utc, double lat, double lon);

} // namespace geomagnetic
