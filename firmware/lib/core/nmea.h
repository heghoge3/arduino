// Разбор NMEA от ATGM336H: RMC, GGA, GSA, GSV.
// Свой парсер вместо TinyGPSPlus: нужен SNR по системам (GSV) для проверки подмены,
// и так весь разбор тестируется на ПК.
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace nmea {

enum System : uint8_t { SYS_GPS = 0, SYS_BDS = 1, SYS_GLO = 2, SYS_GAL = 3, SYS_UNKNOWN = 255 };

struct SatInfo {
  uint8_t system;
  uint8_t prn;
  uint8_t snr;  // 0 — не слышно
  bool used;
};

struct Fix {
  // Время UTC из RMC (дата + время)
  bool timeValid = false;
  uint32_t utc = 0;
  // Позиция
  bool valid = false;      // RMC статус A и качество GGA > 0
  double lat = 0, lon = 0;
  bool altValid = false;
  float altM = 0;
  uint8_t quality = 0;     // GGA: 0 нет, 1 GPS, 2 DGPS, 6 счисление
  uint8_t fixType = 1;     // GSA: 1 нет, 2 2D, 3 3D
  uint8_t satsUsed = 0;
  float hdop = 99.9f;
  float vdop = 99.9f;
  bool haveVdop = false;
  float speedKmh = 0;
  float courseDeg = 0;
};

constexpr size_t MAX_SATS = 32;
constexpr uint32_t FIX_LIFETIME_MS = 3000;

class Parser {
 public:
  // Подать очередной символ из UART. true — разобрано полное корректное предложение.
  bool feed(char c, uint32_t receivedMs=0);

  const Fix& fix() const { return fix_; }
  bool verticalQualityFresh(uint32_t nowMs) const;
  // Список спутников (из последних полных групп GSV по каждой системе)
  size_t satCount() const { return satCount_; }
  const SatInfo& sat(size_t i) const { return sats_[i]; }
  // LCD and phone use the last complete report from each fresh system.
  // Position quality checks continue to consume sat()/snrFresh().
  uint8_t satellitesInView(uint32_t nowMs) const;
  SatInfo visibleSatellite(size_t i,uint32_t nowMs) const;
  uint8_t systemsSeen() const { return systemsSeen_; }  // биты System

  // Счётчики для самопроверки
  uint32_t sentences() const { return sentences_; }
  uint32_t checksumErrors() const { return checksumErrors_; }
  // Уникальные измерения RMC. Повторы не продлевают срок действия позиции.
  uint32_t validFixes() const { return validFixes_; }
  uint32_t fixAgeMs(uint32_t nowMs) const {
    return fix_.valid ? nowMs - fixReceivedMs_ : UINT32_MAX;
  }

  // Разобрать готовую строку целиком (без \r\n). Для тестов и повторного использования.
  bool parseLine(const char* line, uint32_t receivedMs=0);
  bool qualityFresh(uint32_t nowMs) const;
  bool snrFresh(uint8_t system,uint32_t nowMs) const;
  uint32_t messageAge(uint8_t type,uint32_t nowMs) const {
    return type<4 && seen_[type] ? nowMs-stamps_[type] : UINT32_MAX;
  }

  // Полный сброс при запуске прибора.
  void reset();

  // Power cycling the receiver discards coordinates, quality and UART
  // state. Remember only the RMC time of day to reject a replayed fix.
  void resetForPowerCycle() {
    const uint32_t last=fixMsOfDay_;
    reset();
    fixMsOfDay_=last;
  }

 private:
  bool handle(char* body);
  void onRmc(char** f, int n);
  void onGga(char** f, int n);
  void onGsa(char** f, int n, uint8_t talkerSys);
  void onGsv(char** f, int n, uint8_t talkerSys);
  void rebuildSats();

  char buf_[100];
  size_t len_ = 0;
  bool inSentence_ = false;

  uint32_t rmcEpoch_=UINT32_MAX,ggaEpoch_=UINT32_MAX;
  double ggaLat_=0, ggaLon_=0;
  uint32_t fixMsOfDay_=UINT32_MAX,fixReceivedMs_=0;
  uint32_t receivedMs_=0, stamps_[4]{};
  bool seen_[4]{};
  uint32_t verticalQualityAt_ = 0;
  bool haveVerticalQuality_ = false;
  Fix fix_;
  uint32_t sentences_ = 0, checksumErrors_ = 0, validFixes_ = 0;
  uint8_t systemsSeen_ = 0;

  // Пока собирается очередная группа GSV, другим системам видна только последняя полная.
  struct SysSats {
    uint32_t gsaAt=0,gsvAt=0,groupAt=0;
    bool haveGsa=false,completeGsv=false;
    uint8_t nextGsv=0,totalGsv=0,inView=0,parsed=0;
    char signal=0;
    uint8_t pendingN=0,pendingPrn[16]{},pendingSnr[16]{};
    uint8_t n = 0;
    uint8_t prn[16];
    uint8_t snr[16];
    uint8_t usedPrn[16];
    uint8_t nUsed = 0;
  };
  SysSats sys_[4];
  SatInfo sats_[MAX_SATS];
  size_t satCount_ = 0;
};

// Timestamp the RMC that the once-per-second policy actually consumed. A new
// unprocessed sentence neither refreshes that position nor disqualifies it just
// because the hiker moved. An invalid RMC immediately suppresses positioning.
class FixWindow {
 public:
  void reset() { seen_ = false; }

  bool take(const Parser& parser, uint32_t nowMs) {
    const uint32_t age = parser.fixAgeMs(nowMs);
    seen_ = parser.fix().valid && age < FIX_LIFETIME_MS;
    if (seen_) received_ = nowMs - age;
    return seen_;
  }

  bool fresh(const Parser& parser, uint32_t nowMs) {
    if (!parser.fix().valid || nowMs - received_ >= FIX_LIFETIME_MS) reset();
    return seen_;
  }

 private:
  bool seen_ = false;
  uint32_t received_ = 0;
};

// Контрольная сумма NMEA: XOR всех символов между '$' и '*'
uint8_t checksum(const char* body, size_t len);

// Собрать команду «$<body>*CS\r\n» в out. Возвращает длину.
size_t buildCommand(const char* body, char* out, size_t cap);

// Unix-время из даты и времени UTC
uint32_t toUnix(int year, int month, int day, int hour, int minute, int second);

}  // namespace nmea
