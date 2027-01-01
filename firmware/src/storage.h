// Хранилище на SD (ТЗ, раздел 5):
//   /tracks/YYYYMMDD_HHMMSS.csv — трек для человека и ПК (колонки по ТЗ)
//   /tracks/YYYYMMDD_HHMMSS.elev — POINT с высотой (60 байт), .bin — прежние POINT (51 байт)
//   /marks/YYYYMMDD_HHMMSS.csv и .bin — метки (в .bin записи по 80 байт)
//   /blacklist.json — чёрный список подмены
// Нет SD или она сломалась — записи держатся в PSRAM, чтобы телефон всё равно мог их забрать.
#pragma once
#include <stdint.h>

#include "proto.h"
#include "camp_csv.h"
#include "hike_marks.h"
#include "mark_destination.h"
#include "hike_state.h"

namespace storage {

bool begin();
bool sdOk();
// Background volume reads also update this flag. No I/O, no effect on mount or writes.
bool capacityReadFailed();
bool readCapacityMb(uint32_t& totalMb, uint32_t& freeMb);
uint32_t freeMb();
bool readFreeMb(uint32_t& mb);

// Открыть (или продолжить) поход с этим временем старта
void openHike(uint32_t hikeStart);
// Only the RTC queue head that attempted an SD write before planned sleep.
enum class CampReplay { None, Saved, Blocked };
void retainCampHead(const uint8_t* head);
CampReplay restoreCampHead(const uint8_t* head);
// Finish only an interrupted write before its original bytes change.
CampReplay finishCampHeadBeforeShift(const uint8_t* head, const CsvExtra& extra);
struct VolatileTail { uint32_t points, marks; };
// Unconfirmed binary records outside the retained camp queue. No card I/O.
VolatileTail volatileTail(const uint8_t* head);
uint32_t hikeStart();
bool altitudeTrack();
// On failure stage points to a static label for the SD log.
bool prepareHike(uint32_t id, const char** stage=nullptr);
// Read back closed binary files after draining buffers. Does not prove SD power-loss durability.
bool verifyClosedCheckpoint();
bool readCompletion(uint32_t id, void* data, size_t size);
bool saveCompletion(uint32_t id, const void* data, size_t size);
// Архив v1. Чтение не меняет открытый поход или его буферы.
struct ArchiveEntry {
  uint32_t id=0, endedAt=0, revision=0, pointCount=0, markCount=0;
  uint8_t state=0, lowSpace=0;
  bool altitude=false;  // Только для чтения SD. Не передавать на провод.
};
ArchiveEntry nextArchive(uint32_t after, const hike::State& current);
bool archiveInfo(uint32_t id, const hike::State& current, ArchiveEntry& out);
size_t archiveRead(const ArchiveEntry& entry, uint32_t index, uint8_t* out, size_t cap);
bool verifyArchive(uint32_t id, uint32_t revision, const hike::State& current);
bool deleteArchive(uint32_t id, uint32_t revision);
inline uint8_t spacePressure(uint32_t mb) { return mb<100 ? 2 : mb<=200 ? 1 : 0; }
uint8_t archivePressure();
bool ensureArchiveReserve();
// Удаление только неоткрытого похода; отсутствие файлов считается успешным повтором удаления.
bool deleteHike(uint32_t hike);
// Часы переставили на d секунд: сдвинуть время у точек и меток с номеров fromPoint/fromMark
// (записаны по неверным часам) в памяти и в .bin на SD. CSV не трогаем — он для ПК, правка дорогая
void shiftTimes(uint32_t fromPoint, uint32_t fromMark, int32_t d);
// Поход начат по неверным часам: перенести начало (и имена файлов на SD) на newStart
void renameHike(uint32_t newStart);

// false — запись на SD не удалась (тревога «ошибка SD»); в PSRAM запись есть в любом случае
// On failure a camp flush may discard the item only after a binary read-back.
// A failed point still in the camp queue may be retried. Other errors
// (including a lost sample or CSV row) must survive all later successes.
class WriteFault {
  enum class State : uint8_t { Clean, Pending, Latched };
  State state_ = State::Clean;
 public:
  operator bool() const { return state_ != State::Clean; }
  WriteFault& operator=(bool failed) {
    state_ = failed ? State::Latched : State::Clean;
    return *this;
  }
  bool pending() const { return state_ == State::Pending; }
  void interrupted() {
    if (state_ == State::Clean) state_ = State::Pending;
  }
};

// Save one camp queue in order. Return the number of committed head rows.
// A CSV-only error flags the session but never repeats a verified binary point.
uint8_t appendCamp(const uint8_t (*packets)[proto::POINT_ALT_SIZE], const CsvExtra* extra,
                   uint8_t count, WriteFault& error);
bool appendPoint(const proto::Point& p, const CsvExtra& extra, bool* verifiedOnError=nullptr);
// Outside the RTC camp queue, retry an interrupted binary append exactly once.
bool appendImmediatePoint(const proto::Point& p, const CsvExtra& extra);
// A manual point is published only on binary SD readback. A refused write
// leaves the old prefix intact. An uncertain tail must block further appends.
enum class StartWrite { Stored, CsvWarning, Refused, Uncertain };
StartWrite appendStartPoint(const proto::Point& p,const CsvExtra& extra);
uint32_t pointCount();
bool readPoint(uint32_t index, proto::Point& out);
// firstPointSince / firstMarkSince: UINT32_MAX означает ошибку чтения.
uint32_t firstPointSince(uint32_t utc);
uint32_t lastPointTime();
// A false result means the visitor saw only a prefix or the volatile tail.
bool visitPoints(void (*visit)(void*,const proto::Point&), void* context);
template<class Visitor>
bool forEachPoint(Visitor visit) {
  return visitPoints([](void* context,const proto::Point& p) {
    (*static_cast<Visitor*>(context))(p);
  }, &visit);
}

// Assigns an ID only within a known history. Volatile is available for sync, never ACK_OK.
marks::Status appendMark(proto::Mark& m);
uint32_t markCount();
marks::Recent recentMarks(uint32_t hike);
bool readMark(uint32_t index, proto::Mark& out);
uint32_t firstMarkSince(uint32_t utc);

// Single-threaded BLE command. Validate the candidate before changing blV2,
// then publish only after confirming the corresponding NVS value.
enum class ZoneStage { Failed, Unchanged, Ready };
bool loadBlacklist(proto::BlEntry* out,uint8_t& n,bool& explicitRadii);
ZoneStage stageBlacklist(const proto::BlEntry* in,uint8_t n,bool explicitRadii);
bool publishBlacklist(const proto::BlEntry* in,uint8_t n);

}  // namespace storage

namespace storage { bool appendGpsDiagnostic(const uint8_t* data,size_t length); }
