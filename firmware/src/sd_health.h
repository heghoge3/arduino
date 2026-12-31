#pragma once
#include "storage.h"

namespace storage {
// Availability for LCD and radio, separate from the storage driver's mount
// state. A failed capacity read must not turn into "0 MB free" or a good STATUS.
class SdHealth {
 public:
  bool ok(bool writeFailed) const {
    return sdOk() && !writeFailed && !capacityReadFailed();
  }

  proto::Check check(bool requested, bool writeFailed, uint32_t* freeOut, uint32_t* totalOut=nullptr) {
    if (!requested) return {};  // Hidden slot on the other LCD pages only.
    uint32_t free = 0, total = 0;
    const bool readFailed = !sdOk() || !readCapacityMb(total,free);
    if (totalOut) *totalOut = readFailed ? 0 : total;
    if (freeOut) *freeOut = readFailed ? 0 : free;
    if (readFailed || !ok(writeFailed)) return {6, 2, 9, 0};
    const uint8_t level = spacePressure(free);
    return {6, level, (uint8_t)(level ? 10 : 0), 0};
  }
};
}  // namespace storage
