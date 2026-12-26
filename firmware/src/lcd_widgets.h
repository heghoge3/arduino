#pragma once

#include <U8g2lib.h>

// The triangles are pixels, independent of Cyrillic font coverage.
namespace lcd {
inline void small(U8G2& d) { d.setFont(u8g2_font_5x8_t_cyrillic); }
inline void normal(U8G2& d) { d.setFont(u8g2_font_6x13_t_cyrillic); }
inline void center(U8G2& d, int y, const char* s) {
  d.drawUTF8((128-d.getUTF8Width(s))/2, y, s);
}
inline void right(U8G2& d, int y, const char* s) {
  d.drawUTF8(128-d.getUTF8Width(s), y, s);
}
inline void triangle(U8G2& d, int x, int y, bool up) {
  for (int i=0; i<5; ++i) d.drawHLine(x+4-i, y+(up ? i : 4-i), 1+2*i);
}
inline void key(U8G2& d, int x, bool up, const char* caption) {
  d.drawRBox(x, 52, 13, 12, 2);
  d.setDrawColor(0);
  triangle(d,x+2,55,up);
  d.setDrawColor(1);
  d.drawUTF8(x+16, 61, caption);
}
inline void footer(U8G2& d, const char* up, const char* down) {
  d.drawHLine(0,50,128);
  normal(d);
  if (d.getUTF8Width(up) + d.getUTF8Width(down) > 90) small(d);
  if (*up) key(d,0,true,up);
  if (*down) {
    const int afterCaption=22+d.getUTF8Width(up);
    const int preferred=afterCaption>65 ? afterCaption : 65;
    const int limit=112-d.getUTF8Width(down);
    key(d, preferred<limit ? preferred : limit, false, down);
  }
}
} // namespace lcd
