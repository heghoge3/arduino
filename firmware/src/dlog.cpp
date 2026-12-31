#include "dlog.h"

#include <Arduino.h>
#include <SD.h>
#include <esp_attr.h>
#include <esp_timer.h>
#include <errno.h>
#include <sys/stat.h>
#include <stdarg.h>
#include <string.h>

#include "clock.h"
#include "storage.h"

namespace dlog {

namespace {

constexpr size_t REC = 100;                       // запись all.bin: [длина][пакет LOG ≤ 97], добито нулями
constexpr uint32_t ROTATE_BYTES = 2u * 1024 * 1024;  // ~20 тыс. строк, потом all.bin → old.bin
constexpr long KEEP_DAYS = 30;
constexpr uint32_t FIRST_SYNC = 500;              // первая выгрузка в приложение — последние строки
constexpr uint32_t UP_MAGIC = 0x55505431;
const char* LOG_BIN = "/logs/all.bin";
const char* LOG_OLD = "/logs/old.bin";

// Переживают сон и перезагрузку после сбоя (не выключение питания) — след перед падением не теряется
RTC_NOINIT_ATTR logbuf::Ring g_ring;
RTC_NOINIT_ATTR uint32_t g_upBase;
RTC_NOINIT_ATTR uint32_t g_upMagic;
// Переживают сон
RTC_DATA_ATTR Counters g_cnt;
RTC_DATA_ATTR uint32_t g_upRemainderUs = 0;

// The RTC sleep measurement and esp_timer share no epoch. Accumulate
// durations only, carrying subsecond awake time across short wakeups.
void accrueUs(uint64_t us) {
  us+=g_upRemainderUs;
  g_upBase+=uint32_t(us/1000000);
  g_upRemainderUs=uint32_t(us%1000000);
}
RTC_DATA_ATTR long g_cleanedDay = 0;
// A clean ending is only known for this day and across normal sleep.
// The first append after losing RTC state also checks for a torn line.
RTC_DATA_ATTR uint32_t g_cleanDay = 0;

bool openDaily(File& txt, const char* path, uint32_t id, bool& separate) {
  separate = false;
  const bool check = id != g_cleanDay;
  txt = SD.open(path, check ? "a+" : FILE_APPEND);
  if (!txt || txt.isDirectory()) return false;
  if (!check) return true;
  if (!txt.seek(0, SeekEnd)) return false;
  const size_t end = txt.position();
  if (end == size_t(-1)) return false;
  if (end) {
    uint8_t last;
    // The direction change on an update stream requires a positioning call.
    if (!txt.seek(end - 1) || txt.read(&last, 1) != 1 ||
        !txt.seek(0, SeekEnd) || txt.position() != end) return false;
    separate = last != '\n';
  }
  return true;
}

portMUX_TYPE g_mux = portMUX_INITIALIZER_UNLOCKED;
volatile bool g_debug = true;
bool g_attached = false;
// Main task only. The previous attempt can delay a periodic retry only if
// neither end of the pending queue moved. No persistent state or timer.
struct Retry {
  uint32_t head, flushed, at;
  uint8_t attempts;
  bool unchanged() const { return attempts && head == g_ring.head && flushed == g_ring.flushed; }
  bool wait(uint32_t now) const {
    return unchanged() && attempts >= 2 && now - at < (2000u << (attempts - 2));
  }
};
Retry g_retry{};
uint32_t g_nOld = 0, g_nAll = 0;

// Only a row that actually reported a short write can be completed in place.
// An unrelated tail (card replacement, prior power loss) stays untouched.
RTC_DATA_ATTR uint32_t g_tornSeq = logbuf::NO_SEQ, g_tornIndex = 0;
// The logger may evict a partially written row while the card is offline.
// Keep just that row, independent of the rolling queue, across deep sleep.
RTC_DATA_ATTR uint8_t g_tornRow[REC];

bool matchesTail(uint32_t offset, const uint8_t* row, size_t count) {
  File r = SD.open(LOG_BIN, FILE_READ);
  uint8_t old[REC];
  bool ok = r && r.size() == offset + count && r.seek(offset) &&
            r.read(old, count) == count && memcmp(old, row, count) == 0;
  r.close();
  return ok;
}

bool finishTail(File& bin, uint32_t end, const uint8_t* row) {
  // After reattaching, records() can already count a completed write that
  // returned a short length. Never append a duplicate in that case.
  if (g_nAll != g_tornIndex && g_nAll != g_tornIndex + 1) return false;
  const uint64_t base = uint64_t(g_tornIndex) * REC;
  if (end < base || end > base + REC || base + REC > UINT32_MAX) return false;
  size_t used = end - base;
  if (used) {
    bin.close();
    if (!matchesTail(base, row, used)) return false;
    if (used < REC) {
      bin = SD.open(LOG_BIN, FILE_APPEND);
      if (!bin || !bin.seek(0, SeekEnd) || bin.position() != end) return false;
    }
  }
  if (used < REC) {
    bin.write(row + used, REC - used);  // Closed readback decides, including a second short return.
    bin.close();
    if (!matchesTail(base, row, REC)) return false;
  }
  g_nAll = g_tornIndex;
  return true;
}

bool records(const char* path, uint32_t& count) {
  File f = SD.open(path, FILE_READ);
  if (!f) {
    // exists() can also fail on I/O errors. Only ENOENT is an empty history.
    char full[32];
    snprintf(full, sizeof(full), "/sd%s", path);
    struct stat info{};
    count = 0;
    return !SD.exists(path) && stat(full, &info) != 0 && errno == ENOENT;
  }
  count = f.size() / REC;
  f.close();
  return true;
}

bool readRec(const char* path, uint32_t i, uint8_t* rec) {
  File f = SD.open(path, FILE_READ);
  if (!f) return false;
  bool ok = f.seek((uint64_t)i * REC) && f.read(rec, REC) == (int)REC;
  f.close();
  return ok && rec[0] > 0 && rec[0] < REC;
}

// Номер строки по глобальному индексу (old.bin, затем all.bin); NO_SEQ — не прочитали
uint32_t seqAt(uint32_t idx) {
  uint8_t rec[REC];
  bool ok = idx < g_nOld ? readRec(LOG_OLD, idx, rec) : readRec(LOG_BIN, idx - g_nOld, rec);
  proto::LogLine l;
  if (!ok || !proto::decodeLog(rec + 1, rec[0], l)) return logbuf::NO_SEQ;
  return l.seq;
}

// At the rotation boundary, check the exact length and both ends of a
// generation before retiring anything. Only a missing file is empty.
struct Generation {
  bool present=false;
  uint32_t count=0, first=0, last=0;
  bool same(const Generation& other) const {
    return present==other.present && count==other.count && first==other.first && last==other.last;
  }
};

bool generationAbsent(const char* path) {
  char full[32];
  snprintf(full, sizeof(full), "/sd%s", path);
  struct stat info{};
  return !SD.exists(path) && stat(full, &info) != 0 && errno == ENOENT;
}

bool inspectGeneration(const char* path, Generation& out) {
  out = {};
  File f = SD.open(path, FILE_READ);
  if (!f) return generationAbsent(path);
  out.present = true;
  const size_t size = f.size();
  out.count = size / REC;
  auto readSequence = [&](uint32_t index, uint32_t& number) {
    uint8_t bytes[REC];
    proto::LogLine row{};
    if ((index && !f.seek(index*REC)) || f.read(bytes,REC)!=REC || !bytes[0] || bytes[0]>=REC ||
        !proto::decodeLog(bytes+1,bytes[0],row) || row.seq==logbuf::NO_SEQ) return false;
    number = row.seq;
    return true;
  };
  bool ok = !f.isDirectory() && size%REC==0;
  if (ok && out.count) {
    ok = readSequence(0,out.first);
    out.last = out.first;
    if (ok && out.count>1)
      ok = readSequence(out.count-1,out.last) && out.last>out.first;
  }
  f.close();
  return ok;
}

enum class Step { Idle, Current, Retire, Move };
struct Rotation {
  Step step=Step::Idle;
  uint32_t expectedLast=logbuf::NO_SEQ, at=0;
  Generation current;
} g_rotation;

// At most one phase per sensor loop. Never split a name change from
// its readback: BLE and shutdown always see the same index as storage.
bool rotateStep(bool (*inputsReady)()) {
  auto& r = g_rotation;
  if (r.step==Step::Current) {
    if (!inspectGeneration(LOG_BIN,r.current) || !r.current.count || r.current.count!=g_nAll ||
        r.current.last!=r.expectedLast) return false;
    r.step = Step::Retire;
    return true;
  }
  if (r.step==Step::Retire) {
    // Check the previous generation immediately before retiring it,
    // never from a snapshot preceding a possibly long BLE transfer.
    Generation previous;
    if (!inspectGeneration(LOG_OLD,previous) || previous.count!=g_nOld ||
        (previous.count && previous.last>=r.current.first)) return false;
    r.step = Step::Move;
    if (!previous.present) return true;
    // A slow read may overlap an OFF request. Let the main loop handle
    // it first, without changing either file or trusting a stale check.
    if (inputsReady && !inputsReady()) {
      r.step = Step::Current;
      return true;
    }
    const bool removed = SD.remove(LOG_OLD);
    if (!generationAbsent(LOG_OLD)) {
      Generation remaining;
      if (!inspectGeneration(LOG_OLD,remaining) && !inspectGeneration(LOG_OLD,remaining)) {
        g_attached = false;
        return false;
      }
      if (remaining.present) {
        if (!remaining.same(previous)) g_attached = false;
        return false;
      }
    }
    g_nOld = 0;
    return removed;
  }

  const bool renamed = SD.rename(LOG_BIN,LOG_OLD);
  Generation dest, source;
  for (unsigned attempt=0;attempt<2;++attempt) {
    if (!inspectGeneration(LOG_OLD,dest)) continue;
    if (dest.same(r.current) && generationAbsent(LOG_BIN)) {
      g_nOld = r.current.count;
      g_nAll = 0;
      r.step = Step::Idle;
      return renamed;
    }
    if (!dest.present && inspectGeneration(LOG_BIN,source) && source.same(r.current)) return false;
    break;
  }
  // An ambiguous result must be re-indexed before appending again.
  g_attached = false;
  return false;
}

// Удалить дневные журналы старше 30 дней — раз в сутки, только при проверенном времени
void cleanup() {
  if (!clockx::trusted()) return;
  long today = (long)(clockx::now() / 86400);
  if (today == g_cleanedDay) return;
  g_cleanedDay = today;
  File dir = SD.open("/logs");
  if (!dir) return;
  char victims[8][24];
  int nv = 0;
  for (File f = dir.openNextFile(); f && nv < 8; f = dir.openNextFile()) {
    const char* name = f.name();
    const char* base = strrchr(name, '/');
    base = base ? base + 1 : name;
    long day = strlen(base) == 12 && !strcmp(base + 8, ".log") ? logbuf::dayNumber(base) : -1;
    if (day >= 0 && today - day > KEEP_DAYS) snprintf(victims[nv++], sizeof(victims[0]), "/logs/%s", base);
    f.close();
  }
  dir.close();
  for (int i = 0; i < nv; i++) SD.remove(victims[i]);
  if (nv) log(logbuf::INFO, logbuf::M_SD, "удалено старых журналов: %d", nv);
}

}  // namespace

void begin(uint64_t sleptUs) {
  g_retry = {};
  if (!g_ring.valid()) {
    g_ring.init();
    g_tornSeq = logbuf::NO_SEQ;
  }
  if (g_upMagic != UP_MAGIC || esp_reset_reason() == ESP_RST_POWERON) {
    g_upMagic = UP_MAGIC;
    g_upBase = 0;
    g_upRemainderUs = 0;
  } else if (esp_reset_reason()==ESP_RST_DEEPSLEEP) {
    accrueUs(sleptUs);
  }
  g_cnt.dropped = g_ring.dropped;
}

void attachStorage() {
  if (g_attached || !storage::sdOk()) return;
  if (!SD.exists("/logs")) SD.mkdir("/logs");
  if (!records(LOG_OLD, g_nOld) || !records(LOG_BIN, g_nAll)) {
    ++g_cnt.sdFail;
    return;
  }
  if (g_ring.nextSeq == logbuf::NO_SEQ) {
    // После включения номер берём с SD: продолжаем нумерацию, приложение не получит дублей
    uint32_t last = 0;
    uint32_t total = g_nOld + g_nAll;
    if (total) {
      last = seqAt(total - 1);
      if (last == logbuf::NO_SEQ) {
        ++g_cnt.sdFail;
        return;  // A transient read error cannot restart LOG numbering at one.
      }
    }
    portENTER_CRITICAL(&g_mux);
    g_ring.assignSeq(last + 1);
    portEXIT_CRITICAL(&g_mux);
  }
  g_attached = true;
  cleanup();
}

void setDebug(bool on) { g_debug = on; }
bool debug() { return g_debug; }

uint32_t uptimeS() {
  return g_upBase + uint32_t((uint64_t(esp_timer_get_time())+g_upRemainderUs)/1000000);
}

void beforeSleep() {
  accrueUs(uint64_t(esp_timer_get_time()));
}

void log(uint8_t level, uint8_t module, const char* fmt, ...) {
  if ((level & logbuf::LEVEL_MASK) == logbuf::DBG && !g_debug) return;
  char text[160];
  va_list ap;
  va_start(ap, fmt);
  vsnprintf(text, sizeof(text), fmt, ap);
  va_end(ap);
  uint32_t t = clockx::now();
  if (t < 1600000000u) t = 0;
  uint8_t lv = level | (clockx::trusted() ? logbuf::TIME_OK : 0);
  uint32_t up = uptimeS();
  portENTER_CRITICAL(&g_mux);
  g_ring.push(t, up, lv, module, text, strlen(text));
  g_cnt.dropped = g_ring.dropped;
  portEXIT_CRITICAL(&g_mux);
  // Только если монитор порта открыт: без хоста запись в USB ждёт таймаут и тормозит цикл на батарее
  if (Serial) Serial.printf("[%s %s] %s\n", logbuf::levelChar(level), logbuf::moduleName(module), text);
}

uint32_t pending() {
  portENTER_CRITICAL(&g_mux);
  const uint32_t n = g_ring.pending();
  portEXIT_CRITICAL(&g_mux);
  return n;
}

bool flushForShutdown() {
  flush();
  if (g_tornSeq != logbuf::NO_SEQ) flush();  // A single bounded retry before HOLD release.
  if(!g_attached || !storage::sdOk())return false;
  portENTER_CRITICAL(&g_mux);
  const bool drained=g_ring.pending()==0;
  const uint32_t expected=g_ring.flushed?g_ring.recs[(g_ring.flushed-1)%logbuf::RING_N].seq:logbuf::NO_SEQ;
  portEXIT_CRITICAL(&g_mux);
  if(!drained)return false;
  File f=SD.open(LOG_BIN,FILE_READ);
  const bool sizeOk=(f && uint64_t(f.size())==uint64_t(g_nAll)*REC) ||
    (!g_nAll && !SD.exists(LOG_BIN)); // flush() may have just rotated all.bin to old.bin.
  f.close();
  if(!sizeOk)return false;
  if(expected==logbuf::NO_SEQ)return pending()==0;
  return g_nOld+g_nAll && seqAt(g_nOld+g_nAll-1)==expected && pending()==0;
}

bool urgent() {
  const uint32_t now = millis();
  // A producer can append an error during SD writes. Inspect only the rows
  // still queued instead of clearing a shared flag after an older batch.
  portENTER_CRITICAL(&g_mux);
  const uint32_t n = g_ring.pending();
  bool due = n >= logbuf::RING_N / 2;
  for (uint32_t i = 0; !due && i < n; ++i) {
    due = (g_ring.pendingAt(i).level & logbuf::LEVEL_MASK) == logbuf::ERR;
  }
  if (due && g_retry.wait(now)) due = false;
  portEXIT_CRITICAL(&g_mux);
  return due;
}

static void flushRows();

void flush() {
  // Explicit flushes (sleep, shutdown, sync) always proceed. Snapshot before
  // IO, so an error arriving during the write gets its own fresh attempt.
  portENTER_CRITICAL(&g_mux);
  const uint8_t attempts = !g_retry.unchanged() ? 1 :
      (g_retry.attempts < 4 ? g_retry.attempts + 1 : 4);
  g_retry = {g_ring.head, g_ring.flushed, 0, attempts};
  portEXIT_CRITICAL(&g_mux);
  flushRows();
  g_retry.at = millis();
}

static void flushRows() {
  if (!g_attached) attachStorage();  // Retry metadata after an interrupted attach.
  if (!g_attached || !storage::sdOk()) return;
  portENTER_CRITICAL(&g_mux);
  uint32_t start = g_ring.flushed, n = g_ring.pending();
  portEXIT_CRITICAL(&g_mux);
  if (!n) return;
  File bin = SD.open(LOG_BIN, FILE_APPEND);
  if (!bin) {
    g_cnt.sdFail++;
    return;
  }
  bool checkEnd = true;
  File txt;
  bool dailyError = false, separate = false;
  char curDay[12] = "";
  uint32_t done = 0;
  for (uint32_t i = 0; i < n; i++) {
    proto::LogLine l;
    bool lost;
    portENTER_CRITICAL(&g_mux);
    lost = g_ring.flushed > start + i;  // пока писали, буфер переполнился и строку вытеснило
    l = g_ring.recs[(start + i) % logbuf::RING_N];
    portEXIT_CRITICAL(&g_mux);
    if (!lost) {
      if (l.seq == logbuf::NO_SEQ) break;
      uint8_t rec[REC] = {0};
      size_t len = proto::encodeLog(l, rec + 1, REC - 1);
      rec[0] = (uint8_t)len;
      if (!len) break;
      bool recovered = false;
      if (checkEnd) {
        if (!bin) bin = SD.open(LOG_BIN, FILE_APPEND);
        if (!bin || !bin.seek(0, SeekEnd)) break;
        const size_t end = bin.position();
        if (l.seq == g_tornSeq) {
          if (!finishTail(bin, end, rec)) break;
          recovered = true;
        } else if (g_tornSeq != logbuf::NO_SEQ) {
          proto::LogLine prior{};
          if (g_tornRow[0] >= REC ||
              !proto::decodeLog(g_tornRow+1,g_tornRow[0],prior) ||
              prior.seq != g_tornSeq || prior.seq >= l.seq ||
              !finishTail(bin,end,g_tornRow)) break;
          ++g_nAll;
          g_tornSeq = logbuf::NO_SEQ;
          // finishTail verified and closed the displaced row. The next
          // pending one has its own identity and must still be appended.
          bin = SD.open(LOG_BIN, FILE_APPEND);
          if (!bin || !bin.seek(0,SeekEnd) || bin.position() != uint64_t(g_nAll)*REC) break;
        } else if (end != uint64_t(g_nAll) * REC) break;
        checkEnd = recovered;  // A repaired row was closed before verification.
      }
      if (!recovered && bin.write(rec, REC) != REC) {
        memcpy(g_tornRow,rec,REC);
        g_tornIndex = g_nAll;
        g_tornSeq = l.seq;
        break;
      }
      g_tornSeq = logbuf::NO_SEQ;
      g_nAll++;
      char day[12];
      if (l.time) logbuf::dayName(l.time, day, sizeof(day));
      else strcpy(day, "nodate");
      const uint32_t id = 1u + l.time / 86400u;
      if (strcmp(day, curDay) != 0) {
        if (txt) txt.close();
        char path[32];
        snprintf(path, sizeof(path), "/logs/%s.log", day);
        if (!openDaily(txt, path, id, separate)) {
          txt.close();
          g_cleanDay = 0;
        }
        strcpy(curDay, day);
      }
      if (txt) {
        char line[200];
        const size_t prefix = separate ? 1 : 0;
        if (prefix) line[0] = '\n';
        size_t k = prefix + logbuf::formatLine(l, line + prefix, sizeof(line) - 1 - prefix);
        line[k++] = '\n';
        const size_t written = txt.write((const uint8_t*)line, k);
        if (written != k) {
          dailyError = true;
          g_cleanDay = 0;
          if (written) separate = true;
        } else {
          g_cleanDay = id;
          separate = false;
        }
      } else dailyError = true;
    }
    done++;
  }
  bin.close();
  if (txt) txt.close();
  portENTER_CRITICAL(&g_mux);
  if (start + done > g_ring.flushed) g_ring.markFlushed(start + done - g_ring.flushed);
  portEXIT_CRITICAL(&g_mux);
  // Binary rows are authoritative for sync. Retrying them after a failure
  // of the human-readable copy would duplicate the same sequence numbers.
  if (dailyError || done < n) g_cnt.sdFail++;
  g_rotation.step = Step::Idle;
  if (done == n && uint64_t(g_nAll) * REC > ROTATE_BYTES) {
    portENTER_CRITICAL(&g_mux);
    const uint32_t expected = g_ring.flushed && g_ring.flushed==start+done
        ? g_ring.recs[(g_ring.flushed-1)%logbuf::RING_N].seq : logbuf::NO_SEQ;
    portEXIT_CRITICAL(&g_mux);
    if (expected!=logbuf::NO_SEQ) {
      g_rotation.expectedLast = expected;
      g_rotation.step = Step::Current;
    }
  }
}

bool rotationPending() { return g_rotation.step!=Step::Idle; }

void serviceRotation(bool (*inputsReady)()) {
  if (!rotationPending()) return;
  if (!g_attached || !storage::sdOk() || g_tornSeq!=logbuf::NO_SEQ) {
    g_rotation.step=Step::Idle;
    return;
  }
  const uint32_t now=millis();
  if (g_rotation.step!=Step::Current) {
    const uint32_t elapsed=now-g_rotation.at;
    if (elapsed<40) return;
    if (elapsed>1000) g_rotation.step=Step::Current;  // Recheck after a long deferral.
  }
  if (!rotateStep(inputsReady)) {
    g_rotation.step=Step::Idle;
    ++g_cnt.sdFail;
  }
  g_rotation.at=millis();
}

uint32_t syncEnd() { return g_attached ? g_nOld + g_nAll : 0; }

uint32_t syncStart(uint32_t since) {
  uint32_t total = syncEnd();
  if (since == 0) return total > FIRST_SYNC ? total - FIRST_SYNC : 0;
  // Номера растут — ищем делением пополам первую строку новее since
  uint32_t lo = 0, hi = total;
  while (lo < hi) {
    uint32_t mid = (lo + hi) / 2;
    uint32_t s = seqAt(mid);
    if (s != logbuf::NO_SEQ && s <= since) lo = mid + 1;
    else hi = mid;
  }
  return lo;
}

size_t syncRead(uint32_t idx, uint8_t* out, size_t cap) {
  uint8_t rec[REC];
  bool ok = idx < g_nOld ? readRec(LOG_OLD, idx, rec) : readRec(LOG_BIN, idx - g_nOld, rec);
  if (!ok || rec[0] > cap) return 0;
  memcpy(out, rec + 1, rec[0]);
  return rec[0];
}

Counters& counters() { return g_cnt; }

}  // namespace dlog
