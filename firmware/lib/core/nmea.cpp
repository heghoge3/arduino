#include "nmea.h"

#include <stdio.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>

namespace nmea {

namespace {

// UTC hhmmss[.sss...]. Never accept a numeric prefix of a damaged field.
uint32_t epoch(const char* t, uint32_t* msOfDay=nullptr) {
  for (unsigned i=0; i<6; ++i) if (t[i]<'0' || t[i]>'9') return UINT32_MAX;
  unsigned h=(t[0]-'0')*10+t[1]-'0',m=(t[2]-'0')*10+t[3]-'0',s=(t[4]-'0')*10+t[5]-'0';
  if (h>=24 || m>=60 || s>=60) return UINT32_MAX;
  const uint32_t seconds=h*3600+m*60+s;
  uint32_t millis=seconds*1000;
  if (t[6]) {
    if (t[6]!='.' || !t[7]) return UINT32_MAX;
    unsigned scale=100;
    for (const char* p=t+7; *p; ++p) {
      if (*p<'0' || *p>'9') return UINT32_MAX;
      millis+=(*p-'0')*scale;
      scale/=10;
    }
  }
  if (msOfDay) *msOfDay=millis;
  return seconds;
}

// One or two decimal digits. A cast of atoi("-1") would report 255 satellites.
uint8_t smallNumber(const char* text) {
  if (*text<'0' || *text>'9') return 0;
  if (!text[1]) return *text-'0';
  if (text[1]<'0' || text[1]>'9' || text[2]) return 0;
  return (*text-'0')*10+text[1]-'0';
}

bool decimal(const char* text, float& value, bool allowSign=false) {
  const char* p=text;
  if (allowSign && (*p=='-' || *p=='+')) ++p;
  if (*p<'0' || *p>'9') return false;
  while (*p>='0' && *p<='9') ++p;
  if (*p=='.') {
    ++p;
    if (*p<'0' || *p>'9') return false;
    while (*p>='0' && *p<='9') ++p;
  }
  if (*p) return false;
  const float number=strtof(text,nullptr);
  if (!isfinite(number)) return false;
  value=number;
  return true;
}

int hexVal(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  return -1;
}

// Разбить по запятым на месте. Возвращает число полей.
int split(char* s, char** fields, int maxFields) {
  int n = 0;
  fields[n++] = s;
  for (char* p = s; *p && n < maxFields; p++) {
    if (*p == ',') {
      *p = 0;
      fields[n++] = p + 1;
    }
  }
  return n;
}

// ddmm.mmmm + полушарие → градусы
bool parseCoord(const char* v, const char* hemi, int degDigits, double& out) {
  if (!v[0] || !hemi[0] || hemi[1]) return false;
  const size_t l = strlen(v);
  const size_t point = size_t(degDigits) + 2;
  if (l < point) return false;
  // NMEA degrees and exactly two minute digits, with optional decimals.
  // strtod alone would also accept signs, spaces and exponent notation.
  for (size_t i = 0; i < l; ++i) {
    if (i == point) {
      if (v[i] != '.' || i + 1 == l) return false;
    } else if (v[i] < '0' || v[i] > '9') return false;
  }
  char deg[4] = {0};
  memcpy(deg, v, degDigits);
  char* end=nullptr;double minutes=strtod(v+degDigits,&end);
  if(!end||*end||!isfinite(minutes)||minutes<0||minutes>=60)return false;
  bool latitude=degDigits==2;
  if(latitude?(hemi[0]!='N'&&hemi[0]!='S'):(hemi[0]!='E'&&hemi[0]!='W'))return false;
  const int degrees=atoi(deg), limit=latitude?90:180;
  // Check before rounding a tiny fraction of a minute into the limit.
  if (degrees>limit || (degrees==limit && minutes>0)) return false;
  double d=degrees+minutes/60;
  if (hemi[0] == 'S' || hemi[0] == 'W') d = -d;
  out = d;
  return true;
}

uint8_t talkerSystem(const char* talker) {
  if (!strncmp(talker, "GP", 2)) return SYS_GPS;
  if (!strncmp(talker, "BD", 2) || !strncmp(talker, "GB", 2)) return SYS_BDS;
  if (!strncmp(talker, "GL", 2)) return SYS_GLO;
  if (!strncmp(talker, "GA", 2)) return SYS_GAL;
  return SYS_UNKNOWN;  // GN — смешанное
}

// Satellite fields have at most three decimal digits. Never wrap into a
// different PRN or interpret the numeric prefix of a damaged field.
int satNumber(const char* field) {
  if (!*field) return -1;
  int value=0;
  for (int i=0; field[i]; ++i) {
    if (i>=3 || field[i]<'0' || field[i]>'9') return -1;
    value=value*10+field[i]-'0';
  }
  return value;
}

// Идентификатор системы в GSA (NMEA 4.10+): 1 GPS, 2 ГЛОНАСС, 3 Galileo, 4 BeiDou
uint8_t gsaSystemId(int id) {
  switch (id) {
    case 1: return SYS_GPS;
    case 2: return SYS_GLO;
    case 3: return SYS_GAL;
    case 4: return SYS_BDS;
    default: return SYS_UNKNOWN;
  }
}

}  // namespace

uint8_t checksum(const char* body, size_t len) {
  uint8_t cs = 0;
  for (size_t i = 0; i < len; i++) cs ^= static_cast<uint8_t>(body[i]);
  return cs;
}

size_t buildCommand(const char* body, char* out, size_t cap) {
  int n = snprintf(out, cap, "$%s*%02X\r\n", body, checksum(body, strlen(body)));
  return (n > 0 && (size_t)n < cap) ? (size_t)n : 0;
}

uint32_t toUnix(int y, int m, int d, int hh, int mm, int ss) {
  // Дни от 1970-01-01 (алгоритм Хиннанта days_from_civil)
  y -= m <= 2;
  const int era = (y >= 0 ? y : y - 399) / 400;
  const unsigned yoe = static_cast<unsigned>(y - era * 400);
  const unsigned doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
  const unsigned doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
  const long days = era * 146097L + static_cast<long>(doe) - 719468L;
  // On ESP32 long is signed 32-bit. Use unsigned seconds beyond January 2038.
  return static_cast<uint32_t>(days) * 86400U + hh * 3600U + mm * 60U + ss;
}

void Parser::reset() {
  fix_ = Fix();
  haveVerticalQuality_ = false;
  rmcEpoch_=ggaEpoch_=fixMsOfDay_=UINT32_MAX;
  ggaLat_=ggaLon_=0;
  for(unsigned i=0;i<4;i++){stamps_[i]=0;seen_[i]=false;}
  validFixes_ = 0;
  for (auto& s : sys_) s = SysSats();
  satCount_ = 0;
  len_ = 0;
  inSentence_ = false;
}

bool Parser::feed(char c,uint32_t receivedMs) {
  receivedMs_=receivedMs;
  if (c == '$') {
    inSentence_ = true;
    len_ = 0;
    return false;
  }
  if (!inSentence_) return false;
  if (c == '\r' || c == '\n') {
    inSentence_ = false;
    buf_[len_] = 0;
    return handle(buf_);
  }
  if (len_ >= sizeof(buf_) - 1) {  // слишком длинное — мусор
    inSentence_ = false;
    return false;
  }
  buf_[len_++] = c;
  return false;
}

bool Parser::parseLine(const char* line,uint32_t receivedMs) {
  receivedMs_=receivedMs;
  if (line[0] == '$') line++;
  strncpy(buf_, line, sizeof(buf_) - 1);
  buf_[sizeof(buf_) - 1] = 0;
  // Отрезать \r\n, если есть
  for (char* p = buf_; *p; p++) {
    if (*p == '\r' || *p == '\n') { *p = 0; break; }
  }
  return handle(buf_);
}

bool Parser::handle(char* body) {
  char* star = strchr(body, '*');
  if (!star || strlen(star) < 3) return false;
  int h = hexVal(star[1]), l = hexVal(star[2]);
  if (h < 0 || l < 0) return false;
  if (checksum(body, star - body) != ((h << 4) | l)) {
    checksumErrors_++;
    return false;
  }
  *star = 0;
  if (strlen(body) < 5) return false;

  char* f[24];
  int n = split(body, f, 24);
  if (!n || strlen(f[0]) != 5) return false;
  const char* type = f[0] + 2;
  uint8_t sys = talkerSystem(f[0]);
  if (sys != SYS_UNKNOWN) systemsSeen_ |= 1 << sys;

  if (!strcmp(type, "RMC")) onRmc(f, n);
  else if (!strcmp(type, "GGA")) onGga(f, n);
  else if (!strcmp(type, "GSA")) onGsa(f, n, sys);
  else if (!strcmp(type, "GSV")) onGsv(f, n, sys);
  else return false;
  const char* types[]={"RMC","GGA","GSA","GSV"};
  for(unsigned i=0;i<4;i++)if(!strcmp(type,types[i])){stamps_[i]=receivedMs_;seen_[i]=true;}
  sentences_++;
  return true;
}

void Parser::onRmc(char** f, int n) {
  // $GNRMC,hhmmss.ss,A,llll.ll,N,yyyyy.yy,E,speed,course,ddmmyy,...
  if (n<10) {
    rmcEpoch_=UINT32_MAX;
    fix_.timeValid=fix_.valid=false;
    return;
  }
  uint32_t msOfDay=UINT32_MAX;
  const uint32_t seconds=epoch(f[1],&msOfDay);
  const char* date=f[9];
  bool timeValid=false;
  uint32_t utc=0;
  if (seconds!=UINT32_MAX && strlen(date)==6 && strspn(date,"0123456789")==6) {
    auto two=[](const char* p) { return (p[0]-'0')*10+p[1]-'0'; };
    const int year=2000+two(date+4), month=two(date+2), day=two(date);
    static const uint8_t days[]={31,28,31,30,31,30,31,31,30,31,30,31};
    if (year>=2024 && month>=1 && month<=12 && day>=1 &&
        day<=days[month-1]+(month==2 && year%4==0)) {
      utc=toUnix(year,month,day,0,0,0)+seconds;
      timeValid=true;
    }
  }

  // RMC mode is optional on older receivers. Estimated, manual, simulated
  // and invalid coordinates are not measured positions, even with status A.
  const bool satellite = n<=12 || !f[12][0] ||
      (!f[12][1] && strchr("ADPRF",f[12][0]));
  double lat, lon;
  const bool valid=seconds!=UINT32_MAX && !strcmp(f[2],"A") && satellite &&
      parseCoord(f[3],f[4],2,lat) && parseCoord(f[5],f[6],3,lon);
  if (valid && fixMsOfDay_!=UINT32_MAX) {
    // Drop a duplicate or a slightly delayed previous fix, including near
    // midnight. Do not lock out a real clock correction indefinitely.
    const uint32_t behind=(fixMsOfDay_+86400000U-msOfDay)%86400000U;
    if (behind<FIX_LIFETIME_MS) {
      if (!timeValid) fix_.timeValid=false;
      return;
    }
  }
  rmcEpoch_=seconds;
  fix_.timeValid=timeValid;
  fix_.utc=utc;
  fix_.valid=valid;
  if (!valid) return;
  fixMsOfDay_=msOfDay;
  fixReceivedMs_=receivedMs_;
  fix_.lat=lat;
  fix_.lon=lon;
  validFixes_++;
  float speed;
  fix_.speedKmh=decimal(f[7],speed) ? speed*1.852f : 0;
  if (!isfinite(fix_.speedKmh) || fix_.speedKmh>6553) fix_.speedKmh=0;
  if (!decimal(f[8],fix_.courseDeg) || fix_.courseDeg>=360) fix_.courseDeg=0;
}

void Parser::onGga(char** f, int n) {
  // $GNGGA,hhmmss.ss,lat,N,lon,E,quality,numSV,hdop,alt,M,...
  ggaEpoch_=UINT32_MAX;
  fix_.quality=fix_.satsUsed=0;
  fix_.hdop=99.9f;
  fix_.altValid=false;
  if (n < 10) return;
  ggaEpoch_=epoch(f[1]);
  fix_.quality=smallNumber(f[6]);
  fix_.satsUsed=smallNumber(f[7]);
  decimal(f[8],fix_.hdop);
  // 6 = dead reckoning, 7 = manual input, 8 = simulation.
  if (fix_.quality==0 || fix_.quality>5) {
    fix_.valid=false;
    return;
  }
  if (!parseCoord(f[2],f[3],2,ggaLat_) || !parseCoord(f[4],f[5],3,ggaLon_)) {
    ggaEpoch_=UINT32_MAX;
    return;
  }
  fix_.altValid=n>=11 && !strcmp(f[10],"M") && decimal(f[9],fix_.altM,true);
}

void Parser::onGsa(char** f, int n, uint8_t talkerSys) {
  // $xxGSA,mode,fixType,prn×12,pdop,hdop,vdop[,systemId]
  haveVerticalQuality_ = false;
  if (n < 18) return;
  fix_.fixType = smallNumber(f[2]);
  haveVerticalQuality_ = fix_.fixType >= 1 && fix_.fixType <= 3;
  verticalQualityAt_ = receivedMs_;
  fix_.haveVdop = f[17][0] != 0;
  fix_.vdop=99.9f;
  if (fix_.haveVdop) decimal(f[17],fix_.vdop);
  uint8_t sys = talkerSys;
  if (n >= 19 && f[18][0]) sys = gsaSystemId(satNumber(f[18]));
  if (sys == SYS_UNKNOWN) return;  // GN без id системы — не знаем, к какой относится
  SysSats& s = sys_[sys];
  s.gsaAt=receivedMs_;s.haveGsa=true;
  s.nUsed = 0;
  for (int i = 3; i < 15 && s.nUsed < 16; i++) {
    const int prn=satNumber(f[i]);
    if (prn>0 && prn<=UINT8_MAX) s.usedPrn[s.nUsed++]=uint8_t(prn);
  }
  rebuildSats();
}

bool Parser::verticalQualityFresh(uint32_t nowMs) const {
  return haveVerticalQuality_ && nowMs - verticalQualityAt_ <= 3000;
}

void Parser::onGsv(char** f, int n, uint8_t talkerSys) {
  // $xxGSV,total,num,inView,(prn,elev,az,snr)×до 4[,signalId]
  if (talkerSys == SYS_UNKNOWN) return;
  SysSats& s = sys_[talkerSys];
  s.completeGsv=false;
  const uint8_t expected=s.nextGsv;
  s.nextGsv=0; // Any rejected fragment invalidates the pending group.
  if (n<4 || n>21 || (n%4!=0 && n%4!=1)) return;
  const int total=satNumber(f[1]), num=satNumber(f[2]), inView=satNumber(f[3]);
  if (total<1 || total>16 || num<1 || num>total || inView<0 || inView>total*4) return;
  const char* signal=n%4 ? f[n-1] : "";
  if (signal[0] && (signal[1] || hexVal(signal[0])<0)) return;
  if (num==1) {
    s.totalGsv=total;
    s.signal=signal[0];
    s.inView=inView;
    s.groupAt=receivedMs_;
    s.pendingN=s.parsed=0;
  } else if (num!=expected || total!=s.totalGsv || inView!=s.inView ||
             signal[0]!=s.signal || receivedMs_-s.groupAt>3000) return;

  for (int i=4; i+3<n; i+=4) {
    // Some receivers pad the last sentence with empty satellite slots.
    if (!f[i][0] && !f[i+1][0] && !f[i+2][0] && !f[i+3][0]) continue;
    const int prn=satNumber(f[i]);
    const int snr=f[i+3][0] ? satNumber(f[i+3]) : 0;
    if (prn<1 || snr<0 || snr>99 || ++s.parsed>s.inView) return;
    if (prn>UINT8_MAX || s.pendingN>=16) continue; // Outside the wire representation.
    for (uint8_t j=0; j<s.pendingN; ++j) if (s.pendingPrn[j]==prn) return;
    s.pendingPrn[s.pendingN]=uint8_t(prn);
    s.pendingSnr[s.pendingN++]=uint8_t(snr);
  }
  if (num!=total) {
    s.nextGsv=num+1;
    return;
  }
  if (s.parsed!=s.inView) return;
  s.n=s.pendingN;
  memcpy(s.prn,s.pendingPrn,s.n);
  memcpy(s.snr,s.pendingSnr,s.n);
  s.completeGsv=true;
  s.gsvAt=receivedMs_;
  rebuildSats();
}

bool Parser::qualityFresh(uint32_t nowMs) const {
  if(fixAgeMs(nowMs)>=FIX_LIFETIME_MS||messageAge(1,nowMs)>2500||
     rmcEpoch_==UINT32_MAX||ggaEpoch_==UINT32_MAX||fix_.quality==0||fix_.quality>5)return false;
  uint32_t delta=rmcEpoch_>ggaEpoch_?rmcEpoch_-ggaEpoch_:ggaEpoch_-rmcEpoch_;
  if (delta>1 && delta!=86399) return false; // Either order, including midnight.

  // A matching timestamp cannot assign quality to a remote RMC. Adjacent
  // whole seconds span less than 2 s including fractions. Allow the same
  // transport margin as policy 2. Most pairs need no trigonometry.
  constexpr double maxM=200+2*55, radiusM=6371000, radians=M_PI/180;
  const double dLat=(fix_.lat-ggaLat_)*radians;
  const double dLon=(fix_.lon-ggaLon_)*radians;
  if ((fabs(dLat)+fabs(dLon))*radiusM<=maxM) return true;
  if (fabs(dLat)*radiusM>maxM) return false;
  // Haversine without the inverse, also valid near the poles and 180°.
  const double lat=sin(dLat/2), lon=sin(dLon/2), limit=sin(maxM/(2*radiusM));
  return lat*lat+cos(fix_.lat*radians)*cos(ggaLat_*radians)*lon*lon<=limit*limit;
}
bool Parser::snrFresh(uint8_t system,uint32_t nowMs) const {
  if(system>=4)return false;
  const auto& s=sys_[system];
  return s.haveGsa&&s.completeGsv&&nowMs-s.gsaAt<=3000&&nowMs-s.gsvAt<=10000;
}

uint8_t Parser::satellitesInView(uint32_t nowMs) const {
  uint8_t count=0;
  for (const auto& s:sys_) if (nowMs-s.gsvAt<=10000) count+=s.n;
  return count;
}

SatInfo Parser::visibleSatellite(size_t i,uint32_t nowMs) const {
  // A new fragment changes pendingN, never the committed n/gsvAt pair.
  // Reading per system also keeps a stale group from hiding a later one.
  for (uint8_t sys=0; sys<4; ++sys) {
    const auto& s=sys_[sys];
    if (nowMs-s.gsvAt>10000) continue;
    if (i>=s.n) { i-=s.n; continue; }
    bool used=false;
    if (s.haveGsa && nowMs-s.gsaAt<=3000) {
      for (uint8_t j=0; j<s.nUsed; ++j) {
        if (s.usedPrn[j]==s.prn[i]) { used=true; break; }
      }
    }
    return SatInfo{sys,s.prn[i],s.snr[i],used};
  }
  return {};
}

void Parser::rebuildSats() {
  satCount_ = 0;
  for (uint8_t sys = 0; sys < 4; sys++) {
    const SysSats& s = sys_[sys];
    for (uint8_t i = 0; i < s.n && satCount_ < MAX_SATS; i++) {
      bool used = false;
      for (uint8_t j = 0; j < s.nUsed; j++) {
        if (s.usedPrn[j] == s.prn[i]) { used = true; break; }
      }
      sats_[satCount_++] = SatInfo{sys, s.prn[i], s.snr[i], used};
    }
  }
}

}  // namespace nmea
