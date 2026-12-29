#pragma once

#include <U8g2lib.h>
#include <stdio.h>
#include <initializer_list>
#include "app.h"
#include "body_navigation.h"
#include "clock.h"
#include "compass_usb.h"
#include "geomagnetic.h"
#include "hike_menu.h"
#include "lcd_widgets.h"

namespace navlcd {
using namespace navigation;
using hike::Page;

// Navigation pages share this reference. GPS supplies a position, never a course.
inline float bodyHeading(const char*& reason) {
  using compasspage::State;
  switch (compassusb::pageView(measurementsPaused()).state) {
    case State::Bearing: break;
    case State::Uncalibrated: reason="Нужна калибровка"; return NAN;
    case State::Level: reason="Положи ровно"; return NAN;
    case State::Field: reason="Помехи"; return NAN;
    case State::UsbBusy: reason="Компас занят USB"; return NAN;
    case State::NoAccel: reason="Нет акселерометра"; return NAN;
    case State::Waiting: reason="Жду компас"; return NAN;
    default: reason="Нет компаса"; return NAN;
  }
  const float angle=compassusb::navigationHeading();
  if (!isfinite(angle)) { reason="Жду компас"; return NAN; }
  if (!clockx::trusted() || N.now<geomagnetic::firstUtc) { reason="Сверь часы"; return NAN; }
  if (N.now>=geomagnetic::endUtc) { reason="Обнови WMM"; return NAN; }
  // Reuse the field while the GPS fix and UTC day are unchanged.
  static double lat=NAN,lon=NAN;
  static uint32_t day=0;
  static float correction=NAN;
  if (lat!=N.lat || lon!=N.lon || day!=N.now/86400) {
    lat=N.lat; lon=N.lon; day=N.now/86400;
    correction=geomagnetic::declination(N.now,lat,lon);
  }
  if (!isfinite(correction)) { reason="Нет севера"; return NAN; }
  return trueHeading(angle,correction);
}

inline void arrow(U8G2& d,Pixel p,float degrees,int radius) {
  const float a=degrees*float(M_PI/180);
  const float dx=sinf(a)*radius,dy=-cosf(a)*radius;
  auto at=[&](float along,float across) -> Pixel {
    return {p.x+int(lroundf(along*dx-across*dy)),p.y+int(lroundf(along*dy+across*dx))};
  };
  const auto tip=at(1,0), notch=at(-.29f,0);
  for (float side:{-.65f,.65f}) {
    const auto wing=at(-.70f,side);
    d.drawTriangle(tip.x,tip.y,wing.x,wing.y,notch.x,notch.y);
  }
}

inline void scaleBar(U8G2& d,double metresPerPixel) {
  int metres=1;
  for (int n:{2,5,10,20,25,50,100,200,500,1000,2000,5000,10000,20000,50000,
              100000,200000,500000,1000000,2000000,5000000,10000000,20000000}) {
    if (n>metresPerPixel*16) break;
    metres=n;
  }
  const int width=int(lround(metres/metresPerPixel));
  char b[16];
  if (metres<1000) snprintf(b,sizeof(b),"%dм",metres);
  else snprintf(b,sizeof(b),"%dкм",metres/1000);
  lcd::small(d);
  if (d.getUTF8Width(b)>22) return; // no room for a continental scale
  d.drawHLine(1,38,width+1);
  d.drawVLine(1,35,4); d.drawVLine(1+width,35,4);
  d.drawUTF8(0,48,b);
}

inline void map(U8G2& d,const Track& track,const Coordinate* current,
                const Coordinate* goal,float heading,const char* reason,uint8_t zoom) {
  if (!current && !track.size()) {
    lcd::normal(d); lcd::center(d,13,"ТРЕК");
    lcd::center(d,30,reason);
    lcd::small(d); lcd::center(d,44,goal || navigationTargetPrepared() ? "Цель задана" : "Нет точек GPS");
    return;
  }
  const auto origin=current ? *current : (track.end()-1)->position;
  const Overview view(track,origin,goal,reason!=nullptr,zoom);
  const Pixel here=view.pixel(origin);
  auto clear=[&](Pixel p,int r) {
    d.setDrawColor(0); d.drawDisc(p.x,p.y,r); d.setDrawColor(1);
  };
  auto apart=[&](Pixel p,int r) {
    const int x=p.x-here.x,y=p.y-here.y;
    return x*x+y*y>r*r;
  };
  Pixel prev{};
  for (const auto& point:track) {
    const Pixel p=view.pixel(point.position);
    if (point.startsSegment) {
      if (view.visible(p)) d.drawPixel(p.x,p.y);
    } else {
      Pixel from=prev,to=p;
      if (view.clip(from,to)) d.drawLine(from.x,from.y,to.x,to.y);
    }
    prev=p;
  }
  if (track.size()) {
    const Pixel p=view.pixel(track.begin()->position);
    if (view.visible(p,4) && apart(p,11)) {
      clear(p,4); d.drawCircle(p.x,p.y,3); d.drawPixel(p.x,p.y);
    }
  }
  if (view.goalVisible()) {
    const Pixel p=view.pixel(*goal);
    if (p.x>=30 && p.x<=119 && p.y>=(reason ? 20 : 10) && p.y<=49 && apart(p,10)) {
      const int x=p.x<here.x ? p.x-7 : p.x+1;
      d.setDrawColor(0); d.drawBox(x-1,p.y-10,9,8); d.setDrawColor(1);
      d.drawVLine(p.x,p.y-9,10); d.drawHLine(p.x-1,p.y,3);
      d.drawBox(x,p.y-9,6,5); d.drawBox(x+5,p.y-8,2,5);
    }
  }
  if (!current) {
    clear(here,5);
    d.drawLine(here.x-3,here.y-3,here.x+3,here.y+3);
    d.drawLine(here.x-3,here.y+3,here.x+3,here.y-3);
  } else if (isfinite(heading)) {
    // A one-pixel outline keeps the track visible up to the arrow's tail.
    d.setDrawColor(0);
    for (int dy=-1;dy<=1;++dy)
      for (int dx=-1;dx<=1;++dx)
        if (dx || dy) arrow(d,{here.x+dx,here.y+dy},heading,8);
    d.setDrawColor(1);
    arrow(d,here,heading,8);
  } else {
    clear(here,5); d.drawDisc(here.x,here.y,3);
  }
  d.drawTriangle(8,1,4,11,12,11);
  lcd::normal(d); d.drawUTF8(6,23,"С");
  lcd::small(d);
  lcd::triangle(d,0,27,false);
  d.drawStr(10,32,zoom==4 ? "x4" : zoom==2 ? "x2" : "x1");
  scaleBar(d,view.metresPerPixel());
  if (reason) {
    d.drawBox(21,0,d.getUTF8Width(reason)+6,10);
    d.setDrawColor(0); lcd::text(d,24,8,reason); d.setDrawColor(1);
  }
}

inline void destination(U8G2& d,const char* title,const Coordinate& goal,const char* detail) {
  lcd::normal(d); lcd::center(d,9,title); d.drawHLine(0,12,128);
  char text[32];
  snprintf(text,sizeof(text),"Шир. %+.7f",goal.lat7/1e7);
  lcd::center(d,25,text);
  snprintf(text,sizeof(text),"Дол. %+.7f",goal.lon7/1e7);
  lcd::center(d,37,text);
  lcd::small(d); lcd::center(d,47,detail);
}

inline void guide(U8G2& d,bool back,const Coordinate* current,const Coordinate* goal,
                  float heading,const char* reason,const char* markTitle=nullptr) {
  const char* title=markTitle ? markTitle : back ? "К НАЧАЛУ" : "К ЦЕЛИ";
  if (!current && goal && goal->valid()) {
    destination(d,title,*goal,reason ? reason : "Нужна свежая точка");
    return;
  }
  const Direction direct=current && goal ? direction(*current,*goal) : Direction{NAN,NAN};
  const Guidance cue=guidance(direct,heading);
  char distance[24]="";
  if (isfinite(direct.meters)) {
    if (direct.meters<999.5) snprintf(distance,sizeof(distance),"%ld м",lround(direct.meters));
    else if (direct.meters<10000) snprintf(distance,sizeof(distance),"%.1f км",direct.meters/1000);
    else snprintf(distance,sizeof(distance),"%.0f км",direct.meters/1000);
  }
  lcd::decimalComma(distance);
  if (cue.turn==Turn::Unknown || cue.turn==Turn::Near) {
    lcd::normal(d); lcd::center(d,9,title); d.drawHLine(0,12,128);
    if (!goal) { lcd::center(d,33,back ? "Нет точек GPS" : "Цель снята"); return; }
    if (current && !isfinite(direct.meters)) { lcd::center(d,33,"Нет расстояния"); return; }
    lcd::center(d,26,distance);
    lcd::small(d);
    TrueBearing bearing{};
    if (trueBearing(direct,bearing)) {
      static const char* const octants[]={"С","СВ","В","ЮВ","Ю","ЮЗ","З","СЗ"};
      char text[40];
      snprintf(text,sizeof(text),"Ист. азимут %03u",bearing.degrees);
      const int width=d.getUTF8Width(text);
      const auto* side=octants[bearing.octant];
      const int x=(128-width-8-d.getUTF8Width(side))/2;
      lcd::text(d,x,37,text); d.drawCircle(x+width+1,31,1);
      d.drawUTF8(x+width+8,37,side);
    }
    lcd::center(d,47,cue.turn==Turn::Near ? "Точка рядом" : reason ? reason : "Нет направления");
    return;
  }
  d.drawCircle(23,24,22);
  for (int i=0; i<8; ++i) {
    const float a=i*float(M_PI/4);
    const float x=sinf(a),y=cosf(a);
    d.drawLine(23+lroundf(21*x),24+lroundf(21*y),23+lroundf(19*x),24+lroundf(19*y));
  }
  arrow(d,{23,24},cue.degrees,16);
  auto middle=[&](int y,const char* s) { d.drawUTF8(88-d.getUTF8Width(s)/2,y,s); };
  lcd::small(d); middle(8,title);
  d.setFont(u8g2_font_10x20_t_cyrillic);
  if (d.getUTF8Width(distance)>80) lcd::normal(d);
  middle(29,distance);
  lcd::normal(d);
  if (cue.turn==Turn::Straight) middle(45,"Прямо");
  else if (cue.turn==Turn::Around) middle(45,"Развернись");
  else {
    char b[24];
    snprintf(b,sizeof(b),"%s %d",cue.turn==Turn::Right ? "Правее" : "Левее",abs(cue.degrees));
    const int width=d.getUTF8Width(b),x=88-(width+5)/2;
    d.drawUTF8(x,45,b); d.drawCircle(x+width+2,37,1);
  }
}

// The arrow leaves 80 pixels for a title. The two footer keys share 90.
// Use fixed labels only, never the unbounded text from a mark.
inline void landmarkTitle(char (&out)[32],const marks::Destination& mark,bool key) {
  using marks::Landmark;
  const char* label=nullptr;
  switch (mark.kind) {
    case Landmark::Water: label=key ? "Вода" : "ВОДА"; break;
    case Landmark::Camp: label=key ? "Лагерь" : "ЛАГЕРЬ"; break;
    case Landmark::Fork: label=key ? "Разв." : "РАЗВИЛКА"; break;
    case Landmark::View: label=key ? "Вид" : "ВИД"; break;
    case Landmark::Risk: label=key ? "Риск" : "РИСК"; break;
    default: label=key ? "К метке" : "К МЕТКЕ";
  }
  snprintf(out,sizeof(out),"%s #%u",label,unsigned(mark.id));
}

inline void draw(U8G2& d,Page page,const Track& track,bool fresh,uint8_t zoom,
                 const marks::Destination& waypoint) {
  if (page==Page::Target && navigationTargetPrepared()) {
    destination(d,"СЛЕДУЮЩАЯ ЦЕЛЬ",*navigationTargetPreview(),"До начала похода");
    return;
  }
  const char* reason=nullptr;
  const Coordinate* current=nullptr;
  Coordinate point;
  float heading=NAN;
  if (H.phase==hike::ACTIVE && P.recording && fresh) {
    point={int32_t(lround(N.lat*1e7)),int32_t(lround(N.lon*1e7))};
    current=&point;
    heading=bodyHeading(reason);
  } else {
    reason=measurementsPaused() ? "Пауза" : H.phase!=hike::ACTIVE ? "Нет записи" :
           N.spoof ? "Риск GPS" : N.recovering ? "Проверка GPS" : N.gpsOn ? "Нет GPS" : "GPS выкл.";
  }
  if (page==Page::Track) map(d,track,current,navigationTarget(),heading,reason,zoom);
  else if (page==Page::MarkRoute) {
    char title[32];
    landmarkTitle(title,waypoint,false);
    guide(d,false,current,&waypoint.position,heading,reason,title);
  } else {
    const bool back=page==Page::Return;
    const auto* goal=back ? (track.size() ? &track.begin()->position : nullptr) : navigationTarget();
    guide(d,back,current,goal,heading,reason);
  }
}
} // namespace navlcd
