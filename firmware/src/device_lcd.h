#pragma once

#include <U8g2lib.h>
#include <math.h>
#include <stdio.h>
#include <initializer_list>
#include "app.h"
#include "battery_time.h"
#include "clock.h"
#include "coordinate_dms.h"
#include "config.h"
#include "gps.h"
#include "hike_menu.h"
#include "hike_marks.h"
#include "lcd_widgets.h"
#include "kilometer_hint.h"
#include "local_sunset.h"
#include "next_morning.h"
#include "navigation_lcd.h"
#include "radio.h"

namespace panel {
using hike::Page;
using namespace lcd;

inline const char* label(Page p) {
  switch (p) {
    case Page::Home: return "Домой";
    case Page::List: return "Назад в меню";
    case Page::Hike: return "Поход";
    case Page::Mark: return "Поставить метку";
    case Page::Path: return "Путь и трек";
    case Page::Track: return "Трек";
    case Page::Target: return "К цели";
    case Page::Return: return "К началу";
    case Page::MarkRoute: return "К метке";
    case Page::Compass: return "Компас";
    case Page::Weather: return "Погода";
    case Page::Altitude: return "Высота";
    case Page::Sunset: return "Закат";
    case Page::Sunrise: return "Восход";
    case Page::Gps: return "GPS";
    case Page::Coordinates: return "Координаты";
    case Page::DegreePosition: return "Градусы";
    case Page::MinutePosition: return "Минуты";
    case Page::Battery: return "Питание";
    case Page::Phone: return "Телефон";
    case Page::Checks: return "Проверка";
    case Page::Motion: return "Тест движения";
    case Page::Settings: return "Настройки";
    case Page::Start: return "Начать поход";
    case Page::Finish: return "Завершить поход";
    case Page::Resume: return "Продолжить поход";
    case Page::Pause: return P.recording ? "Пауза замеров" : "Снять с паузы";
    case Page::Pair: return "Сопряжение";
    case Page::Power: return "Выключение";
    case Page::PowerKeep: return "Выключить";
    case Page::PowerEnd: return "Завершить и выкл.";
    default: return "Дальше";
  }
}

inline const char* status() {
  switch (H.phase) {
    case hike::IDLE: return "Готов к походу";
    case hike::ACTIVE: return P.recording ? "Идёт запись" : "Пауза замеров";
    case hike::RECOVERY: return "Поход прерван";
    case hike::ENDED: return "Поход завершён";
    default: return "Ошибка хранения";
  }
}

inline void localTime(uint32_t utc, char* s, size_t size) {
  if (!clockx::trusted() || !utc) { snprintf(s,size,"--:--"); return; }
  const int t = (int(utc%86400) + S.tzMin*60 + 86400)%86400;
  snprintf(s,size,"%02d:%02d",t/3600,t/60%60);
}

inline void head(U8G2& d, const char* title, const char* extra=nullptr) {
  normal(d);
  d.drawUTF8(0,9,title);
  char t[10];
  localTime(N.now,t,sizeof(t));
  small(d);
  right(d,8,extra ? extra : t);
  d.drawHLine(0,12,128);
}

// Ten-pixel line icons. Draw with the current ink, also on the inverted row.
inline void icon(U8G2& d, int x, int y, Page p) {
  switch (p) {
    case Page::Hike: case Page::Finish: case Page::PowerEnd:
      d.drawVLine(x+1,y,10); d.drawBox(x+2,y,5,5); d.drawBox(x+7,y+1,3,5); break;
    case Page::Home:
      d.drawLine(x,y+5,x+5,y); d.drawLine(x+5,y,x+10,y+5);
      d.drawFrame(x+2,y+5,7,5); d.drawVLine(x+5,y+7,3); break;
    case Page::Mark:
      d.drawCircle(x+5,y+3,3); d.drawPixel(x+5,y+3);
      d.drawTriangle(x+2,y+5,x+8,y+5,x+5,y+10); break;
    case Page::Path:
      d.drawCircle(x+2,y+7,2); d.drawCircle(x+8,y+2,2);
      d.drawHLine(x+4,y+7,5); d.drawVLine(x+8,y+4,4); break;
    case Page::Compass:
      d.drawCircle(x+5,y+5,4); d.drawLine(x+2,y+8,x+8,y+2);
      d.drawTriangle(x+4,y+4,x+8,y+2,x+6,y+6); break;
    case Page::Weather:
      d.drawCircle(x+5,y+5,3); d.drawPixel(x,y+5); d.drawPixel(x+10,y+5);
      d.drawPixel(x+5,y); d.drawPixel(x+5,y+10);
      for (int i : {1,9}) for (int j : {1,9}) d.drawPixel(x+i,y+j);
      break;
    case Page::Gps:
      d.drawCircle(x+5,y+5,3); d.drawHLine(x,y+5,4); d.drawHLine(x+7,y+5,4);
      d.drawVLine(x+5,y,4); d.drawVLine(x+5,y+7,4); break;
    case Page::Battery:
      d.drawFrame(x,y+2,10,7); d.drawVLine(x+10,y+4,3); d.drawBox(x+2,y+4,4,3); break;
    case Page::Phone:
      d.drawRFrame(x+2,y,7,11,2); d.drawHLine(x+4,y+8,3); break;
    case Page::Settings:
      for (int j=0;j<3;++j) {
        d.drawHLine(x,y+1+4*j,11);
        d.drawBox(x+(j==1 ? 6 : 2),y+4*j,3,3);
      }
      break;
    case Page::Motion: case Page::Checks:
      d.drawLine(x,y+5,x+3,y+8); d.drawLine(x+3,y+8,x+10,y+1); break;
    case Page::List:
      d.drawHLine(x,y+5,10); d.drawLine(x,y+5,x+4,y+1); d.drawLine(x,y+5,x+4,y+9); break;
    case Page::Pause:
      if (P.recording) { d.drawBox(x+1,y+1,3,9); d.drawBox(x+7,y+1,3,9); break; }
      // fall through
    case Page::Start: case Page::Resume: d.drawTriangle(x+2,y+1,x+2,y+9,x+9,y+5); break;
    default: d.drawCircle(x+5,y+5,4); d.drawVLine(x+5,y,6); break;
  }
}

inline void list(U8G2& d, const hike::Menu& m) {
  const auto phase=static_cast<hike::Phase>(H.phase);
  const int count=m.count(phase);
  small(d);
  if (m.page==Page::List) {
    d.drawUTF8(0,8,"МЕНЮ");
    triangle(d,58,2,true);
    right(d,8,"1,5 с домой");
  } else if (m.page==Page::Hike) d.drawUTF8(0,8,status());
  else d.drawUTF8(0,8,"ВЫКЛЮЧЕНИЕ");
  char pos[10];
  if (m.page!=Page::List) {
    snprintf(pos,sizeof(pos),"%d/%d",m.selected+1,count);
    right(d,8,pos);
  }
  const int top = count<=3 || !m.selected ? 0 :
      (m.selected==count-1 ? count-3 : m.selected-1);
  normal(d);
  for (int i=0; i<3 && i<count; ++i) {
    const auto p = m.item(i+top,phase);
    const int y=11+13*i;
    const bool focus=i+top==m.selected;
    if (focus) { d.drawRBox(0,y,123,13,2); d.setDrawColor(0); }
    icon(d,3,y+1,p);
    d.drawUTF8(18,y+10,label(p));
    if (focus) {
      d.drawLine(116,y+3,119,y+6); d.drawLine(119,y+6,116,y+9);
      d.setDrawColor(1);
    }
  }
  if (count>3) {
    d.drawVLine(126,11,38);
    d.drawBox(125,11+30*m.selected/(count-1),3,8);
  }
  footer(d,m.page==Page::List ? "Открыть" : "Выбрать","Вниз");
}

inline void confirm(U8G2& d, Page p, uint32_t heldMs) {
  static_assert(BTN_LONG_MS==1500,"Update the hold hint to match BTN_LONG_MS");
  const bool pairing=p==Page::Pair;
  head(d,pairing ? "ТЕЛЕФОН" : p==Page::PowerKeep || p==Page::PowerEnd ? "ПИТАНИЕ" : "ПОХОД");
  normal(d);
  center(d,25,p==Page::Mark ? "Поставить метку?" : pairing ? "Новый телефон?" : p==Page::Finish ? "Завершить поход?" :
        p==Page::Resume ? "Продолжить поход?" : p==Page::Start ? "Начать поход?" :
        p==Page::PowerEnd ? "Завершить и выкл.?" : "Выключить прибор?");
  small(d);
  center(d,36,p==Page::Mark ? "Без GPS останется время" : pairing ? "Доступ на 2 минуты" : p==Page::Finish || p==Page::PowerEnd ?
         "Запись завершится" : p==Page::PowerKeep ? "Сохранить и выключить" :
         p==Page::Resume ? "Сохранится тот же поход" : "Новая запись на SD");
  d.drawFrame(2,40,124,7);
  const unsigned w = heldMs>=BTN_LONG_MS ? 120 : 120*heldMs/BTN_LONG_MS;
  if (w) d.drawBox(4,42,w,3);
  footer(d,"Отмена","Держи 1,5 с");
}

inline void markResult(U8G2& d, marks::Result result) {
  using marks::Status;
  head(d, "МЕТКА");
  if (result.stored()) {
    char text[32];
    snprintf(text, sizeof(text), "На SD  #%u", unsigned(result.id));
    normal(d); center(d, 27, text);
    small(d); center(d, 38, result.located ? "Есть координаты GPS" : "Без координат GPS");
    if (result.status == Status::CsvWarning) center(d, 47, "Ошибка копии CSV");
  } else {
    normal(d);
    center(d, 27, result.status == Status::Volatile ? "Только в памяти" :
                  result.status == Status::Limit ? "Лимит 65535 меток" :
                  result.status == Status::Failed ? "Проверь SD" : "Запись недоступна");
    small(d);
    center(d, 42, result.status == Status::Volatile ? "Синхр. до выключения" :
                  result.status == Status::Failed ? "Нет подтверждения SD" : "Метка не добавлена");
  }
  footer(d, "Меню", "Домой");
}

inline bool freshGps() {
  return !measurementsPaused() && N.gpsOn && N.fix && N.src==1 && N.haveLat &&
         !N.spoof && !N.recovering && gps::fixFresh() &&
         isfinite(N.lat) && isfinite(N.lon) && fabs(N.lat)<=90 && fabs(N.lon)<=180;
}
inline const char* gpsState() {
  if (measurementsPaused()) return "Пауза";
  if (N.spoof) return "Риск подмены";
  if (!N.gpsOn) return "Выключен";
  if (N.recovering) return "Проверка";
  return freshGps() ? "Есть сигнал" : "Поиск";
}

inline void home(U8G2& d) {
  small(d);
  if (H.phase==hike::ACTIVE && P.recording) d.drawDisc(4,5,3);
  else if (measurementsPaused()) { d.drawBox(1,2,2,7); d.drawBox(5,2,2,7); }
  else d.drawCircle(4,5,3);
  d.drawUTF8(12,8,status());
  char b[36];
  const bool known=N.pwr.batteryKnown();
  if (known) snprintf(b,sizeof(b),"%u%%",unsigned(N.pwr.pct));
  else snprintf(b,sizeof(b),"--");
  d.drawUTF8(108-d.getUTF8Width(b),8,b);
  d.drawFrame(111,1,15,9); d.drawBox(126,4,2,3);
  if (known && N.pwr.pct) d.drawBox(113,3,1+10*N.pwr.pct/100,5);
  if (!known) d.drawHLine(116,5,5);
  d.drawHLine(0,12,128);
  localTime(N.now,b,sizeof(b));
  d.setFont(u8g2_font_logisoso24_tn);
  d.drawStr(0,42,b);
  d.drawVLine(72,17,29);
  normal(d);
  if (N.env.ok && isfinite(N.env.tempCorr)) snprintf(b,sizeof(b),"%.1f %c",options::temperature(N.env.tempCorr,S.tempUnit),S.tempUnit ? 'F' : 'C');
  else snprintf(b,sizeof(b),"-- %c",S.tempUnit ? 'F' : 'C');
  right(d,27,decimalComma(b));
  d.drawCircle(119,20,1);
  small(d);
  if (P.alerts.active() & proto::AL_SD_ERROR) right(d,43,"Ошибка SD");
  else if (known && P.power.critical()) right(d,43,"Заряд!");
  else if (measurementsPaused()) right(d,43,"До паузы");
  else if (H.phase==hike::RECOVERY) right(d,43,"См. Поход");
  else if (N.spoof) right(d,43,"Риск GPS!");
  else if (freshGps()) {
    snprintf(b,sizeof(b),"GPS %u сп.",unsigned(N.satsUsed));
    right(d,43,b);
  } else if (navigationTargetPrepared()) right(d,43,"Цель есть");
  else right(d,43,!N.gpsOn ? "GPS выкл." : N.recovering ? "Проверка" : "GPS поиск");
  footer(d,"Меню","Компас");
}

inline void line(U8G2& d, int y, const char* title, const char* value) {
  small(d); d.drawUTF8(0,y,title);
  normal(d);
  if (d.getUTF8Width(value)>70) small(d);
  right(d,y,value);
}

inline int big(U8G2& d, const char* value, const char* unit) {
  d.setFont(u8g2_font_10x20_t_cyrillic);
  d.drawUTF8(0,32,value);
  const int w=d.getUTF8Width(value);
  small(d);
  return w+4+d.drawUTF8(w+4,31,unit);
}

inline void path(U8G2& d) {
  if (!H.id && navigationTargetPrepared()) {
    navlcd::destination(d,"СЛЕДУЮЩАЯ ЦЕЛЬ",*navigationTargetPreview(),"До начала похода");
    return;
  }
  head(d,"МОЙ ПУТЬ",navigationTargetPrepared() ? "Новая цель" :
                    navigationTarget() ? "Цель есть" : nullptr);
  char b[40];
  if (!H.id || H.phase==hike::ERROR) {
    normal(d); center(d,34,"Нет данных похода"); return;
  }
  const auto hint=walking::approaching(P.distM,
      H.phase==hike::ACTIVE && P.recording && P.power.moving());
  if (hint.km) {
    // At 999.9 m the normal two-decimal label would already show 1.00 km.
    const auto metres=uint32_t(P.distM);
    snprintf(b,sizeof(b),"%u,%03u",unsigned(metres/1000),unsigned(metres%1000));
  } else snprintf(b,sizeof(b),"%.2f",P.distM/1000.0);
  const int distanceEnd=big(d,decimalComma(b),"км");
  snprintf(b,sizeof(b),"%lu",static_cast<unsigned long>(P.stepDet.count()));
  line(d,46,"Шаги",b);
  const uint32_t rest=H.phase==hike::ACTIVE && P.recording
      ? N.rest.minutes(P.power,N.now,P.stepDet.count()) : 0;
  if (distanceEnd>86) return; // Give long distances priority over the 42 px rest label.
  if (rest) {
    const unsigned min=rest%60, hours=rest/60, days=hours/24;
    if (hours==0) snprintf(b,sizeof(b),"%u мин",min);
    else if (!days) snprintf(b,sizeof(b),"%uч %02uм",hours,min);
    else if (days<100) snprintf(b,sizeof(b),"%uд %02uч",days,hours%24);
    else snprintf(b,sizeof(b),">99 дн");
    small(d); right(d,21,"Привал");
    normal(d); right(d,32,b);
    return;
  }
  if (hint.km) {
    // The top caption shares its baseline only with the large digits.
    // The km unit is lower, next to the much narrower metre count.
    small(d);
    snprintf(b,sizeof(b),"До %u км",unsigned(hint.km));
    right(d,21,b);
    normal(d);
    snprintf(b,sizeof(b),"%u м",unsigned(hint.left));
    right(d,32,b);
    return;
  }
  // A small mountain profile. No implied measurement or fabricated graph.
  d.drawLine(89,32,101,19); d.drawLine(101,19,114,32);
  d.drawLine(109,27,115,21); d.drawLine(115,21,126,32);
  d.drawHLine(89,32,38); d.drawHLine(97,24,10);
}

inline void weather(U8G2& d) {
  head(d,"ПОГОДА",measurementsPaused() ? "Пауза" : nullptr);
  if (!N.env.ok) { normal(d); center(d,34,"Нет данных датчика"); return; }
  char b[40];
  if (isfinite(N.env.tempCorr)) snprintf(b,sizeof(b),"%.1f",options::temperature(N.env.tempCorr,S.tempUnit));
  else snprintf(b,sizeof(b),"--");
  big(d,decimalComma(b),S.tempUnit ? " F" : " C");
  d.setFont(u8g2_font_10x20_t_cyrillic);
  d.drawCircle(d.getUTF8Width(b)+5,25,1);
  if (isfinite(N.env.hum)) {
    snprintf(b,sizeof(b),"%.0f%%",N.env.hum);
    small(d); right(d,22,"Влажность"); normal(d); right(d,34,b);
  }
  small(d);
  if (isfinite(N.env.pressHpa)) {
    snprintf(b,sizeof(b),"%.0f %s",options::pressure(N.env.pressHpa,S.pressureUnit),S.pressureUnit ? "мм рт.ст." : "гПа");
    lcd::text(d,0,46,b);
  }
  if (isfinite(N.trend3h)) {
    const float trend=options::pressure(N.trend3h,S.pressureUnit);
    // Allow room for "757 мм рт.ст." and a separate signed value in 128 px.
    // Avoid a false direction on changes that round to zero.
    if (fabsf(trend)<0.05f) snprintf(b,sizeof(b),"0.0 за 3 ч");
    else if (S.pressureUnit && fabsf(trend)>=99.95f) snprintf(b,sizeof(b),"%+.0f за 3 ч",trend);
    else snprintf(b,sizeof(b),"%+.1f за 3 ч",trend);
  } else snprintf(b,sizeof(b),"Коплю тренд");
  right(d,46,decimalComma(b));
}

inline void altitude(U8G2& d) {
  head(d,"ВЫСОТА",measurementsPaused() ? "Пауза" : nullptr);
  char b[30];
  if (P.altitudeEnabled && isfinite(P.altitudeEstimate.relativeM))
    snprintf(b,sizeof(b),"%+.0f м",P.altitudeEstimate.relativeM);
  else snprintf(b,sizeof(b),"--");
  line(d,23,"От старта",b);
  if (N.env.ok && isfinite(N.env.altBaro)) snprintf(b,sizeof(b),"%.0f м",N.env.altBaro);
  else snprintf(b,sizeof(b),"--");
  line(d,35,S.baroCalibrated ? "Барометр" : "Баром. ~",b);
  if (freshGps() && N.altValid && isfinite(N.altGps)) snprintf(b,sizeof(b),"%.0f м",N.altGps);
  else snprintf(b,sizeof(b),"--");
  line(d,47,"GPS",b);
}

inline void sunset(U8G2& d) {
  head(d,"ЗАКАТ");
  static sun::LocalSunset cache;
  const uint32_t sunsetUtc = clockx::trusted() && N.haveLat && !N.spoof && !N.recovering ?
      cache.at(N.now, N.lat, N.lon, S.tzMin) : 0;
  if (!sunsetUtc) {
    normal(d); center(d,32,!clockx::trusted() ? "Проверь часы" : "Нет расчёта заката"); return;
  }
  char b[36];
  localTime(sunsetUtc,b,sizeof(b)); big(d,b,"");
  d.drawCircle(105,32,12); d.setDrawColor(0); d.drawBox(92,32,27,14); d.setDrawColor(1);
  d.drawHLine(85,32,41); d.drawHLine(93,35,25); d.drawHLine(99,38,13);
  for (int i=-1; i<=1; ++i) d.drawLine(105+i*14,18+(i ? 6 : 0),105+i*17,15+(i ? 7 : 0));
  const bool before=sunsetUtc>N.now;
  const unsigned mins=(before ? sunsetUtc-N.now : N.now-sunsetUtc)/60;
  snprintf(b,sizeof(b),"%s %u ч %02u мин",before ? "Через" : "Прошло",mins/60,mins%60);
  small(d); lcd::text(d,0,46,b);
}

inline void morning(U8G2& d) {
  static sun::NextMorning cache;
  const bool timeOk = clockx::trusted() && N.now && S.tzMin >= -840 && S.tzMin <= 840;
  const bool placeOk = N.haveLat && !N.spoof && !N.recovering &&
      N.lat >= -90 && N.lat <= 90 && N.lon >= -180 && N.lon <= 180;
  const sun::Morning m = timeOk && placeOk ? cache.at(N.now,N.lat,N.lon,S.tzMin) : sun::Morning{};
  if (!m.rise) {
    head(d,"ВОСХОД");
    normal(d);
    if (!timeOk) center(d,32,"Проверь часы");
    else if (N.spoof) center(d,32,"Риск GPS!");
    else if (N.recovering) center(d,32,"Проверка GPS");
    else if (!placeOk) center(d,32,"Нужна точка GPS");
    else {
      center(d,27,"Нет расчёта");
      small(d); center(d,42,"на ближайшее утро");
    }
    return;
  }
  head(d,"ВОСХОД",m.tomorrow ? "Завтра" : "Сегодня");
  char b[40], t[10];
  localTime(m.rise,t,sizeof(t)); big(d,t,"");
  d.drawCircle(105,34,11); d.setDrawColor(0); d.drawBox(91,34,29,13); d.setDrawColor(1);
  d.drawHLine(85,34,41);
  d.drawVLine(105,15,6);
  d.drawLine(102,18,105,15); d.drawLine(105,15,108,18);
  d.drawLine(91,21,94,24); d.drawLine(116,24,119,21);
  small(d);
  if (m.rise/60 == N.now/60) lcd::text(d,0,46,"Сейчас восход");
  else if (m.light) {
    localTime(m.light,t,sizeof(t));
    snprintf(b,sizeof(b),m.light/60 <= N.now/60 ? "Рассвет с %s" : "Светает в %s",t);
    lcd::text(d,0,46,b);
  } else {
    const unsigned mins = m.rise/60 - N.now/60;
    snprintf(b,sizeof(b),"Через %u ч %02u мин",mins/60,mins%60);
    lcd::text(d,0,46,b);
  }
}

inline void satellites(U8G2& d, bool coordinates) {
  const bool fresh=freshGps();
  head(d,coordinates ? "КООРДИНАТЫ" : "GPS",gpsState());
  char b[32];
  if (coordinates) {
    if (!fresh) { normal(d); center(d,34,"Нет свежей точки"); return; }
    snprintf(b,sizeof(b),"%+.6f",N.lat); line(d,27,"Широта",b);
    snprintf(b,sizeof(b),"%+.6f",N.lon); line(d,43,"Долгота",b);
    return;
  }
  // Receiver counts, not an invented signal-strength scale.
  small(d);
  d.drawUTF8(2,23,"Видно"); d.drawUTF8(42,23,"В расчёте"); right(d,23,"HDOP");
  d.drawVLine(34,17,29); d.drawVLine(91,17,29);
  d.setFont(u8g2_font_10x20_t_cyrillic);
  if (N.gpsOn && !measurementsPaused()) snprintf(b,sizeof(b),"%u",unsigned(N.satsView));
  else snprintf(b,sizeof(b),"--");
  d.drawStr(17-d.getStrWidth(b)/2,43,b);
  if (fresh) snprintf(b,sizeof(b),"%u",unsigned(N.satsUsed));
  else snprintf(b,sizeof(b),"--");
  d.drawStr(63-d.getStrWidth(b)/2,43,b);
  if (fresh && isfinite(N.hdop) && N.hdop>0) snprintf(b,sizeof(b),"%.1f",N.hdop);
  else snprintf(b,sizeof(b),"--");
  if (d.getStrWidth(b)>35) normal(d);
  right(d,43,decimalComma(b));
}

inline void degreePosition(U8G2& d) {
  head(d,"ГРАДУСЫ",gpsState());
  coordinate::Dms lat{}, lon{};
  normal(d);
  if (!freshGps() || !coordinate::split(N.lat,true,lat) || !coordinate::split(N.lon,false,lon)) {
    center(d,34,"Нет свежей точки");
    return;
  }
  auto row=[&](int y,const coordinate::Dms& value) {
    char text[24];
    snprintf(text,sizeof(text),"%c  %3u",value.hemisphere,value.degrees);
    d.drawStr(10,y,text);
    // Avoid a dependency on the Cyrillic font's coverage of degree symbols.
    d.drawCircle(49,y-8,2);
    snprintf(text,sizeof(text),"%02u' %02u.%u\"",value.minutes,value.seconds,value.tenths);
    lcd::text(d,56,y,text);
  };
  row(27,lat);
  row(43,lon);
}

inline void minutePosition(U8G2& d) {
  head(d,"МИНУТЫ",gpsState());
  normal(d);
  coordinate::DecimalMinutes lat{}, lon{};
  if (!freshGps() || !coordinate::splitMinutes(N.lat,true,lat) ||
      !coordinate::splitMinutes(N.lon,false,lon)) {
    center(d,34,"Нет свежей точки");
    return;
  }
  auto row=[&](int y,const coordinate::DecimalMinutes& part) {
    char text[24];
    snprintf(text,sizeof(text),"%c  %3u",part.hemisphere,part.degrees);
    d.drawStr(13,y,text);
    d.drawCircle(52,y-8,2);
    // The built-in period looks like a plus at this resolution.
    snprintf(text,sizeof(text),"%02u %03u'",part.minutes,part.thousandths);
    d.drawStr(60,y,text);
    d.drawBox(74,y-2,2,2);
  };
  row(27,lat);
  row(43,lon);
}

inline void batteryPage(U8G2& d) {
  head(d,"ПИТАНИЕ",measurementsPaused() ? "Пауза" : nullptr);
  if (!N.pwr.batteryKnown()) {
    normal(d); center(d,28,"Заряд неизвестен");
    small(d); center(d,42,N.pwr.usbUncertain ? "Питание по USB" : "Нет замера батареи");
    return;
  }
  char b[36];
  snprintf(b,sizeof(b),"%u",unsigned(N.pwr.pct)); big(d,b,"%");
  d.drawRFrame(61,19,63,14,2); d.drawBox(124,23,3,6);
  if (N.pwr.pct) d.drawBox(64,22,1+56*N.pwr.pct/100,8);
  small(d);
  snprintf(b,sizeof(b),"%.2f В",N.pwr.voltage); d.drawUTF8(0,46,decimalComma(b));
  if (isfinite(N.pwr.currentMa)) {
    snprintf(b,sizeof(b),"%.0f мА",N.pwr.currentMa);
    d.drawUTF8(40,46,b);
  }
  const auto runtime=P.dischargeAverage.runtime(N.pwr.pct,BATT_CAPACITY_MAH);
  switch (runtime.state) {
    case battery::Forecast::Ready:
      battery::timeLabel(b,sizeof(b),runtime.hours);
      break;
    case battery::Forecast::Learning: snprintf(b,sizeof(b),"Оценка"); break;
    case battery::Forecast::Rising: snprintf(b,sizeof(b),"Рост В"); break;
    default: snprintf(b,sizeof(b),"-- ч");
  }
  right(d,46,b);
}

inline void phone(U8G2& d) {
  head(d,"ТЕЛЕФОН","Bluetooth");
  const bool connected=radio::connected(), pairing=radio::pairingOpen();
  const bool ready=connected && radio::secured();
  normal(d);
  center(d,27,connected ? (ready ? "На связи" : "Подключение") :
          pairing ? "Жду новый телефон" : radio::windowOpen() ? "Жду свой телефон" : "Нет связи");
  small(d);
  center(d,42,connected ? (!ready ? "Проверяю телефон" :
                            radio::live() ? "Передаю данные" : "Связь установлена") :
          pairing ? "Открой приложение" : "Можно добавить новый");
}

inline void checks(U8G2& d, Page page) {
  const unsigned group=unsigned(page)-unsigned(Page::Checks);
  char b[26];
  snprintf(b,sizeof(b),"%u / 4",group+1); head(d,"ПРОВЕРКА",b);
  static const char* const name[]={"","Экран","Ток","Движение","Компас","Погода",
                                  "Карта SD","GPS","Батарея","Часы","Навигация"};
  proto::Check c[proto::MAX_CHECKS];
  const unsigned n=buildChecks(c, page==Page::Checks2);
  for (unsigned i=group*3; i<group*3+3 && i<n; ++i) {
    const auto& test=c[i];
    const char* result=test.level==2 ? "Ошибка" : test.level ? "Проверь" : "Норма";
    if (test.id==4 && test.code==3) result="Калибровка";
    if (test.id==4 && test.code==18) result="Не распознан";
    if (test.id==7 && !N.gpsOn) result="Выкл.";
    if (test.id==7 && test.level==1) result=gpsState();
    if (test.id==8 && !N.pwr.batteryKnown()) result="Нет замера";
    if (test.id==9 && test.level==1) result="Сверить";
    if (measurementsPaused() && test.id>=2 && test.id<=5) result="Пауза";
    if (test.id==10) result=navigationTarget() || navigationTargetPrepared() ? "Цель есть" : "Без цели";
    line(d,23+(i%3)*12,test.id<11 ? name[test.id] : "?",result);
  }
  if (group==3) {
    snprintf(b,sizeof(b),"%u.%u.%u",unsigned(FW_MAJOR),unsigned(FW_MINOR),unsigned(FW_PATCH));
    line(d,35,"Прошивка",b);
  }
}

inline void splash(U8G2& d, const char* message) {
  d.setFont(u8g2_font_10x20_t_cyrillic);
  center(d,28,"ПОЛИМЕР");
  d.drawHLine(0,22,21); d.drawHLine(107,22,21);
  normal(d); center(d,45,message);
  char b[20];
  snprintf(b,sizeof(b),"%u.%u.%u",unsigned(FW_MAJOR),unsigned(FW_MINOR),unsigned(FW_PATCH));
  small(d); center(d,60,b);
}

inline void draw(U8G2& d, const hike::Menu& m, uint32_t heldMs) {
  if (m.list()) { list(d,m); return; }
  if (m.confirming()) { confirm(d,m.page,heldMs); return; }
  switch (m.page) {
    case Page::Home: home(d); return;
    case Page::Path: path(d); break;
    case Page::Track: case Page::Target: case Page::Return: case Page::MarkRoute: {
      const auto& track=navigationTrack();
      navlcd::draw(d,m.page,track,freshGps(),m.zoom,m.recent.current());
      const auto* next=m.recent.next();
      if (m.page==Page::MarkRoute && next) {
        char caption[32];
        navlcd::landmarkTitle(caption,*next,true);
        footer(d,"Меню",caption);
        return;
      }
      break;
    }
    case Page::Weather: weather(d); break;
    case Page::Altitude: altitude(d); break;
    case Page::Sunset: sunset(d); break;
    case Page::Sunrise: morning(d); break;
    case Page::DegreePosition: degreePosition(d); break;
    case Page::MinutePosition: minutePosition(d); break;
    case Page::Gps: case Page::Coordinates: satellites(d,m.page==Page::Coordinates); break;
    case Page::Battery: batteryPage(d); break;
    case Page::Phone:
      phone(d);
      footer(d,"Меню",radio::connected() || radio::pairingOpen() ? "Домой" : "Добавить");
      return;
    case Page::Checks: case Page::Checks2: case Page::Checks3: case Page::Checks4:
      checks(d,m.page); break;
    case Page::Failed:
      head(d,"ПОХОД"); normal(d); center(d,28,"Не сохранено!");
      small(d); center(d,43,"Проверь SD и обмен"); break;
    default: return;
  }
  footer(d,"Меню",m.next()==Page::Path ? "Путь" : m.next()==Page::Checks ? "Сначала" : label(m.next()));
}
} // namespace panel
