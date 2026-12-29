#pragma once
#include <stdio.h>
#include "device_options.h"
#include "lcd_widgets.h"

namespace optionslcd {
using namespace options;

inline const char* name(Item item) {
  switch (item) {
    case Item::Screen: return "Экран";
    case Item::Sound: return "Звук";
    case Item::Kilometer: return "Звук за км";
    case Item::Gps: return "GPS в пути";
    case Item::Pulse: return "Период GPS";
    case Item::Moving: return "В пути";
    case Item::Camp: return "На стоянке";
    case Item::Pressure: return "Давление";
    case Item::Temperature: return "Температура";
    default: return "Назад в меню";
  }
}
inline const char* hint(Item item) {
  switch (item) {
    case Item::Screen: return "Гаснет без нажатий";
    case Item::Sound: return "Поиск прибора со звуком";
    case Item::Kilometer: return "Нужен звук \"Все\"";
    case Item::Gps: return "Режим при движении";
    case Item::Pulse: return "Для режима импульсов";
    case Item::Moving: case Item::Camp: return "Интервал записи";
    case Item::Pressure: return "Единицы давления";
    default: return "Шкала температуры";
  }
}

inline const char* label(Item item,uint16_t value,char (&b)[18]) {
  switch (item) {
    case Item::Sound: return value==0 ? "Все" : value==1 ? "Тревоги" : "Тихо";
    case Item::Kilometer: return value ? "Вкл" : "Выкл";
    case Item::Gps: return value ? "Импульсы" : "Всегда";
    case Item::Pressure: return value ? "мм рт.ст." : "гПа";
    case Item::Temperature: return value ? "Фаренгейт" : "Цельсий";
    case Item::Back: return "";
    default:
      if (value>60 && value%60==0) snprintf(b,sizeof(b),"%u мин",unsigned(value/60));
      else snprintf(b,sizeof(b),"%u с",unsigned(value));
      return b;
  }
}

inline void draw(U8G2& d,uint8_t row,const Editor& editor,const Values& v) {
  using namespace lcd;
  const auto item=Item(row);
  char b[18];
  small(d);
  if (editor.editing) {
    d.drawUTF8(0,8,name(item));
    triangle(d,61,2,false); right(d,8,"1,5 с назад");
    d.drawHLine(0,11,128);
    const auto value=label(item,editor.value,b);
    d.setFont(u8g2_font_10x20_t_cyrillic);
    center(d,30,value);
    small(d); center(d,45,editor.notice==Notice::Error ? "Не сохранено!" : hint(item));
    footer(d,"Сохранить","Дальше");
    return;
  }
  d.drawUTF8(0,8,"НАСТРОЙКИ");
  snprintf(b,sizeof(b),"%u/%u",unsigned(row+1),unsigned(count));
  right(d,8,editor.notice==Notice::Saved ? "Сохранено" :
            editor.notice==Notice::Changed ? "С телефона" : b);
  const int first=!row ? 0 : row==count-1 ? count-3 : row-1;
  for (int j=0;j<3;++j) {
    const auto i=Item(first+j);
    const int y=11+13*j;
    if (i==item) { d.drawRBox(0,y,124,13,2); d.setDrawColor(0); }
    normal(d);
    const bool muted=i==Item::Kilometer && v.kilometerBell && v.sound!=uint8_t(Sound::All);
    const auto s=muted ? "Пауза" : label(i,get(v,i),b);
    if (d.getUTF8Width(s)+d.getUTF8Width(name(i))>113) small(d);
    d.drawUTF8(3,y+10,name(i));
    lcd::text(d,121-d.getUTF8Width(s),y+10,s);
    d.setDrawColor(1);
  }
  d.drawVLine(126,11,38);
  d.drawBox(125,11+30*row/(count-1),3,8);
  footer(d,item==Item::Back ? "Меню" : "Изменить","Вниз");
}
} // namespace optionslcd
