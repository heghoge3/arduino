#pragma once
#include "lcd_widgets.h"
#include "start_guard.h"

namespace panel {
inline void guardedStart(U8G2& d, startguard::Phase phase) {
  using startguard::Phase;
  lcd::normal(d);
  lcd::text(d,0,9,"Запуск прерван");
  lcd::small(d);
  lcd::right(d,8,phase == Phase::Bus ? "01" : phase == Phase::Mount ? "02" :
                 phase == Phase::Files ? "03" : "NVS");
  d.drawHLine(0,12,128);
  lcd::normal(d);
  lcd::text(d,0,27,phase == Phase::Bus ? "Шина SPI" :
                  phase == Phase::Mount ? "Запуск microSD" :
                  phase == Phase::Files ? "Файлы на microSD" : "Память настроек");
  lcd::small(d);
  lcd::text(d,0,41,"Запись не идёт");
  d.drawHLine(0,48,128);
  if (phase == Phase::Fault) lcd::text(d,0,61,"Выключите прибор");
  else lcd::key(d,0,false,"Повторить  2 с");
}
}
