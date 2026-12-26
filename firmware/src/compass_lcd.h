#pragma once
#include <U8g2lib.h>
#include <stdio.h>
#include "compass_page.h"

// One 128 x 64 monochrome framebuffer. No sensor access or persistence here.
namespace compasslcd {
inline void centered(U8G2& d, int x, int y, const char* text) {
  d.drawUTF8(x - d.getUTF8Width(text)/2, y, text);
}

inline void key(U8G2& d, int x, char letter, const char* caption) {
  d.drawBox(x, 53, 11, 11);
  d.setDrawColor(0);
  d.drawGlyph(x+3, 62, letter);
  d.setDrawColor(1);
  d.drawUTF8(x+14, 62, caption);
}

inline void dial(U8G2& d, unsigned bearing) {
  const int x=25, y=24;
  d.drawCircle(x,y,23);
  for (int i=0; i<16; ++i) {
    const float a=i*(float(M_PI)/8);
    const int length=i%4 ? 1 : 3;
    d.drawLine(x+lroundf(22*sinf(a)),y-lroundf(22*cosf(a)),
               x+lroundf((22-length)*sinf(a)),y-lroundf((22-length)*cosf(a)));
  }
  const auto t = compasspage::north(bearing,17);
  const auto w = compasspage::north((bearing+90)%360,5);
  // Filled tip points north, open tail points south.
  d.drawLine(x-t.x,y-t.y,x+w.x,y+w.y);
  d.drawLine(x-t.x,y-t.y,x-w.x,y-w.y);
  d.drawTriangle(x+t.x,y+t.y,x+w.x,y+w.y,x-w.x,y-w.y);
  d.drawDisc(x,y,3);
  d.setDrawColor(0);
  d.drawDisc(x,y,1);
  d.setDrawColor(1);
}

inline void bearing(U8G2& d, const compasspage::View& v) {
  dial(d, v.degrees);
  d.setFont(u8g2_font_5x8_t_cyrillic);
  centered(d,90,7,v.saved ? "Сохранено" : "КОМПАС");
  char buf[5];
  snprintf(buf,sizeof(buf),"%u",unsigned(v.degrees));
  d.setFont(u8g2_font_logisoso24_tn);
  const int left=86-d.getStrWidth(buf)/2;
  d.drawStr(left,36,buf);
  d.drawCircle(left+d.getStrWidth(buf)+5,15,2);
  d.setFont(u8g2_font_5x8_t_cyrillic);
  centered(d,90,47,compasspage::direction(v.degrees));
}

inline void collect(U8G2& d, const compasspage::View& v) {
  using qmc::Check;
  d.setFont(u8g2_font_6x13_t_cyrillic);
  d.drawUTF8(0,10,"Калибровка");
  char time[14];
  snprintf(time,sizeof(time),"%u с",unsigned(v.seconds));
  d.drawUTF8(127-d.getUTF8Width(time),10,time);
  d.drawFrame(0,14,128,5);
  const int width = v.seconds>=20 ? 124 : v.seconds*124/20;
  if (width) d.drawBox(2,16,width,1);
  const char* tip = "Вращай по трём осям";
  switch (v.check) {
    case Check::Ready: tip=v.saveError ? "Ошибка записи" : "Готово к сохранению"; break;
    case Check::Rotate: tip=v.axes==7 ? "Вращай шире" :
        (v.axes&4 ? "Поверни на ребро" : "Положи ровно"); break;
    case Check::Level: tip="Положи ровно"; break;
    case Check::Field: tip="Помехи. Начни заново"; break;
    case Check::Stale: tip="Жду данные"; break;
    default: break;
  }
  centered(d,64,31,tip);
  d.setFont(u8g2_font_5x8_t_cyrillic);
  for (int i=0;i<3;++i) {
    const int x=18+32*i;
    const bool seen=v.axes & (1u<<i);
    if (seen) d.drawBox(x,36,28,12);
    else d.drawFrame(x,36,28,12);
    d.setDrawColor(seen ? 0 : 1);
    d.drawGlyph(x+(seen?6:12),45,'X'+i);
    if (seen) {
      d.drawLine(x+15,42,x+17,44);
      d.drawLine(x+17,44,x+22,39);
    }
    d.setDrawColor(1);
  }
}

inline void message(U8G2& d, const compasspage::View& v) {
  using compasspage::State;
  const char* text = "Жду данные";
  const char* hint = "";
  switch (v.state) {
    case State::Uncalibrated: text="Нужна калибровка"; hint="Датчик отвечает"; break;
    case State::Level: text="Держи ровно"; hint="Экраном вверх"; break;
    case State::Field: text="Магнитные помехи"; hint="Убери металл рядом"; break;
    case State::Paused: text="Замеры на паузе"; hint="Меню «Поход»"; break;
    case State::UsbBusy: text="Занят по USB"; hint="Идёт проверка"; break;
    case State::Missing: text="Нет компаса"; hint="Проверь подключение"; break;
    case State::NoAccel: text="Нет данных"; hint="Проверь акселерометр"; break;
    case State::Failed: text="Нет данных"; hint="Проверь датчик"; break;
    case State::Timeout: text="Время вышло"; hint="Без сохранения"; break;
    case State::Stopped: text="Остановлено"; break;
    default: break;
  }
  d.setFont(u8g2_font_6x13_t_cyrillic);
  centered(d,64,10,v.saved ? "Сохранено" : "КОМПАС");
  d.drawHLine(0,14,128);
  centered(d,64,30,text);
  centered(d,64,44,hint);
}

inline void draw(U8G2& d, const compasspage::View& v) {
  using namespace compasspage;
  if (v.state==State::Bearing) bearing(d,v);
  else if (v.state==State::Collecting) collect(d,v);
  else message(d,v);
  d.drawHLine(0,50,128);
  d.setFont(u8g2_font_6x13_t_cyrillic);
  const Action a=v.action(screeninput::Button::A_SHORT);
  if (a==Action::Start) key(d,0,'A',"Калибровка");
  if (a==Action::Save) key(d,0,'A',v.saveError ? "Повторить" : "Сохранить");
  if (a==Action::Retry) key(d,0,'A',"Повторить");
  key(d,78,'B',v.state==State::Collecting ? "Отмена" : "Дальше");
}
}
