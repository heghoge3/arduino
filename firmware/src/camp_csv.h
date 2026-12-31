#pragma once
#include <stdint.h>
#include <string.h>

namespace storage {

// Companion values for the SD text copy only, never on the wire.
struct CsvExtra {
  float courseDeg;
  float battMa;
};

// Keep each RTC packet paired with its measurements through partial
// writes, a verified replay after sleep and a clock correction.
template <class Queue>
inline void consumeCamp(Queue& q, uint8_t count) {
  q.campN -= count;
  memmove(q.campBuf, q.campBuf + count, q.campN * sizeof(q.campBuf[0]));
  memmove(q.campCsv, q.campCsv + count, q.campN * sizeof(q.campCsv[0]));
}

}  // namespace storage
