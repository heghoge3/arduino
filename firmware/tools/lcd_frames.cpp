// Host-only visual regression fixture. Draw with the actual V2 widgets,
// fonts and 128x64 ST7567 framebuffer. No phone, SD, USB or hardware I/O.
#include <array>
#include <cassert>
#include <cstdio>
#include <cstring>
#include <vector>
#include "device_lcd.h"

Persist P;
Settings S{};
Snapshot N{};
hike::State H{};
static bool prepared=false, withCompass=false;
static navigation::Track track;
static const navigation::Coordinate goal{500100000,200200000};

namespace clockx { bool trusted() { return true; } }
namespace gps { bool fixFresh() { return N.fix; } }
namespace compassusb {
compasspage::View pageView(bool) {
  compasspage::View view;
  view.state=withCompass ? compasspage::State::Bearing : compasspage::State::Missing;
  return view;
}
float navigationHeading() { return withCompass ? 10.f : NAN; }
}
namespace radio {
bool connected() { return false; }
bool secured() { return false; }
bool pairingOpen() { return false; }
bool windowOpen() { return false; }
bool live() { return false; }
}
uint8_t buildChecks(proto::Check*,bool,uint32_t*,uint32_t*) { return 0; }
const navigation::Track& navigationTrack() { return track; }
const navigation::Coordinate* navigationTarget() { return prepared ? nullptr : &goal; }
const navigation::Coordinate* navigationTargetPreview() { return &goal; }
bool navigationTargetPrepared() { return prepared; }

using Frame = std::array<uint8_t, 128*64/8>;

static void checkSeparators(U8G2& d) {
  // All other glyphs, including +, must remain at their original pixels.
  const char* value="Шир. +50.0100000";
  for (auto font : {lcd::normal,lcd::small}) for (bool inverse : {false,true}) {
    font(d);
    const int cell=u8g2_GetGlyphWidth(d.getU8g2(),'.');
    assert(cell==5 || cell==6);
    auto reset=[&](){
      d.setDrawColor(1);
      d.clearBuffer();
      if (inverse) { d.drawBox(0,0,128,64); d.setDrawColor(0); }
    };
    reset();
    d.drawUTF8(0,20,value);
    Frame original;
    memcpy(original.data(),d.getBufferPtr(),original.size());
    reset();
    lcd::text(d,0,20,value);
    for (int y=0;y<64;++y) for (int x=0;x<128;++x) {
      const int i=128*(y/8)+x, mask=1<<(y%8);
      const bool changed=((original[i]^d.getBufferPtr()[i])&mask)!=0;
      if (x/cell!=3 && x/cell!=8) assert(!changed);
      else {
        const int dx=x%cell-(cell-2)/2;
        const bool dot=(dx==0 || dx==1) && (y==18 || y==19);
        assert(bool(d.getBufferPtr()[i]&mask)==(dot!=inverse));
      }
    }
  }
  d.setDrawColor(1);
  char local[]="-3.3 за 3 ч";
  assert(!strcmp(lcd::decimalComma(local),"-3,3 за 3 ч"));
}

int main() {
  using hike::Page;
  using marks::Status;
  U8G2 display;
  u8g2_Setup_st7567_jlx12864_f(display.getU8g2(),U8G2_R0,u8x8_dummy_cb,u8x8_dummy_cb);
  assert(display.getDisplayWidth()==128 && display.getDisplayHeight()==64);
  checkSeparators(display);
  std::vector<Frame> frames;
  auto capture=[&]() {
    Frame frame;
    memcpy(frame.data(),display.getBufferPtr(),frame.size());
    unsigned ink=0;
    for (auto byte : frame) ink+=__builtin_popcount(byte);
    assert(ink>150 && ink<5000);
    for (const auto& earlier : frames) assert(frame!=earlier);
    frames.push_back(frame);
    display.clearBuffer();
  };

  display.clearBuffer();
  hike::Menu menu;
  H.phase=hike::ACTIVE;
  H.id=100;
  P.recording=menu.recording=true;
  N.now=1798459200;
  S.tzMin=180;
  auto draw=[&](Page page) {
    menu.page=page;
    panel::draw(display,menu,900);
    capture();
  };
  auto result=[&](Status status,uint16_t id,bool located) {
    panel::markResult(display,{status,id,located});
    capture();
  };

  menu.selected=1;
  draw(Page::List);
  draw(Page::Mark);
  result(Status::Stored,42,true);
  result(Status::Stored,43,false);
  result(Status::CsvWarning,65535,true);
  result(Status::Volatile,44,false);
  result(Status::Failed,0,false);
  result(Status::Limit,0,false);
  result(Status::Refused,0,false);

  prepared=true;
  H.phase=hike::IDLE;
  H.id=0;
  P.recording=false;
  draw(Page::Target);
  prepared=false;
  H.phase=hike::ACTIVE;
  H.id=100;
  P.recording=true;
  N.gpsOn=true;
  draw(Page::Target);
  N.fix=N.haveLat=P.haveGood=true;
  N.src=1;
  N.lat=50;
  N.lon=20;
  draw(Page::Target);

  proto::Point point{};
  point.src=1;
  point.lat7=500020000;
  point.lon7=199980000;
  track.append(point);
  withCompass=true;
  draw(Page::Target);
  menu.recent.entries[0].id=42;
  menu.recent.entries[0].position={499990000,200010000};
  draw(Page::Return);
  draw(Page::MarkRoute);

  // Three frozen waypoints, including a five-digit ID in the next-key hint.
  menu.recent.entries[0]={65535, {499990000,200010000}};
  menu.recent.entries[1]={65533, {500020000,199980000}};
  menu.recent.entries[2]={65532, {500000001,200000001}};
  draw(Page::MarkRoute);
  assert(menu.recent.advance());
  withCompass=false;
  draw(Page::MarkRoute);
  assert(menu.recent.advance());
  draw(Page::MarkRoute);

  N.lat=-59.93;
  N.lon=-120.12345;
  draw(Page::Coordinates);
  draw(Page::DegreePosition);
  N.spoof=true;
  draw(Page::DegreePosition);

  // Check the widest IDs even in the smallest space beside the compass.
  using marks::Landmark;
  for (auto kind:{Landmark::Other,Landmark::Water,Landmark::Camp,Landmark::Fork,Landmark::View,Landmark::Risk}) {
    marks::Destination point{65535,{500020000,199980000},kind};
    char title[32];
    navlcd::landmarkTitle(title,point,false);
    lcd::small(display);
    assert(display.getUTF8Width(title)<=80);
    lcd::normal(display);
    assert(display.getUTF8Width(title)<=128);
    navlcd::landmarkTitle(title,point,true);
    lcd::small(display);
    assert(display.getUTF8Width(title)+display.getUTF8Width("Меню")<=90);
  }
  N.spoof=false;
  N.lat=50;
  N.lon=20;
  withCompass=true;
  menu.recent={};
  menu.recent.entries[0]={65535,{499990000,200010000},Landmark::Fork};
  menu.recent.entries[1]={65534,{500020000,199980000},Landmark::Camp};
  menu.recent.entries[2]={65533,{500000001,200000001},Landmark::Water};
  draw(Page::MarkRoute);
  assert(menu.recent.advance());
  draw(Page::MarkRoute);
  assert(menu.recent.advance());
  draw(Page::MarkRoute);
  menu.recent={};
  menu.recent.entries[0]={43,{499990000,200010000},Landmark::View};
  menu.recent.entries[1]={42,{500020000,199980000},Landmark::Risk};
  menu.recent.entries[2]={41,{500020000,199980000},Landmark::Fork};
  withCompass=false;
  draw(Page::MarkRoute);
  assert(menu.recent.advance());
  draw(Page::MarkRoute);
  assert(menu.recent.advance());
  N.spoof=true;
  draw(Page::MarkRoute);

  N.spoof=false;
  N.lat=-59.93;
  N.lon=-120.12345;
  draw(Page::MinutePosition);
  N.lat=0;
  N.lon=179.9999999;
  draw(Page::MinutePosition);
  N.recovering=true;
  draw(Page::MinutePosition);
  // No coordinates from a previous fix should remain on the screen.
  auto hidden=frames.back();
  N.lat=44;
  N.lon=-12;
  panel::draw(display,menu,900);
  assert(memcmp(hidden.data(),display.getBufferPtr(),hidden.size())==0);

  // Grayscale PGM with nearest-neighbour scaling. Grab bits in the same page
  // order as the LCD driver. All sample screens use synthetic coordinates.
  constexpr int cols=3, rows=10, width=128, height=64, gap=6, scale=3;
  assert(frames.size()==cols*rows);
  constexpr int sheetWidth=cols*(width+gap)+gap, sheetHeight=rows*(height+gap)+gap;
  printf("P5\n%d %d\n255\n",sheetWidth*scale,sheetHeight*scale);
  for (int y=0;y<sheetHeight*scale;++y) {
    for (int x=0;x<sheetWidth*scale;++x) {
      const int col=x/scale/(width+gap), row=y/scale/(height+gap);
      const int dx=x/scale%(width+gap)-gap, dy=y/scale%(height+gap)-gap;
      if (dx<0 || dy<0) { putchar(208); continue; }
      const auto& frame=frames.at(row*cols+col);
      const bool lit=frame[width*(dy/8)+dx]&(1u<<(dy%8));
      putchar(lit ? 0 : 255);
    }
  }
  return ferror(stdout) ? 1 : 0;
}
