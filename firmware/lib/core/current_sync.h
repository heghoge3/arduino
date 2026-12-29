#pragma once
#include "proto.h"

// Legacy SYNC for the open hike (and diagnostic log). It has no status field.
// UINT32_MAX cannot be a real batch size on SD. Older Android clients reject
// the count mismatch and leave their verified checkpoint unchanged.
struct SyncJob {
  bool active = false, failed = false;
  uint32_t epoch = 0;
  uint8_t what = 0;
  uint32_t idx = 0, end = 0, sent = 0;
  uint8_t logLimit = 0;
  uint16_t logDelayMs = 0;
  uint32_t logFailedAt = 0;

  // radio::sendEvent already retried five times. Back off only this
  // diagnostic job, so a busy phone does not reread one SD row all minute.
  void delayLog(uint32_t now) {
    logFailedAt = now;
    if (logDelayMs < 400) logDelayMs = logDelayMs ? logDelayMs * 2 : 25;
  }
  bool logReady(uint32_t now) const { return now - logFailedAt >= logDelayMs; }

  bool logOnly() const { return what == proto::CMD_SYNC_LOG; }
  bool blocksChange(bool finishing) const { return active && !(finishing && logOnly()); }

  void checkSnapshot(bool complete) {
    if (what != proto::CMD_SYNC_LOG && (!complete || idx == UINT32_MAX || idx > end))
      failed = true;
  }

  template<class Send>
  bool push(const uint8_t* bytes, size_t size, Send send) {
    if (size) {
      if (!send(bytes, size)) return false;  // Retry this index after BLE congestion.
      logDelayMs = 0;
      ++sent;
    } else if (what != proto::CMD_SYNC_LOG) {
      // A diagnostic log can have holes. Track and mark streams must not.
      failed = true;
      idx = end;
      return false;
    }
    ++idx;
    // Count accepted packets, not SD slots. An unreadable slot is not the end of a page.
    if (logOnly() && logLimit && sent == logLimit) end = idx;
    return true;
  }

  uint32_t doneCount() const { return failed ? UINT32_MAX : sent; }
};
