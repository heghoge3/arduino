#pragma once
#include "storage.h"

namespace storage {
// Availability for LCD and radio, separate from the storage driver's mount
// state. A failed capacity read must not turn into "0 MB free" or a good STATUS.
class SdHealth {
 public:
  bool ok(bool writeFailed) const { return sdOk() && !writeFailed && !readFailed; }

  proto::Check check(bool requested, void (*ensure)(), bool writeFailed, uint32_t* freeOut) {
    if (!requested) return {};  // Hidden slot on the other LCD pages only.
    // Use the normal once-per-wake path. Never reopen the hike on refresh.
    ensure();
    uint32_t free = 0;
    readFailed = !sdOk() || !readFreeMb(free);
    if (freeOut) *freeOut = readFailed ? 0 : free;
    if (!ok(writeFailed)) return {6, 2, 9, 0};
    const uint8_t level = spacePressure(free);
    return {6, level, (uint8_t)(level ? 10 : 0), 0};
  }

 private:
  bool readFailed = false;
};
}  // namespace storage
