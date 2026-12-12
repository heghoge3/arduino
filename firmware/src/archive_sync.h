#pragma once
#include "storage.h"

// One request at a time. No SD handles are retained between loop iterations.
// A retry replaces the old token, so the phone can discard late notifications.
namespace archivesync {
enum Op : uint8_t { LIST = 1, PAGE = 2, DONE = 3, VERIFIED = 4, DELETE_HIKE = 5 };
constexpr uint8_t PAGE_SIZE = 32;
constexpr size_t PREFIX = 15;  // 11-byte reply header + index

inline uint32_t get32(const uint8_t* p) {
  return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}

inline void put32(uint8_t* p, uint32_t value) {
  for (int i = 0; i < 4; ++i) p[i] = value >> (8 * i);
}

inline uint32_t crc32(uint32_t crc, const uint8_t* p, size_t length) {
  while (length--) {
    crc ^= *p++;
    for (int bit = 0; bit < 8; ++bit) crc = (crc >> 1) ^ ((crc & 1) ? 0xEDB88320u : 0u);
  }
  return crc;
}

class Job {
 public:
  bool active() const { return op != 0; }
  void cancel() { op = 0; }
  bool belongsTo(uint32_t client) const { return epoch == client; }
  bool accept(const uint8_t* p, size_t n, uint32_t client) {
    if (n != 15 || p[0] != proto::VERSION || p[1] != proto::CMD_ARCHIVE) return false;
    const uint32_t token = get32(p + 3);
    const uint32_t hikeId = get32(p + 7);
    const uint32_t arg = get32(p + 11);
    if (!token || (p[2] != LIST && !hikeId)) return false;
    switch (p[2]) {
      case LIST: if (arg) return false; break;
      case PAGE: break;
      case VERIFIED:
      case DELETE_HIKE: if (!arg) return false; break;
      default: return false;
    }
    *this = Job{};
    epoch = client;
    op = p[2];
    id = hikeId;
    argument = arg;
    packet[0] = proto::VERSION;
    packet[1] = proto::MSG_ARCHIVE;
    packet[2] = op;
    put32(packet + 3, token);
    put32(packet + 7, id);
    return true;
  }

  // At most one notification per pass. Retry the exact bytes on BLE backpressure,
  // never rerun a mutation or advance the checksum for a rejected notification.
  template<class Send>
  void pump(const hike::State& current, Send send) {
    if (!active()) return;
    if (!length) prepare(current);
    if (!send(packet, length)) return;
    if (packet[2] != PAGE) {
      cancel();
      return;
    }
    crc = crc32(crc, packet + PREFIX, length - PREFIX);
    ++sent;
    length = 0;
  }

 private:
  uint32_t epoch = 0, id = 0, argument = 0, crc = UINT32_MAX;
  uint8_t op = 0, sent = 0, count = 0;
  uint8_t packet[PREFIX + 80]{};
  size_t length = 0;
  storage::ArchiveEntry entry{};

  void prepare(const hike::State& current) {
    const bool ready = hike::valid(current) && storage::sdOk();
    if (op == LIST) {
      if (ready) entry = storage::nextArchive(id, current);
      else entry.state = 4;
      put32(packet + 7, entry.id);
      packet[11] = entry.state;
      put32(packet + 12, entry.endedAt);
      put32(packet + 16, entry.revision);
      put32(packet + 20, entry.pointCount);
      put32(packet + 24, entry.markCount);
      packet[28] = entry.lowSpace;
      length = 29;
      return;
    }
    if (op != PAGE) {
      // The latest hike stays open even when ended. Never delete its files.
      bool ok = ready && (op == VERIFIED ? storage::verifyArchive(id, argument, current)
                                         : id != current.id && storage::deleteArchive(id, argument));
      packet[11] = ok ? 0 : 1;
      length = 12;
      return;
    }

    bool ok = ready;
    if (!sent) {
      ok = ok && storage::archiveInfo(id, current, entry) && entry.id == id &&
           entry.pointCount <= UINT32_MAX - entry.markCount;
      const uint32_t total = entry.pointCount + entry.markCount;
      ok = ok && argument < total;
      if (ok) count = total - argument > PAGE_SIZE ? PAGE_SIZE : total - argument;
    }
    if (ok && sent < count) {
      const uint32_t index = argument + sent;
      put32(packet + 11, index);
      const size_t n = storage::archiveRead(entry, index, packet + PREFIX, sizeof(packet) - PREFIX);
      if (n && n <= sizeof(packet) - PREFIX) {
        length = PREFIX + n;
        return;
      }
      ok = false;
    }
    packet[2] = DONE;
    put32(packet + 11, argument);
    packet[15] = sent;
    put32(packet + 16, ~crc);
    packet[20] = ok ? 0 : 1;
    length = 21;
  }
};
}  // namespace archivesync
