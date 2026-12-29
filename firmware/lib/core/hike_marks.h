#pragma once

#include <math.h>
#include <stdio.h>
#include <string.h>

#include "proto.h"

namespace marks {

constexpr size_t RECORD = 80;
constexpr size_t CSV_CAP = 2 * proto::MAX_TEXT + 80;
static_assert(1 + 18 + proto::MAX_TEXT <= RECORD, "MARK must fit its SD record");

enum class Status : uint8_t { Refused, Failed, Volatile, Limit, Stored, CsvWarning };

struct Result {
  Status status;
  uint16_t id;
  bool located;
  bool stored() const { return status == Status::Stored || status == Status::CsvWarning; }
};

template<class Snapshot>
bool setPosition(proto::Mark& mark, const Snapshot& now, bool fresh) {
  mark.lat7 = mark.lon7 = 0;
  if (!fresh || !now.gpsOn || !now.fix || !now.haveLat || now.src != 1 ||
      now.spoof || now.recovering || !isfinite(now.lat) || !isfinite(now.lon) ||
      fabs(now.lat) > 90 || fabs(now.lon) > 180) return false;
  mark.lat7 = int32_t(llround(now.lat * 1e7));
  mark.lon7 = int32_t(llround(now.lon * 1e7));
  return mark.lat7 || mark.lon7;  // v2 uses (0,0) for a mark with no coordinates.
}

// The RAM ring starts empty on each boot. Its indices still follow the complete
// prefix on SD so a fallback cannot silently replace old records with new ones.
struct Journal {
  uint32_t disk = 0;
  uint32_t total = 0;
  uint32_t cached = 0;
  uint16_t lastId = 0;
  bool ready = false;
  bool fault = false;

  void open(uint32_t count, uint16_t last, bool readable) {
    disk = total = count;
    cached = 0;
    lastId = last;
    ready = readable && (count ? last >= count : last == 0);
    fault = !ready;
  }

  uint16_t next() const { return ready && lastId < UINT16_MAX ? lastId + 1 : 0; }

  Status commit(bool verified, bool hasRam) {
    if (!ready) return Status::Failed;
    if (!next()) return Status::Limit;
    if (!verified) fault = true;
    if (fault && !hasRam) return Status::Failed;
    if (hasRam) ++cached;
    ++total;
    ++lastId;
    if (fault) return Status::Volatile;
    ++disk;
    return Status::Stored;
  }

  uint32_t firstInRam(uint32_t capacity) const {
    return total - (cached > capacity ? capacity : cached);
  }
};

// FILE_APPEND can also create a missing file. Never start a new history at an
// unexpected offset or append past an incomplete record. Read back after close.
template<class Open>
bool appendRecord(Open open, uint32_t count, const uint8_t (&record)[RECORD]) {
  if (count >= UINT16_MAX) return false;
  const uint32_t offset = count * RECORD;
  auto writer = open(true);
  if (!writer) return false;
  if (writer.size() != offset) {
    writer.close();
    return false;
  }
  writer.write(record, RECORD);
  writer.flush();
  writer.close();

  // A return length alone cannot confirm a buffered write. Inspect the
  // closed file, allowing only one retry and only for this exact append.
  for (unsigned pass = 0; pass < 2; ++pass) {
    auto reader = open(false);
    if (!reader) continue;
    const size_t end = reader.size();
    if (end < offset || end > offset + RECORD) {
      reader.close();
      return false;
    }
    const size_t have = end - offset;
    uint8_t check[RECORD];
    const bool read = !have || (reader.seek(offset) && reader.read(check, have) == have);
    reader.close();
    if (!read) continue;
    if (have && memcmp(record, check, have)) return false;
    if (have == RECORD) return true;
    if (pass) break;

    // Pre-existing tails were rejected before the first write. Resume
    // only the missing suffix and check the whole row on the next pass.
    auto tail = open(true);
    if (!tail) return false;
    if (tail.size() != end) {
      tail.close();
      return false;
    }
    tail.write(record + have, RECORD - have);
    tail.flush();
    tail.close();
  }
  return false;
}

inline size_t csvLine(const proto::Mark& m, const char* utc, char* out, size_t cap) {
  if (m.textLen > proto::MAX_TEXT) return 0;
  char text[2 * proto::MAX_TEXT + 1];
  size_t j = 0;
  for (size_t i = 0; i < m.textLen; ++i) {
    char ch = m.text[i];
    if (ch == '"') text[j++] = '"';
    text[j++] = !ch || ch == '\r' || ch == '\n' ? ' ' : ch;
  }
  text[j] = 0;
  char coords[32] = ",";
  if (m.lat7 || m.lon7)
    snprintf(coords, sizeof(coords), "%.7f,%.7f", m.lat7 / 1e7, m.lon7 / 1e7);
  const int n = snprintf(out, cap, "%s,%u,%u,\"%s\",%s\r\n",
                         utc, unsigned(m.id), unsigned(m.type), text, coords);
  return n > 0 && size_t(n) < cap ? size_t(n) : 0;
}

}  // namespace marks
