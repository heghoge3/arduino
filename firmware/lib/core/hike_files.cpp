#include "hike_files.h"
#include <string.h>

namespace hikefiles {
namespace {
void twoDigits(char* out, unsigned n) {
  out[0] = char('0' + n / 10);
  out[1] = char('0' + n % 10);
}

// UTC from a uint32_t timestamp is always in the range 1970–2106.
// The caller appends the extension (including its NUL) after the 15 bytes.
using Timestamp = char[15];
void timestamp(uint32_t t, Timestamp& out) {
  // Unix → YYYYMMDD_HHMMSS
  long z = t / 86400 + 719468, era = z / 146097;
  unsigned doe = z - era * 146097, yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
  unsigned doy = doe - (365 * yoe + yoe / 4 - yoe / 100), mp = (5 * doy + 2) / 153;
  unsigned d = doy - (153 * mp + 2) / 5 + 1, m = mp < 10 ? mp + 3 : mp - 9;
  unsigned y = yoe + era * 400 + (m <= 2);
  uint32_t s = t % 86400;
  twoDigits(out, y / 100);
  twoDigits(out + 2, y % 100);
  twoDigits(out + 4, m);
  twoDigits(out + 6, d);
  out[8] = '_';
  twoDigits(out + 9, s / 3600);
  twoDigits(out + 11, (s / 60) % 60);
  twoDigits(out + 13, s % 60);
}

template<size_t P, size_t S>
void makePath(char* path, const char (&prefix)[P], const Timestamp& stamp, const char (&suffix)[S]) {
  static_assert(P - 1 + sizeof(stamp) + S <= 40, "hike path too long");
  memcpy(path, prefix, P - 1);
  memcpy(path + P - 1, stamp, sizeof(stamp));
  memcpy(path + P - 1 + sizeof(stamp), suffix, S);
}
}

void pathsForHike(uint32_t t, char* trackCsv, char* trackBin, char* markCsv, char* markBin) {
  Timestamp stamp;
  timestamp(t, stamp);
  makePath(trackCsv, "/tracks/", stamp, ".csv");
  makePath(trackBin, "/tracks/", stamp, ".bin");
  makePath(markCsv, "/marks/", stamp, ".csv");
  makePath(markBin, "/marks/", stamp, ".bin");
}

void altitudeTrackPath(uint32_t t, char* path) {
  Timestamp stamp;
  timestamp(t, stamp);
  makePath(path, "/tracks/", stamp, ".elev");
}

bool removeArchived(uint32_t target, uint32_t current, bool sdReady,
                    bool (*exists)(const char*), bool (*remove)(const char*)) {
  if (!sdReady || !target || target == current) return false;
  char paths[4][40];
  pathsForHike(target, paths[0], paths[1], paths[2], paths[3]);
  bool ok = true;
  for (auto& path : paths) if (exists(path) && !remove(path)) ok = false;
  char altitude[40];
  altitudeTrackPath(target, altitude);
  if (exists(altitude) && !remove(altitude)) ok = false;
  return ok;
}
}
