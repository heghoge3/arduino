#pragma once
#include "lcd_widgets.h"
#include <stdio.h>
#include "start_guard.h"

namespace panel {
inline void guardedStart(U8G2& d, startguard::Phase phase) {
  using startguard::Phase;
  lcd::normal(d);
  lcd::text(d,0,9,startguard::rtcPhase(phase) ? "Обрыв работы" : "Запуск прерван");
  lcd::small(d);
  lcd::right(d,8,startguard::label(phase));
  d.drawHLine(0,12,128);
  lcd::normal(d);
  lcd::text(d,0,27,phase == Phase::Prepare ? "До запуска SPI" :
                  phase == Phase::Bus ? "CS и блок SPI" :
                  phase == Phase::Clock ? "Такт GPIO12" :
                  phase == Phase::Input ? "Вход GPIO13" :
                  phase == Phase::Output ? "Выход GPIO11" :
                  phase == Phase::Mount ? "Запуск microSD" :
                  phase == Phase::Files ? "Файлы на microSD" :
                  phase == Phase::Track ? "Чтение похода" :
                  phase == Phase::Resume ? "Замеры и связь" :
                  phase == Phase::Recover ? "Возврат к замерам" :
                  phase == Phase::Window ? "Старт Bluetooth" :
                  phase == Phase::Beacon ? "Маячок Bluetooth" :
                  phase == Phase::Reopen ? "Карта для журнала" :
                  phase == Phase::Log ? "Запись журнала" :
                  phase == Phase::Reserve ? "Место на карте" :
                  phase == Phase::Camp ? "Запись точек" : "Память настроек");
  lcd::small(d);
  lcd::text(d,0,41,"Запись не идёт");
  if (phase == Phase::Fault) {
    d.drawHLine(0,50,128);
    lcd::text(d,0,61,"Выключите прибор");
  } else lcd::footer(d,"Код","Повтор 2 с");
}

inline const char* bootTitle(const startguard::Info& details) {
  switch (details.reason) {
    case 1: return "Пуск чипа";
    case 2: return "Внешний сброс";
    case 3: return "Перезапуск ПО";
    case 4: return "Сбой прошивки";
    case 5: case 6: case 7: return "Сторожевой таймер";
    case 8: return "Выход из сна";
    case 9: return "Просадка питания";
    case 10: return "Сброс SDIO";
    default:
      if (details.rom==0x15 || details.rom==0x16) return "Сброс через USB";
      return "Причина неизвестна";
  }
}

// A snapshot of this boot. The retained stage belongs to the previous boot.
inline void bootInfo(U8G2& d, const startguard::Info& details) {
  char line[48];
  lcd::normal(d);
  lcd::text(d,0,9,"Сейчас");
  lcd::small(d);
  snprintf(line,sizeof(line),"ROM 0x%02X SWD %u",unsigned(details.rom),unsigned(details.swdFlag));
  lcd::right(d,9,line);
  d.drawHLine(0,12,128);
  lcd::normal(d);
  lcd::text(d,0,27,bootTitle(details));
  lcd::small(d);
  const unsigned long t=details.seconds;
  if (t<60) snprintf(line,sizeof(line),"С пуска %lu с",t);
  else if (t<3600) snprintf(line,sizeof(line),"С пуска %lu мин %02lu с",t/60,t%60);
  else if (t<86400) snprintf(line,sizeof(line),"С пуска %lu ч %02lu мин",t/3600,t/60%60);
  else snprintf(line,sizeof(line),"С пуска %lu д %02lu ч",t/86400,t/3600%24);
  lcd::text(d,0,41,line);
  lcd::footer(d,"Назад","");
}
}
