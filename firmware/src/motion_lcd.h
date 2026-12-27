#pragma once
#include <stdio.h>
#include "lcd_widgets.h"
#include "motion_probe.h"

namespace motionlcd {
using namespace motionprobe;
using namespace lcd;

inline const char* reason(Result r) {
  switch (r) {
    case Result::Hike: return "Завершите поход";
    case Result::Phone: return "Отключите Bluetooth";
    case Result::Power: return "Без USB, заряд > 20%";
    case Result::Busy: return "Прибор занят";
    case Result::Sensor: return "Нет датчика 0x72";
    case Result::Map: return "Другие настройки";
    case Result::Io: return "Сбой проверки";
    case Result::Restore: return "Выключите питание";
    case Result::Cancel: return "Тест отменён";
    case Result::Unstable: return "Нет покоя";
    case Result::IdleHigh: return "GPIO4 уже высокий";
    case Result::FalseAlarm: return "Сигнал в покое";
    case Result::NoTilt: return "Наклон не замечен";
    case Result::NoMotion: return "Нет флага движения";
    case Result::NoPin: return "Нет сигнала GPIO4";
    case Result::Setup: return "Сон отменён";
    case Result::Timer: return "Разбудил таймер";
    case Result::Early: return "Слишком рано";
    case Result::Unconfirmed: return "Пробуждение спорно";
    case Result::Pass: return "Движение разбудило";
    case Result::Unsupported: return "Нет настроек";
    default: return "";
  }
}
inline const char* operation(const Detail& f) {
  switch(f.step) {
    case Step::Axes: return "Ускорение";
    case Step::Id: return "Датчик";
    case Step::Save: return "До записи";
    case Step::Set: return "Запись";
    case Step::Verify: return "Сверка";
    case Step::BeforeSleep: return "Перед сном";
    case Step::Wake: return "После сна";
    case Step::Restore: return "Возврат";
    default:
      switch(f.phase) {
        case Stage::Place: case Stage::Ready: case Stage::Drain: return "Сигнал INT";
        case Stage::TiltWarm: case Stage::Tilt: return "Наклон";
        case Stage::Replace: return "На столе";
        case Stage::Countdown: return "До сна";
        default: return "Покой";
      }
  }
}

inline const char* problem(Fault code) {
  switch (code) {
    case Fault::Probe: return "Нет ответа I2C";
    case Fault::Read: return "Сбой чтения I2C";
    case Fault::Write: return "Сбой записи I2C";
    case Fault::Different: return "Значение отличается";
    case Fault::InvalidAxes: return "Неверные данные XYZ";
    case Fault::Map: return "Другие настройки";
    default: return "Сбой проверки";
  }
}

inline const char* readyLabel(const Trial& t) {
  if (t.readyUnsupported) return "INT не включён";
  if (!t.readyReleased || t.readySamples!=3) return "INT не проверен";
  if (t.readyConfirmed()) return t.readyMatches==3 ? "INT да 3/3" : "INT да 2/3";
  if (!t.readyFlags) return t.readyPins ? "INT без флага" : "INT нет данных";
  if (!t.readyPins) return "INT нет GPIO4";
  return t.readyMatches ? "INT спорно 1/3" : "INT спорно 0/3";
}

inline void summary(U8G2& d,const Trial& t,int y) {
  char reg[16];
  small(d);
  d.drawUTF8(0,y,readyLabel(t));
  if (t.have20) {
    snprintf(reg,sizeof(reg),"0x20=0x%02X",unsigned(t.initial20));
    right(d,y,reg);
  }
}

inline void details(U8G2& d,const Trial& t,const Detail& f) {
  const bool restore=f.step==Step::Restore;
  char buf[64];
  small(d);
  d.drawUTF8(0,8,operation(f));
  snprintf(buf,sizeof(buf),f.fault==Fault::Probe ? "Адрес 0x%02X" : "Регистр 0x%02X",unsigned(f.reg));
  right(d,8,buf);
  d.drawHLine(0,11,128);
  normal(d);
  center(d,23,restore ? "Выключите питание" : problem(f.fault));
  small(d);
  if (f.hasExpected && f.hasActual)
    snprintf(buf,sizeof(buf),"Ждали 0x%02X  Ответ 0x%02X",unsigned(f.expected),unsigned(f.actual));
  else if (f.fault==Fault::Write)
    snprintf(buf,sizeof(buf),"Значение 0x%02X",unsigned(f.expected));
  else if (f.hasExpected)
    snprintf(buf,sizeof(buf),"Ждали 0x%02X  Нет данных",unsigned(f.expected));
  else if (f.hasActual)
    snprintf(buf,sizeof(buf),"Прочитано 0x%02X",unsigned(f.actual));
  else snprintf(buf,sizeof(buf),"%s",f.fault==Fault::InvalidAxes ? "Проверьте датчик" : "Нет данных");
  center(d,35,buf);
  summary(d,t,46);
  footer(d,"Меню",restore ? "" : "Держи 1,5 с");
}

inline void draw(U8G2& d,const Trial& t,const History& history) {
  if (t.stage==Stage::Done) {
    const auto& f=t.result==Result::Restore ? t.restoreFailure : t.failure;
    if (f.fault!=Fault::None) { details(d,t,f); return; }
  }
  char line[64];
  small(d);
  const bool resting=t.stage==Stage::Warm || t.stage==Stage::Quiet;
  const bool moving=t.stage==Stage::TiltWarm || t.stage==Stage::Tilt;
  if (resting || moving) {
    d.drawUTF8(0,8,resting ? "1/3 ПОКОЙ" : "2/3 ДВИЖЕНИЕ");
    snprintf(line,sizeof(line),"%02u / %u",unsigned(t.index)+1,unsigned(t.limit));
    right(d,8,line);
  } else if (t.stage==Stage::Done && t.have20) summary(d,t,8);
  else if (t.active()) {
    const bool first=t.stage==Stage::Place || t.stage==Stage::Ready || t.stage==Stage::Drain;
    d.drawUTF8(0,8,first ? "1/3 СИГНАЛ INT" : "3/3 СОН");
    right(d,8,first ? "0x72" : readyLabel(t));
  } else {
    d.drawUTF8(0,8,"ТЕСТ ДВИЖЕНИЯ");
    right(d,8,t.stage==Stage::Done ? "ИТОГ" : "0x72");
  }
  d.drawHLine(0,11,128);
  const char* title="Положите на стол";
  const char* hint="";
  switch (t.stage) {
    case Stage::Idle:
      title="Автоподбор и сон";
      if (history.confirmed<Profiles) {
        snprintf(line,sizeof(line),"Сохранён   П%u  Ф%u",unsigned(thresholdOf(history.confirmed)),unsigned(filterOf(history.confirmed)));
        hint=line;
      } else hint="Отключите Bluetooth";
      break;
    case Stage::Place: hint="Отпустите кнопки"; break;
    case Stage::Ready: case Stage::Drain: title="Не двигайте"; hint="Проверяем GPIO4"; break;
    case Stage::Warm: case Stage::Quiet:
      title="Оставьте на столе"; hint="Ищем ложные сигналы"; break;
    case Stage::TiltWarm: case Stage::Tilt:
      title="Качайте влево-вправо"; hint="Без пауз до подсказки"; break;
    case Stage::Replace:
      title="Верните на стол";
      snprintf(line,sizeof(line),"Порог %u   Фильтр %u",unsigned(thresholdOf(t.selected)),unsigned(filterOf(t.selected)));
      hint=line;
      break;
    case Stage::Countdown: case Stage::Sleep:
      title="Когда экран погаснет"; hint="Ждите 2 с, наклоните"; break;
    case Stage::Done:
      title=reason(t.result);
      if (t.result==Result::Restore) hint="Сбой возврата настроек";
      else if (t.result==Result::NoMotion || t.result==Result::NoPin) {
        snprintf(line,sizeof(line),"Пробы %u/%u   GPIO4 %s",unsigned(__builtin_popcount(t.tried)),
                 unsigned(t.limit),t.pinMask ? "да" : "нет");
        if (t.result==Result::NoPin && t.pinMask) title="Нет совпадения";
        hint=line;
      } else if (t.selected<Profiles && (t.passed&bitFor(t.selected)) && !t.dirty) {
        const char* label=t.result==Result::Pass ?
             (history.confirmed==t.selected ? "Сохранён" : "Сбой записи") : "Кандидат";
        snprintf(line,sizeof(line),"%s   П%u  Ф%u",label,unsigned(thresholdOf(t.selected)),unsigned(filterOf(t.selected)));
        hint=line;
      } else if (t.result==Result::IdleHigh || t.result==Result::FalseAlarm) hint="Повторите в покое";
      else if (t.result==Result::Busy) hint="Повторите позже";
      else if (t.result==Result::Io || t.result==Result::Map) hint="Режим не подтверждён";
      else if (t.result==Result::NoTilt) hint="Качайте без пауз";
      else hint="Сон не проверен";
      break;
  }
  normal(d);
  center(d,27,title);
  small(d);
  center(d,42,hint);
  if (t.active()) footer(d,"Отмена","");
  else footer(d,"Меню",t.result==Result::Restore ? "" : "Держи 1,5 с");
}
} // namespace motionlcd
