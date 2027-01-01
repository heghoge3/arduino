#include "storage.h"
#include "guard_boot.h"

#include <Arduino.h>
#include <SD.h>
#include <SPI.h>
#include "sd_bus.h"
#include <math.h>
#include <errno.h>
#include <sys/stat.h>
#include <string.h>

#include "pins.h"
#include "hike_files.h"
#include "blacklist_defaults.h"
using hikefiles::pathsForHike;

namespace storage {

namespace {

constexpr size_t MARK_REC = marks::RECORD;           // запись метки в .bin: [длина][пакет MARK ≤ 78]
constexpr uint32_t RAM_POINTS = 8000;     // ~400 КБ PSRAM: больше суток при записи раз в 10 с
constexpr uint32_t RAM_MARKS = 200;

bool g_sd = false;
bool g_capacityReadFailed = false;
bool g_altitudeTrack = false;
bool g_trackReady = false;
bool g_partialTrack = false;

// Only set after a camp append failed. PSRAM and ordinary globals
// disappear on wake, while the camp queue itself lives in RTC.
struct CampAttempt {
  uint32_t hike, index;
  uint8_t packet[proto::POINT_ALT_SIZE], previous[proto::POINT_ALT_SIZE];
  bool altitude, anchored;
};
RTC_DATA_ATTR CampAttempt g_campAttempt{};
uint32_t g_hike = 0;
char g_trackCsv[40], g_trackBin[40], g_markCsv[40], g_markBin[40];

// PSRAM-копия текущего похода
uint8_t* g_ramPoints = nullptr;
// A failed 480 kB allocation should not disable retry of the latest
// interrupted POINT or verification of its bytes before a safe shutdown.
uint8_t g_sparePoint[proto::POINT_ALT_SIZE];
uint8_t* pointSlot(uint32_t index) {
  return g_ramPoints ? g_ramPoints + (index % RAM_POINTS) * proto::POINT_ALT_SIZE : g_sparePoint;
}
// Disk, BLE and the PSRAM ring share absolute indices. Reopening a hike
// starts an empty cache AFTER the disk prefix, even if old slots remain.
uint32_t g_ramPointBase = 0, g_ramPointCount = 0;
uint32_t firstRamPoint() {
  const uint32_t capacity=g_ramPoints ? RAM_POINTS : 1;
  return g_ramPointCount - g_ramPointBase > capacity
      ? g_ramPointCount - capacity : g_ramPointBase;
}
uint8_t* g_ramMarks = nullptr;
marks::Journal g_marks;

uint32_t g_sdPointCount = 0;
enum class Tail { Clean, Pending, Attempted };
Tail g_pointTail = Tail::Clean;
bool useRamPoints() { return !g_sd || g_pointTail != Tail::Clean; }


void fileNames(uint32_t t) {
  pathsForHike(t, g_trackCsv, g_trackBin, g_markCsv, g_markBin);
  if (g_altitudeTrack) hikefiles::altitudeTrackPath(t, g_trackBin);
}

size_t pointWidth() { return g_altitudeTrack ? proto::POINT_ALT_SIZE : proto::POINT_SIZE; }

void isoTime(uint32_t t, char* out, size_t cap) {
  long z = t / 86400 + 719468, era = z / 146097;
  unsigned doe = z - era * 146097, yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
  unsigned doy = doe - (365 * yoe + yoe / 4 - yoe / 100), mp = (5 * doy + 2) / 153;
  unsigned d = doy - (153 * mp + 2) / 5 + 1, m = mp < 10 ? mp + 3 : mp - 9;
  int y = yoe + era * 400 + (m <= 2);
  uint32_t s = t % 86400;
  snprintf(out, cap, "%04d-%02u-%02uT%02lu:%02lu:%02luZ", y, m, d, s / 3600, (s / 60) % 60, s % 60);
}

const char markHeader[] = "ts_utc,id,type,text,lat,lon";
// Keep preparation and reopen checks byte-identical without allocating
// a pair of temporary Strings every time a card wakes.
#define TRACK_CSV_COLUMNS \
  "ts_utc,lat,lon,alt_gps,sats,hdop,speed,course,spoof,spoof_reason,temp_raw,temp_corr,hum,press," \
  "alt_baro,batt_v,batt_ma,steps,heading,src,mark_id"
constexpr char legacyHeader[] = TRACK_CSV_COLUMNS;
constexpr char altitudeHeader[] = TRACK_CSV_COLUMNS
  ",estimated_relative_m,correction_m,alt_gps_raw,mpu_still,moving,stationary,gps_correction,gps_used,fix_type,vdop,uncertain";
#undef TRACK_CSV_COLUMNS

// Retain a known clean boundary over normal sleeps only. A cold boot has
// no evidence that the final println finished, even with a complete POINT.
RTC_DATA_ATTR uint32_t cleanCsvHike=0;

// Arduino-ESP32 2.0.17 caches stat() *before* fopen(). On creation the
// cached length is undefined, on truncation it can still be the old length.
// Check the open stream itself before the first write. Never treat a failed
// seek/ftell as an empty file. Closed-file verification remains independent.
bool streamEnd(File& file, size_t& size) {
  if (!file || file.isDirectory() || !file.seek(0,SeekEnd)) return false;
  size=file.position();
  return size!=SIZE_MAX;
}

bool ensureHeader(const char* path, const char* header, bool checkEmpty=false, uint32_t trackId=0) {
  if (!checkEmpty && SD.exists(path)) return true;
  // exists() can also fail on I/O errors. Do not truncate a surviving CSV.
  File f = SD.open(path, FILE_APPEND);
  size_t end;
  if (!streamEnd(f,end)) { f.close(); return false; }
  const bool fresh=!end;
  const bool ok=!fresh || f.println(header)==strlen(header)+2;
  if (fresh && trackId) cleanCsvHike=ok ? trackId : 0;
  f.close();
  return ok;
}

bool missing(const char* path) {
  if (SD.exists(path)) return false;
  char full[48];
  snprintf(full,sizeof(full),"/sd%s",path);
  struct stat info{};
  return stat(full,&info)!=0 && errno==ENOENT;
}

// Before START commits to NVS the only valid artifacts are empty binaries
// and zero-length or exact header-only CSVs. Never adopt an orphan record.
bool startFile(const char* path,const char* header=nullptr,bool prepared=false) {
  File f=SD.open(path,FILE_READ);
  if (!f) return !prepared && missing(path);
  const size_t size=f.size();
  bool ok=!size && (!prepared || !header);
  if (size && header && size==strlen(header)+2) {
    uint8_t bytes[sizeof(altitudeHeader)+1];
    ok=size<=sizeof(bytes) && f.read(bytes,size)==size &&
        !memcmp(bytes,header,size-2) && bytes[size-2]=='\r' && bytes[size-1]=='\n';
  }
  f.close();
  return ok;
}

bool fileRecords(const char* path, size_t rec, uint32_t& count, bool& partial) {
  File f = SD.open(path, FILE_READ);
  if (!f) return false;
  const size_t size=f.size();
  count=size/rec; // Complete prefix remains readable after a torn append.
  f.close();
  partial = size%rec != 0;
  return !partial;
}

// Число из пакета → текст CSV; «нет данных» → пусто
void fmtScaled(char* out, size_t cap, int32_t v, float scale, int digits, bool na) {
  if (na) { out[0] = 0; return; }
  snprintf(out, cap, "%.*f", digits, v / scale);
}

}  // namespace

bool begin() {
  if (!g_ramPoints) g_ramPoints = static_cast<uint8_t*>(ps_malloc(RAM_POINTS * proto::POINT_ALT_SIZE));
  if (!g_ramMarks) g_ramMarks = static_cast<uint8_t*>(ps_malloc(RAM_MARKS * MARK_REC));
  guardedboot::enter(startguard::Phase::Bus);
  struct Pins {
    void pullUp(int pin) { pinMode(pin,INPUT_PULLUP); delayMicroseconds(250); }
    void high(int pin) { digitalWrite(pin,HIGH); }
    void output(int pin) { pinMode(pin,OUTPUT); }
    // ESP32 Arduino OUTPUT enables readback (GPIO_MODE_INPUT_OUTPUT).
    bool isHigh(int pin) { delayMicroseconds(2); return digitalRead(pin)==HIGH; }
    void release(int pin) { pinMode(pin,INPUT); }
  } pins;
  const bool busReady=sdbus::start(pins,SPI,PIN_SD_SCK,PIN_SD_MISO,PIN_SD_MOSI,PIN_SD_CS);
  guardedboot::enter(startguard::Phase::Mount);
  g_capacityReadFailed = false;
  g_sd = busReady && SD.begin(PIN_SD_CS, SPI, 4000000) && SD.cardType() != CARD_NONE;
  guardedboot::enter(startguard::Phase::Files);
  if (g_sd) {
    if (!SD.exists("/tracks")) SD.mkdir("/tracks");
    if (!SD.exists("/marks")) SD.mkdir("/marks");
  }
  return g_sd;
}

bool sdOk() { return g_sd; }
uint32_t freeMb() {
  uint32_t mb=0;
  return readFreeMb(mb) ? mb : 0;
}
bool readFreeMb(uint32_t& mb) {
  uint32_t total;
  return readCapacityMb(total,mb);
}
bool capacityReadFailed() { return g_capacityReadFailed; }
bool readCapacityMb(uint32_t& totalMb, uint32_t& freeMb) {
  // Both SD calls query FatFS. Do not fetch total again for the same report.
  totalMb=freeMb=0;
  if (!g_sd) return false;
  const uint64_t total=SD.totalBytes();
  if (!total) {
    g_capacityReadFailed=true;
    return false;
  }
  const uint64_t used=SD.usedBytes();
  // usedBytes() returns zero on failure. A mounted card has at least /tracks and /marks.
  g_capacityReadFailed=!used || used>total;
  if (g_capacityReadFailed) return false;
  totalMb=total/(1024*1024);
  freeMb=(total-used)/(1024*1024);
  return true;
}

void openHike(uint32_t hikeStart) {
  g_hike = hikeStart;
  g_altitudeTrack = false;
  g_ramPointBase = g_ramPointCount = g_sdPointCount = 0;
  g_pointTail = Tail::Clean;
  g_marks = marks::Journal{};
  g_trackReady = false;
  g_partialTrack = false;
  if (!hikeStart) return;
  fileNames(hikeStart);
  if (g_sd) {
    // A missing .elev after wake is not proof of a legacy .bin. Opening
    // FILE_APPEND in that state would create a second, incompatible track.
    char altitude[40];
    hikefiles::altitudeTrackPath(hikeStart, altitude);
    g_altitudeTrack = !missing(altitude);
    const bool legacy = !missing(g_trackBin);
    if (g_altitudeTrack) strcpy(g_trackBin,altitude);
    g_trackReady = g_altitudeTrack!=legacy && fileRecords(g_trackBin,pointWidth(),g_sdPointCount,g_partialTrack);
    if (g_trackReady) {
      ensureHeader(g_trackCsv, g_altitudeTrack ? altitudeHeader : legacyHeader, cleanCsvHike!=g_hike, g_hike);
      ensureHeader(g_markCsv, markHeader);
    }
    File f = SD.open(g_markBin, FILE_READ);
    if (!f) {
      // Legacy hikes could have no marks file until the first mark.
      // Like archive indexing, distinguish ENOENT from a real VFS failure.
      char path[48];
      snprintf(path, sizeof(path), "/sd%s", g_markBin);
      struct stat info{};
      g_marks.open(0, 0, stat(path, &info) != 0 && errno == ENOENT);
    } else {
      const size_t bytes = f.size();
      const uint32_t count = bytes / MARK_REC;
      uint8_t rec[MARK_REC];
      proto::Mark last{};
      const bool readable = bytes % MARK_REC == 0 && count <= UINT16_MAX &&
        (!count || (f.seek(bytes - MARK_REC) && f.read(rec, MARK_REC) == MARK_REC &&
          rec[0] < MARK_REC && proto::decodeMark(rec + 1, rec[0], last)));
      f.close();
      g_marks.open(count, last.id, readable);
    }
    g_ramPointBase = g_ramPointCount = g_sdPointCount;
  }
}

void retainCampHead(const uint8_t* head) {
  // An unresolved read failure must survive another wake. Never turn
  // an unknown file or an unattempted queue entry into a write intent.
  if (!head || g_campAttempt.hike || g_pointTail != Tail::Attempted ||
      g_sdPointCount >= g_ramPointCount || firstRamPoint() > g_sdPointCount ||
      memcmp(pointSlot(g_sdPointCount), head, proto::POINT_ALT_SIZE)) return;
  g_campAttempt.hike = g_hike;
  g_campAttempt.index = g_sdPointCount;
  g_campAttempt.altitude = g_altitudeTrack;
  memcpy(g_campAttempt.packet, head, proto::POINT_ALT_SIZE);
  g_campAttempt.anchored = !g_sdPointCount;
  if (g_sdPointCount) {
    // Match the preceding record, particularly when only one byte of
    // this packet made it to the card. No extra reads on healthy writes.
    const uint32_t previous = g_sdPointCount - 1;
    const size_t width = pointWidth();
    if (previous >= firstRamPoint()) {
      memcpy(g_campAttempt.previous, pointSlot(previous), width);
      g_campAttempt.anchored = true;
    } else if (g_sd) {
      for (unsigned attempt = 0; attempt < 2 && !g_campAttempt.anchored; ++attempt) {
        File f = SD.open(g_trackBin, FILE_READ);
        g_campAttempt.anchored = f && f.seek(previous * width) &&
            f.read(g_campAttempt.previous, width) == width;
        f.close();
      }
    }
  }
}

CampReplay finishCampHeadBeforeShift(const uint8_t* head, const CsvExtra& extra) {
  if (!head || !g_campAttempt.hike) return CampReplay::None;
  // Do not change the timestamp of a partial row: the SD prefix and
  // the retained packet must still be identical for a safe retry.
  if (!g_sd || !g_trackReady || g_hike != g_campAttempt.hike ||
      g_pointTail != Tail::Attempted || g_sdPointCount != g_campAttempt.index ||
      g_ramPointCount != g_sdPointCount+1 || firstRamPoint()>g_sdPointCount ||
      memcmp(head, g_campAttempt.packet, proto::POINT_ALT_SIZE) ||
      memcmp(head, pointSlot(g_sdPointCount), proto::POINT_ALT_SIZE))
    return CampReplay::Blocked;
  proto::Point p{};
  bool verified=false;
  if (!proto::decodePoint(head, proto::POINT_ALT_SIZE, p)) return CampReplay::Blocked;
  // A failed CSV does not invalidate a verified binary packet.
  return (appendPoint(p, extra, &verified) || verified)
      ? CampReplay::Saved : CampReplay::Blocked;
}

CampReplay restoreCampHead(const uint8_t* head) {
  if (!head) { g_campAttempt.hike = 0; return CampReplay::None; }
  if (!g_campAttempt.hike) return CampReplay::None;

  // Allow the same retry that was possible before a planned sleep. A
  // conflict vetoes even ordinary appends until a later verified reopen.
  const bool known = g_trackReady || g_partialTrack;
  g_trackReady = false;
  const uint32_t index = g_campAttempt.index;
  const size_t width = pointWidth();
  const uint64_t offset = uint64_t(index) * width;
  if (!g_sd || !known || g_hike != g_campAttempt.hike || g_altitudeTrack != g_campAttempt.altitude ||
      memcmp(head, g_campAttempt.packet, proto::POINT_ALT_SIZE) || offset + width > UINT32_MAX)
    return CampReplay::Blocked;

  File f = SD.open(g_trackBin, FILE_READ);
  if (!f) return CampReplay::Blocked;
  const size_t end = f.size();
  const bool range = end >= offset && end <= offset + width && end / width == g_sdPointCount;
  const size_t used = range ? end - offset : 0;
  uint8_t check[proto::POINT_ALT_SIZE];
  const bool samePrefix = !index || (g_campAttempt.anchored &&
      f.seek(uint32_t(offset - width)) && f.read(check, width) == width &&
      !memcmp(check, g_campAttempt.previous, width));
  const bool exact = range && samePrefix && (!used || (f.seek(uint32_t(offset)) &&
      f.read(check, used) == used && !memcmp(check, head, used)));
  f.close();
  if (!exact) return CampReplay::Blocked;

  g_trackReady = true;
  g_partialTrack = false;
  if (used == width) {
    g_campAttempt.hike = 0;
    return CampReplay::Saved;
  }
  // Do not write during open. appendPoint will recheck the closed
  // prefix before appending any missing bytes and then verify the row.
  memcpy(pointSlot(index), head, proto::POINT_ALT_SIZE);
  g_ramPointCount = index + 1;
  g_pointTail = Tail::Attempted;
  return CampReplay::None;
}

VolatileTail volatileTail(const uint8_t* head) {
  VolatileTail result{g_ramPointCount - g_sdPointCount, g_marks.total - g_marks.disk};
  if (result.points && head) {
    const bool cached = firstRamPoint() <= g_sdPointCount &&
        !memcmp(head, pointSlot(g_sdPointCount), proto::POINT_ALT_SIZE);
    const bool retained = g_campAttempt.hike == g_hike && g_campAttempt.index == g_sdPointCount &&
        !memcmp(head, g_campAttempt.packet, proto::POINT_ALT_SIZE);
    if (cached || retained) --result.points;
  }
  return result;
}

uint32_t hikeStart() { return g_hike; }
bool altitudeTrack() { return g_altitudeTrack; }

bool prepareHike(uint32_t id, const char** stage) {
  if (stage) *stage=nullptr;
  const auto fail=[stage](const char* reason) {
    if (stage) *stage=reason;
    return false;
  };
  if (!id) return fail("invalid ID");
  if (!g_sd || freeMb()==0) return fail("capacity");
  // With reset clocks/NVS the proposed ID can already be in use, even
  // without a completion sidecar. Inspect every path before creating any.
  for (const char* ext : {"end", "del", "evc", "ack", "atp"}) {
    char path[40];
    snprintf(path,sizeof(path),"/tracks/%lu.%s",(unsigned long)id,ext);
    if (!missing(path)) return fail("archive ID");
  }
  char csv[40], legacyBin[40], markCsv[40], markBin[40], altitude[40];
  pathsForHike(id, csv, legacyBin, markCsv, markBin);
  hikefiles::altitudeTrackPath(id, altitude);
  if (!missing(legacyBin) || !startFile(altitude) || !startFile(markBin)) return fail("existing binary");
  if (missing(altitude) && (!missing(csv) || !missing(markCsv) || !missing(markBin))) return fail("orphan files");
  if (!startFile(csv,altitudeHeader) || !startFile(markCsv,markHeader)) return fail("existing CSV");
  for (const char* path : {altitude,markBin}) {
    File f=SD.open(path,FILE_APPEND);
    size_t end;
    if (!streamEnd(f,end) || end) {
      f.close();
      return fail(path==altitude ? "create track" : "create marks");
    }
    f.flush(); f.close();
  }
  if (!startFile(altitude,nullptr,true) || !startFile(markBin,nullptr,true)) return fail("verify binary");
  if (!ensureHeader(csv,altitudeHeader,true)) return fail("track CSV");
  if (!ensureHeader(markCsv,markHeader,true)) return fail("marks CSV");
  if (!startFile(csv,altitudeHeader,true) || !startFile(markCsv,markHeader,true)) return fail("verify CSV");
  cleanCsvHike=id;  // startFile verified the exact header including CRLF.
  openHike(id);
  if (!g_altitudeTrack || g_sdPointCount || g_marks.total || !verifyClosedCheckpoint())
    return fail("reopen");
  return true;
}

bool verifyClosedCheckpoint() {
  if(!g_sd)return false;
  if(!g_hike)return true;
  if(!g_trackReady || g_pointTail != Tail::Clean || !g_marks.ready || g_marks.fault)return false;
  auto verify=[](const char* path,uint32_t count,size_t width,const uint8_t* latest,bool optional) {
    if(!SD.exists(path))return optional && count==0 && missing(path);
    File f=SD.open(path,FILE_READ);
    bool ok=f && uint64_t(f.size())==uint64_t(count)*width;
    uint8_t bytes[MARK_REC];
    if(ok && count && latest)ok=f.seek((count-1)*width) &&
      f.read(bytes,width)==int(width) && !memcmp(bytes,latest,width);
    f.close();return ok;
  };
  const uint8_t* point=g_ramPointCount>g_ramPointBase ? pointSlot(g_ramPointCount-1) : nullptr;
  const uint8_t* mark=g_ramMarks&&g_marks.cached
    ?g_ramMarks+((g_marks.total-1)%RAM_MARKS)*MARK_REC:nullptr;
  return verify(g_trackBin,g_sdPointCount,pointWidth(),point,false) &&
    verify(g_markBin,g_marks.disk,MARK_REC,mark,true) && SD.exists(g_trackCsv) && SD.exists(g_markCsv);
}

bool readCompletion(uint32_t id,void* data,size_t size) {
  if (!g_sd || !id) return false;
  char path[48]; snprintf(path,sizeof(path),"/tracks/%lu.end",(unsigned long)id);
  File f=SD.open(path,FILE_READ);
  bool ok=f && f.size()==size && f.read((uint8_t*)data,size)==size;
  f.close(); return ok;
}

bool saveCompletion(uint32_t id,const void* data,size_t size) {
  if (!g_sd || !id || !data || size!=sizeof(hike::State)) return false;
  hike::State value{};
  memcpy(&value,data,size);
  if (!hike::valid(value) || value.phase!=hike::ENDED || value.id!=id) return false;

  // START repeats the END mirror after FINISH. Never truncate the already
  // confirmed mirror on a retry, especially when the card is nearly full.
  char path[48]; snprintf(path,sizeof(path),"/tracks/%lu.end",(unsigned long)id);
  const auto* bytes=static_cast<const uint8_t*>(data);
  File existing=SD.open(path,FILE_READ);
  size_t prefix=0;
  bool malformed=false;
  if (existing) {
    hike::State previous{};
    prefix=existing.size();
    const bool read=prefix<=size && (!prefix || existing.read(reinterpret_cast<uint8_t*>(&previous),prefix)==prefix);
    existing.close();
    if (!read) return false;
    if (!memcmp(&previous,data,prefix)) {
      if (prefix==size) return true;
    } else {
      // Only a malformed mirror may be repaired from the authoritative NVS
      // state. Leave conflicting valid histories for manual reconciliation.
      if (prefix==size && hike::valid(previous)) return false;
      malformed=true;
      prefix=0;
    }
  }

  File f=SD.open(path,malformed ? FILE_WRITE : FILE_APPEND);
  if (!f) return false;
  size_t end;
  const bool written=streamEnd(f,end) && end==prefix && f.write(bytes+prefix,size-prefix)==size-prefix;
  f.flush(); f.close();
  hike::State check{};
  return written && readCompletion(id,&check,size) && !memcmp(&check,data,size);
}

// A short write or a power cut can leave the next text sample attached
// to an incomplete row. Preserve that prefix, never rewrite the binary.
static bool separateCsvTail() {
  if (cleanCsvHike==g_hike) return true;
  for (int pass=0;pass<2;++pass) {
    File tail=SD.open(g_trackCsv,FILE_READ);
    const size_t size=tail ? tail.size() : 0;
    uint8_t end=0;
    const bool read=size && tail.seek(size-1) && tail.read(&end,1)==1;
    tail.close();
    if (!read) return false;
    if (end=='\n') {
      cleanCsvHike=g_hike;
      return true;
    }
    if (pass) return false;
    File separator=SD.open(g_trackCsv,FILE_APPEND);
    if (!separator || separator.size()!=size) { separator.close(); return false; }
    separator.print(end=='\r' ? "\n" : "\r\n");
    separator.close();  // A fresh read decides even when the return count was wrong.
  }
  return false;
}

static bool appendRow(const proto::Point& p, const CsvExtra& extra, bool* verifiedOnError,
                      File& csv, bool& reuse, bool* interrupted=nullptr) {
  if (verifiedOnError) *verifiedOnError = false;
  if (!g_hike) return false;
  uint8_t pkt[proto::POINT_ALT_SIZE];
  proto::encodePoint(p, pkt, sizeof(pkt), true);
  // A camp flush can retry its first unsaved sample many times. Keep one
  // RAM copy, not a duplicate for each retry. Never overtake an unsaved tail.
  const bool retry = g_pointTail != Tail::Clean && g_ramPointCount > g_ramPointBase &&
      !memcmp(pointSlot(g_ramPointCount - 1), pkt, sizeof(pkt));
  if (!retry) {
    if (g_pointTail != Tail::Clean) g_sd = false;
    memcpy(pointSlot(g_ramPointCount), pkt, sizeof(pkt));
    g_ramPointCount++;
  }
  if (g_pointTail == Tail::Clean) g_pointTail = Tail::Pending;
  if (!g_sd || !g_trackReady) return false;

  const size_t width = pointWidth();
  const uint64_t offset = uint64_t(g_sdPointCount) * width;
  auto verified = [&](size_t n) {
    File r = SD.open(g_trackBin, FILE_READ);
    uint8_t check[proto::POINT_ALT_SIZE];
    const bool match = r && r.size() == offset + n && r.seek(uint32_t(offset)) &&
        r.read(check, n) == n && !memcmp(check, pkt, n);
    r.close();
    return match;
  };
  File b = SD.open(g_trackBin, FILE_APPEND);
  if (!b && csv) {
    // A card with just one free descriptor must still accept the binary point.
    csv.close();
    reuse = false;
    b = SD.open(g_trackBin, FILE_APPEND);
  }
  if (!b) {
    // No bytes were offered to this handle. A future append must still
    // see the expected offset; Pending never authorizes a torn prefix.
    if (interrupted) *interrupted = true;
    return false;
  }
  const size_t end = b.size();
  if (end == offset) {
    g_pointTail = Tail::Attempted;
    const bool written = b.write(pkt, width) == width;
    b.close();
    if (!written || ((retry || p.startAnchor) && !verified(width))) {
      if (interrupted) *interrupted = true;
      return false;
    }
  } else {
    b.close();
    // Only resume our own interrupted append in this session. A pre-existing
    // partial file or different bytes are never repaired speculatively.
    if (!retry || g_pointTail != Tail::Attempted || end < offset || end > offset + width)
      return false;
    const size_t prefix = end - offset;
    if (!verified(prefix)) return false;
    if (prefix < width) {
      File tail = SD.open(g_trackBin, FILE_APPEND);
      const size_t missing = width - prefix;
      const bool written = tail && tail.size() == end && tail.write(pkt + prefix, missing) == missing;
      tail.close();
      if (!written || !verified(width)) {
        if (interrupted) *interrupted = true;
        return false;
      }
    }
  }

  char ts[24], altG[12], altB[12], tr[12], tc[12], hd[8];
  isoTime(p.time, ts, sizeof(ts));
  fmtScaled(altG, sizeof(altG), p.altGps10, 10, 1, p.altGps10 == proto::NA16);
  fmtScaled(altB, sizeof(altB), p.altBaro10, 10, 1, p.altBaro10 == proto::NA16);
  fmtScaled(tr, sizeof(tr), p.tempRaw100, 100, 2, p.tempRaw100 == proto::NA16);
  fmtScaled(tc, sizeof(tc), p.tempCorr100, 100, 2, p.tempCorr100 == proto::NA16);
  fmtScaled(hd, sizeof(hd), p.hdop10, 10, 1, p.hdop10 == proto::HDOP_NA);
  const char* src = p.startAnchor ? "start" : p.src == 1 ? "gps" : (p.src == 2 ? "pdr" : (p.src == proto::SRC_PAUSE ? "pause" : "none"));
  char line[352];
  int n = snprintf(line, sizeof(line), "%s,%.7f,%.7f,%s,%u,%s,%.1f,%.1f,%d,%u,%s,%s,%.2f,%.2f,%s,%.3f,%.1f,%lu,%.1f,%s,",
                   ts, p.lat7 / 1e7, p.lon7 / 1e7, altG, p.sats, hd, p.speed10 / 10.0, extra.courseDeg, p.spoof ? 1 : 0,
                   p.spoofMask, tr, tc, p.hum100 / 100.0, p.pressPa / 100.0, altB, p.battMv / 1000.0, extra.battMa,
                   (unsigned long)p.steps, p.heading10 / 10.0, src);
  if (g_altitudeTrack && n > 0 && size_t(n) < sizeof(line)) {
    char relative[12], correction[12], gpsRaw[12], vdop[8];
    fmtScaled(relative, sizeof(relative), p.relativeAltM, 1, 0, p.relativeAltM == proto::NA16);
    fmtScaled(correction, sizeof(correction), p.altCorrection10, 10, 1, p.altCorrection10 == proto::NA16);
    fmtScaled(gpsRaw, sizeof(gpsRaw), p.rawGpsAltM, 1, 0, p.rawGpsAltM == proto::NA16);
    fmtScaled(vdop, sizeof(vdop), p.vdop10, 10, 1, p.vdop10 == proto::HDOP_NA);
    n += snprintf(line + n, sizeof(line) - n, ",%s,%s,%s,%d,%d,%d,%d,%d,%u,%s,%d",
                  relative, correction, gpsRaw, bool(p.altitudeFlags & proto::ALT_MPU_QUIET),
                  bool(p.altitudeFlags & proto::ALT_MOVING), bool(p.altitudeFlags & proto::ALT_STATIONARY),
                  bool(p.altitudeFlags & proto::ALT_GPS_CORRECTION),
                  bool(p.altitudeFlags & proto::ALT_GPS_USED), p.gpsFixType, vdop, p.uncertain);
  }
  if (!csv && separateCsvTail()) csv = SD.open(g_trackCsv, FILE_APPEND);
  const size_t sent=csv && n>0 && size_t(n)<sizeof(line) ? csv.println(line) : 0;
  const bool copied=sent && sent==size_t(n)+2;
  if (!copied) cleanCsvHike=0;
  if (!reuse || !copied) csv.close();
  else csv.flush();  // Arduino ESP32 VFS runs fflush + fsync on each completed row.
  if (!copied && verifiedOnError) {
    if (!p.startAnchor && !verified(width)) return false;
    *verifiedOnError = true;
  }
  if (g_campAttempt.hike == g_hike && g_campAttempt.index == g_sdPointCount)
    g_campAttempt.hike = 0;
  ++g_sdPointCount;
  g_pointTail = Tail::Clean;
  return copied;
}

bool appendPoint(const proto::Point& p, const CsvExtra& extra, bool* verifiedOnError) {
  File csv;
  bool reuse=false;
  return appendRow(p,extra,verifiedOnError,csv,reuse);
}

uint8_t appendCamp(const uint8_t (*packets)[proto::POINT_ALT_SIZE], const CsvExtra* extra,
                   uint8_t count, WriteFault& error) {
  // Never clear a fault based on another hike, a changed head or an
  // unrelated append. A retry in appendRow verifies the full record on SD.
  const auto ownsHead = [](const uint8_t* head) {
    if (!g_sd || !g_trackReady || !g_hike || g_ramPointCount != g_sdPointCount + 1 ||
        memcmp(head, pointSlot(g_sdPointCount), proto::POINT_ALT_SIZE)) return false;
    if (g_pointTail == Tail::Pending) return !g_campAttempt.hike;
    return g_pointTail == Tail::Attempted && g_campAttempt.hike == g_hike &&
        g_campAttempt.index == g_sdPointCount && g_campAttempt.altitude == g_altitudeTrack &&
        !memcmp(head, g_campAttempt.packet, proto::POINT_ALT_SIZE);
  };
  if (!count) return 0;
  if (error.pending() && !ownsHead(packets[0])) {
    error = true;
    return 0;
  }
  // Retain only the CSV handle, only within this synchronous flush. Keep
  // closing and validating the authoritative binary file for every row.
  File csv;
  uint8_t saved=0;
  bool reuse=true;
  while (saved<count) {
    if (saved+1==count) reuse=false;
    proto::Point p{};
    bool verified=false, interrupted=false;
    if (!proto::decodePoint(packets[saved],proto::POINT_ALT_SIZE,p) ||
        !appendRow(p,extra[saved],&verified,csv,reuse,&interrupted)) {
      if (!verified) retainCampHead(packets[saved]);
      if (interrupted && ownsHead(packets[saved])) error.interrupted();
      else error=true;
      if (!verified) break;
    }
    ++saved;
  }
  if (csv) csv.close();
  // No extra reads on healthy writes. An uncertain final readback keeps
  // recording controls and HOLD protected, even after the queue drained.
  if (error.pending() && saved == count) error = !verifyClosedCheckpoint();
  return saved;
}

bool appendImmediatePoint(const proto::Point& p, const CsvExtra& extra) {
  if (appendPoint(p, extra)) return true;
  // A hike in progress has no camp queue to retry this sample after a
  // transient failure. Never retry a committed binary row after a CSV error.
  return g_sd && g_trackReady && g_pointTail != Tail::Clean && appendPoint(p, extra);
}

StartWrite appendStartPoint(const proto::Point& p, const CsvExtra& extra) {
  if (!p.startAnchor || p.src || !g_hike || !g_sd || !g_trackReady ||
      g_pointTail!=Tail::Clean || g_ramPointCount!=g_sdPointCount) return StartWrite::Refused;

  // Unlike automatic samples an unconfirmed manual anchor must not enter
  // a later BLE sync. Preserve the overwritten slot even without PSRAM.
  const uint32_t index=g_ramPointCount;
  const bool full=index-g_ramPointBase >= (g_ramPoints ? RAM_POINTS:1);
  uint8_t prior[proto::POINT_ALT_SIZE];
  if (full) memcpy(prior,pointSlot(index),sizeof(prior));
  bool verified=false;
  bool saved=appendPoint(p,extra,&verified);
  if (!saved && !verified && g_sd && g_trackReady && g_pointTail!=Tail::Clean)
    saved=appendPoint(p,extra,&verified);
  if (saved) return StartWrite::Stored;
  if (verified) return StartWrite::CsvWarning;

  g_ramPointCount=index;
  if (full) memcpy(pointSlot(index),prior,sizeof(prior));
  g_pointTail=Tail::Clean;
  File f=SD.open(g_trackBin,FILE_READ);
  const bool unchanged=f && f.size()==uint64_t(index)*pointWidth();
  f.close();
  if (unchanged) return StartWrite::Refused;
  // Never erase a partial, foreign or possibly complete row, or let a
  // different sample finish its bytes without a successful reopen.
  g_trackReady=false;
  return StartWrite::Uncertain;
}

uint32_t pointCount() { return useRamPoints() ? g_ramPointCount : g_sdPointCount; }

bool readPoint(uint32_t i, proto::Point& out) {
  uint8_t pkt[proto::POINT_ALT_SIZE];
  if (!useRamPoints() || (g_sd && i < firstRamPoint())) {
    File b = SD.open(g_trackBin, FILE_READ);
    if (!b) return false;
    const size_t width = pointWidth();
    bool ok = i < g_sdPointCount && b.seek(i * width) && b.read(pkt, width) == int(width);
    b.close();
    return ok && proto::decodePoint(pkt, width, out);
  }
  // PSRAM keeps a ring. Without it only the last point is available.
  if (i >= g_ramPointCount || i < firstRamPoint()) return false;
  return proto::decodePoint(pointSlot(i), sizeof(pkt), out);
}

uint32_t firstPointSince(uint32_t utc) {
  uint32_t n = pointCount();
  uint32_t lo = g_sd ? 0 : firstRamPoint(), hi = n;
  proto::Point p;
  // Записи идут по времени — двоичный поиск
  while (lo < hi) {
    uint32_t mid = (lo + hi) / 2;
    if (!readPoint(mid, p)) {
      // A pending append already makes this snapshot incomplete. If the
      // earlier card prefix is unreadable, still offer the known RAM suffix.
      if (!useRamPoints() || mid >= firstRamPoint() || firstRamPoint() >= n) return UINT32_MAX;
      lo = firstRamPoint();
      hi = n;
      continue;
    }
    if (p.time < utc) lo = mid + 1;
    else hi = mid;
  }
  return lo;
}

uint32_t lastPointTime() {
  proto::Point p;
  uint32_t n = pointCount();
  return n && readPoint(n - 1, p) ? p.time : 0;
}

bool visitPoints(void (*visit)(void*,const proto::Point&), void* context) {
  if (g_sd) {
    File f=SD.open(g_trackBin,FILE_READ); if (!f) return false;
    uint8_t bytes[proto::POINT_ALT_SIZE]; proto::Point p{};
    const size_t width = pointWidth();
    const bool aligned = g_trackReady && f.size() == uint64_t(g_sdPointCount) * width;
    for (uint32_t i=0; i<g_sdPointCount; ++i) {
      // Short reads advance the cursor. Retry once at the original offset
      // before restoring steps/distance, never delivering a sample twice.
      if ((f.read(bytes,width)!=int(width) &&
          (!f.seek(i*width) || f.read(bytes,width)!=int(width))) ||
          !proto::decodePoint(bytes,width,p)) {
        f.close();
        return false;
      }
      visit(context,p);
    }
    f.close();
    if (!useRamPoints()) return aligned;
  }
  // With a pending append, read the prefix in one pass above, then only
  // the new RAM suffix. Without the card, readPoint rejects stale slots.
  const uint32_t first=g_sd ? g_sdPointCount : firstRamPoint();
  for (uint32_t i=first; i<g_ramPointCount; ++i) {
    proto::Point p{};
    if (readPoint(i,p)) visit(context,p);
  }
  return false;
}

marks::Status appendMark(proto::Mark& m) {
  if (!g_hike || !g_marks.ready) return marks::Status::Failed;
  m.id = g_marks.next();
  if (!m.id) return marks::Status::Limit;
  uint8_t rec[MARK_REC] = {};
  rec[0] = uint8_t(proto::encodeMark(m, rec + 1, MARK_REC - 1));
  if (!rec[0]) return marks::Status::Refused;
  if (g_ramMarks) memcpy(g_ramMarks + (g_marks.total % RAM_MARKS) * MARK_REC, rec, MARK_REC);
  const bool verified = g_sd && !g_marks.fault &&
    marks::appendRecord([](bool write) {
      // Some old hikes have no mark file until the first mark. Open an
      // existing file for the journal's normal pre-append size check.
      if (write && !g_marks.disk && !SD.exists(g_markBin)) {
        File create=SD.open(g_markBin,FILE_APPEND);
        if (!create) return File{};
        create.close();
      }
      return SD.open(g_markBin, write ? FILE_APPEND : FILE_READ);
    },
                        g_marks.disk, rec);
  const auto status = g_marks.commit(verified, g_ramMarks != nullptr);
  if (status != marks::Status::Stored) return status;

  // Binary MARK is authoritative. A failed human-readable copy must not
  // invite retries that duplicate the already verified binary record.
  char ts[24], line[marks::CSV_CAP];
  isoTime(m.time, ts, sizeof(ts));
  const size_t len = marks::csvLine(m, ts, line, sizeof(line));
  File c = SD.open(g_markCsv, FILE_APPEND);
  if (!c) return marks::Status::CsvWarning;
  size_t end;
  const bool copied = len && streamEnd(c,end) && end && c.write(reinterpret_cast<const uint8_t*>(line), len) == len;
  c.flush();
  c.close();
  return copied ? status : marks::Status::CsvWarning;
}

uint32_t markCount() { return g_marks.total; }

bool readMark(uint32_t i, proto::Mark& out) {
  if (i >= g_marks.total) return false;
  uint8_t rec[MARK_REC];
  bool read = false;
  if (g_sd && i < g_marks.disk) {
    File b = SD.open(g_markBin, FILE_READ);
    read = b && b.seek(i * MARK_REC) && b.read(rec, MARK_REC) == MARK_REC;
    b.close();
  }
  if (!read) {
    if (!g_ramMarks || i < g_marks.firstInRam(RAM_MARKS)) return false;
    memcpy(rec, g_ramMarks + (i % RAM_MARKS) * MARK_REC, MARK_REC);
  }
  return rec[0] < MARK_REC && proto::decodeMark(rec + 1, rec[0], out);
}

marks::Recent recentMarks(uint32_t hike) {
  if (!hike || hike != g_hike || !g_marks.ready || !g_marks.disk) return {};
  // Open the file once per visit to the return page, never per GPS frame.
  // Never navigate to an unconfirmed record from the RAM tail.
  if (!g_sd) return marks::recentDestinations(g_marks.disk, readMark);
  File f = SD.open(g_markBin, FILE_READ);
  marks::Recent result{};
  if (f && f.size() == g_marks.disk * MARK_REC) {
    result = marks::recentDestinations(g_marks.disk, [&](uint32_t i, proto::Mark& mark) {
      uint8_t rec[MARK_REC];
      return f.seek(i * MARK_REC) && f.read(rec, MARK_REC) == MARK_REC &&
          rec[0] < MARK_REC && proto::decodeMark(rec + 1, rec[0], mark);
    });
  }
  f.close();
  return result;
}

uint32_t firstMarkSince(uint32_t utc) {
  const uint32_t n = markCount();
  const uint32_t first = g_marks.firstInRam(RAM_MARKS);
  // A fallback sync may still deliver the RAM tail. Its snapshot is always
  // marked incomplete by verifyClosedCheckpoint / the SD fault latch.
  const uint32_t start = !g_sd || first > g_marks.disk ? first : 0;
  proto::Mark m;
  for (uint32_t i = start; i < n; ++i) {
    if (!readMark(i, m)) {
      if (first >= n || first <= i) return UINT32_MAX;
      g_marks.fault = true;
      i = first - 1;
      continue;
    }
    if (m.time >= utc) return i;
  }
  return n;
}

namespace {
bool shiftPoint(uint8_t* pkt, size_t width, int32_t d) {
  proto::Point p;
  if (!proto::decodePoint(pkt, width, p)) return false;
  p.time += (uint32_t)d;
  return proto::encodePoint(p, pkt, width, width == proto::POINT_ALT_SIZE) == width;
}

// Сдвиг времени в одной записи метки (rec — MARK_REC байт: [длина][пакет])
bool shiftMark(uint8_t* rec, size_t, int32_t d) {
  proto::Mark m;
  if (rec[0] > MARK_REC - 1 || !proto::decodeMark(rec + 1, rec[0], m)) return false;
  m.time += (uint32_t)d;
  rec[0] = static_cast<uint8_t>(proto::encodeMark(m, rec + 1, MARK_REC - 1));
  return true;
}

// Переписать записи [from, count) файла на SD через fix
bool shiftFile(const char* path, size_t recSize, uint32_t from, uint32_t count,
               bool (*fix)(uint8_t*, size_t, int32_t), int32_t d) {
  if (from >= count) return true;
  File f = SD.open(path, "r+");
  if (!f) return false;
  // Four POINTs or three MARKs fit in a bounded stack buffer. Verify each
  // block before changing the next. A successful write can still lose data.
  constexpr size_t capacity = 240;
  static_assert(MARK_REC <= capacity && proto::POINT_ALT_SIZE <= capacity);
  uint8_t buf[capacity], check[capacity];
  const size_t records = capacity / recSize;
  const uint64_t expected = uint64_t(count) * recSize;
  bool ok = records && expected <= UINT32_MAX && f.size() == expected;
  for (uint32_t i = from; ok && i < count; ) {
    const size_t n = count - i < records ? count - i : records;
    const size_t at = i * recSize, bytes = n * recSize;
    ok = f.seek(at) && f.read(buf, bytes) == bytes;
    for (size_t j = 0; ok && j < n; ++j) ok = fix(buf + j*recSize, recSize, d);
    // A read leaves the cursor just past this range.
    ok = ok && f.seek(at) && f.write(buf, bytes) == bytes;
    i += n;
    if (ok && i == count) {
      f.close();
      f = SD.open(path, FILE_READ);
      ok = f && f.size() == expected;
    }
    ok = ok && f.seek(at) && f.read(check, bytes) == bytes && !memcmp(buf, check, bytes);
  }
  f.close();
  return ok;
}
}  // namespace

void shiftTimes(uint32_t fromPoint, uint32_t fromMark, int32_t d) {
  const uint32_t first = firstRamPoint();
  for (uint32_t i = fromPoint > first ? fromPoint : first; i < g_ramPointCount; i++)
    shiftPoint(pointSlot(i), proto::POINT_ALT_SIZE, d);
  if (g_ramMarks) {
    uint32_t lo = g_marks.firstInRam(RAM_MARKS);
    for (uint32_t i = fromMark > lo ? fromMark : lo; i < g_marks.total; i++)
      shiftMark(g_ramMarks + (i % RAM_MARKS) * MARK_REC, MARK_REC, d);
  }
  if (!g_sd) return;
  // A partial correction cannot serve as sorted history for firstPointSince.
  // Leave the corrected RAM tail available for a non-authoritative sync.
  if (!shiftFile(g_trackBin, pointWidth(), fromPoint, g_sdPointCount, shiftPoint, d) ||
      !shiftFile(g_markBin, MARK_REC, fromMark, g_marks.disk, shiftMark, d)) g_sd = false;
}

void renameHike(uint32_t newStart) {
  char oldName[4][40];
  memcpy(oldName[0], g_trackCsv, 40);
  memcpy(oldName[1], g_trackBin, 40);
  memcpy(oldName[2], g_markCsv, 40);
  memcpy(oldName[3], g_markBin, 40);
  g_hike = newStart;
  fileNames(newStart);
  if (!g_sd) return;
  const char* newName[4] = {g_trackCsv, g_trackBin, g_markCsv, g_markBin};
  for (int i = 0; i < 4; i++) {
    if (SD.exists(oldName[i])) SD.rename(oldName[i], newName[i]);
  }
}

namespace {
const char zones[]="/blacklist.json";
const char workDir[]="/vbgzone";
const char* const owners[]={"/vbgzone/owner.a","/vbgzone/owner.b"};
const char ownerText[]="POLIMER zone workspace v1\n";
const char pendingZones[]="/vbgzone/write.tmp";
// A backup retains its original NVS interpretation across power loss.
const char* const priorZones[]={"/vbgzone/old1.tmp","/vbgzone/old2.tmp"};

enum class Owner { Missing, Prefix, Valid, Foreign };
Owner inspectOwner(const char* path) {
  File f=SD.open(path,FILE_READ);
  if (!f) return missing(path)?Owner::Missing:Owner::Foreign;
  uint8_t bytes[sizeof(ownerText)-1];
  const size_t size=f.size();
  const bool ok=!f.isDirectory() && size<=sizeof(bytes) &&
      (!size || (f.read(bytes,size)==size && !memcmp(bytes,ownerText,size)));
  f.close();
  if (!ok) return Owner::Foreign;
  return size==sizeof(bytes)?Owner::Valid:Owner::Prefix;
}

bool zoneWorkspace(bool create) {
  if (missing(workDir) && (!create || !SD.mkdir(workDir))) return false;
  File dir=SD.open(workDir,FILE_READ);
  const bool exists=dir && dir.isDirectory();
  dir.close();
  if (!exists) return false;
  const auto a=inspectOwner(owners[0]),b=inspectOwner(owners[1]);
  if (a==Owner::Foreign || b==Owner::Foreign) return false;
  if (a==Owner::Valid || b==Owner::Valid) return true;
  if (!create || !missing(pendingZones) || !missing(priorZones[0]) || !missing(priorZones[1])) return false;
  // A cut may leave an empty or partial tag. Never truncate even that file.
  const char* target=a==Owner::Missing?owners[0]:(b==Owner::Missing?owners[1]:nullptr);
  if (!target) return false;
  File f=SD.open(target,FILE_APPEND);
  if (!f) return false;
  const size_t n=sizeof(ownerText)-1;
  size_t end;
  const bool ok=streamEnd(f,end) && !end && f.write(reinterpret_cast<const uint8_t*>(ownerText),n)==n;
  f.flush();
  f.close();
  return ok && inspectOwner(target)==Owner::Valid;
}

enum class ZoneRead { Missing, Valid, Invalid, Failed };
ZoneRead readZones(const char* path,proto::BlEntry* out,uint8_t& n) {
  n=0;
  File f=SD.open(path,FILE_READ);
  if (!f) return missing(path)?ZoneRead::Missing:ZoneRead::Failed;
  const size_t size=f.size();
  if (f.isDirectory()) { f.close(); return ZoneRead::Failed; }
  // Firmware writes under 1 KiB even for 24 entries. Allow generous
  // whitespace but never allocate an arbitrary file found on a card.
  char* text=size<=8192 ? static_cast<char*>(malloc(size+1)):nullptr;
  const bool complete=text && (!size || f.read(reinterpret_cast<uint8_t*>(text),size)==size);
  f.close();
  if (!complete) { free(text); return ZoneRead::Failed; }
  text[size]=0;
  const bool valid=!memchr(text,0,size) && blacklistdefaults::parse(text,out,n);
  free(text);
  return valid?ZoneRead::Valid:ZoneRead::Invalid;
}

bool sameZones(const proto::BlEntry* a,uint8_t n,const proto::BlEntry* b,uint8_t m) {
  if (n!=m) return false;
  for (uint8_t i=0;i<n;++i)
    if (a[i].lat7!=b[i].lat7 || a[i].lon7!=b[i].lon7 || a[i].radiusM!=b[i].radiusM) return false;
  return true;
}

// A verified directory does not authorise truncating unrelated documents
// later placed under a work name. Backup files must still decode as zones.
// The candidate may end at any byte of the firmware's plain JSON output.
bool pendingIsWorkFile() {
  File f=SD.open(pendingZones,FILE_READ);
  if (!f) return missing(pendingZones);
  size_t left=f.size();
  bool ok=!f.isDirectory() && left<=1024;
  while (left && ok) {
    uint8_t bytes[64];
    const size_t n=left>sizeof(bytes)?sizeof(bytes):left;
    ok=f.read(bytes,n)==n;
    for (size_t i=0;ok && i<n;++i)
      ok=bytes[i] && strchr("0123456789-.[], \r\n",bytes[i]);
    left-=n;
  }
  f.close();
  return ok;
}

bool removeBackup(const char* path) {
  return missing(path) || SD.remove(path);
}
} // namespace

bool loadBlacklist(proto::BlEntry* out,uint8_t& n,bool& explicitRadii) {
  n=0;
  if (!g_sd) return false;
  const auto status=readZones(zones,out,n);
  if (status!=ZoneRead::Missing) return status==ZoneRead::Valid;
  if (!zoneWorkspace(false)) return false;
  const bool legacy=!missing(priorZones[0]), current=!missing(priorZones[1]);
  if (legacy==current) return false;
  explicitRadii=current;
  return readZones(priorZones[current],out,n)==ZoneRead::Valid;
}

ZoneStage stageBlacklist(const proto::BlEntry* in,uint8_t n,bool explicitRadii) {
  if (!g_sd || n>proto::MAX_BLACKLIST || (!in && n)) return ZoneStage::Failed;
  proto::BlEntry saved[proto::MAX_BLACKLIST];
  uint8_t count=0;
  const auto status=readZones(zones,saved,count);
  if (status==ZoneRead::Failed) return ZoneStage::Failed;
  if (status==ZoneRead::Valid && sameZones(saved,count,in,n)) return ZoneStage::Unchanged;
  if (!zoneWorkspace(true) || !pendingIsWorkFile()) return ZoneStage::Failed;
  for (const auto* path:priorZones) {
    const auto old=readZones(path,saved,count);
    if (old!=ZoneRead::Missing && old!=ZoneRead::Valid) return ZoneStage::Failed;
  }
  File f=SD.open(pendingZones,FILE_WRITE);
  if (!f) return ZoneStage::Failed;
  bool ok=f.print("[")==1;
  for (uint8_t i=0;ok && i<n;++i) {
    char line[56];
    const int len=snprintf(line,sizeof(line),"%s\n  [%.7f,%.7f,%u]",i?",":"",
        in[i].lat7/1e7,in[i].lon7/1e7,unsigned(in[i].radiusM));
    ok=len>0 && size_t(len)<sizeof(line) &&
       f.write(reinterpret_cast<const uint8_t*>(line),size_t(len))==size_t(len);
  }
  ok=ok && f.println("\n]")==4;
  f.flush();
  f.close();
  if (!ok || readZones(pendingZones,saved,count)!=ZoneRead::Valid || !sameZones(saved,count,in,n))
    return ZoneStage::Failed;
  if (status!=ZoneRead::Missing && (!removeBackup(priorZones[0]) || !removeBackup(priorZones[1]) ||
      !SD.rename(zones,priorZones[explicitRadii]))) return ZoneStage::Failed;
  return ZoneStage::Ready;
}

bool publishBlacklist(const proto::BlEntry* in,uint8_t n) {
  if (!zoneWorkspace(false) || !SD.rename(pendingZones,zones)) return false;
  proto::BlEntry saved[proto::MAX_BLACKLIST];
  uint8_t count=0;
  if (readZones(zones,saved,count)!=ZoneRead::Valid || !sameZones(saved,count,in,n)) return false;
  // A stale backup never supersedes a primary file.
  removeBackup(priorZones[0]);
  removeBackup(priorZones[1]);
  return true;
}

}  // namespace storage

namespace storage {
bool appendGpsDiagnostic(const uint8_t* data,size_t length) {
  if(!g_sd||!length||length>1200)return false;
  File f=SD.open("/logs/gnss-trace.bin",FILE_APPEND);
  size_t end;
  if(!streamEnd(f,end)||end>1024*1024-length){f.close();return false;}
  bool ok=f.write(data,length)==length;f.flush();f.close();return ok;
}
}
